// The analysis' worker (browser.js starts it). Tells how much of it has loaded, then answers each question in turn.
importScripts("kotlin.js")
// Libraries beside this, a character a byte, null for one that can't be had. The analysis asks for one as it comes to need it; one
// not here yet is fetched, and what it was needed for is asked again: the analysis itself can't wait.
const files = new Map(), awaited = new Map()
globalThis.kotlinFile = path => {
    if (!files.has(path) && !awaited.has(path)) awaited.set(path, fetched(path))
    return files.get(path)
}
async function fetched(path) {
    let text = null
    try {
        const response = await fetch(path)
        if (response.ok) {
            const bytes = new Uint8Array(await response.arrayBuffer())
            text = ""
            for (let at = 0; at < bytes.length; at += 8192) text += String.fromCharCode(...bytes.subarray(at, at + 8192))
        }
    } catch {} // as one that isn't there
    files.set(path, text)
}
const size = KOTLIN_SIZE // unpacked: a page gets it compressed
async function load() {
    const response = await fetch("kotlin.wasm")
    if (!response.ok) throw Error("Kotlin's analysis could not be loaded (" + response.status + ")")
    const counted = response.clone().body.getReader()
    ;(async () => {
        for (let loaded = 0; ;) {
            const {done, value} = await counted.read()
            if (done) return
            loaded += value.length
            postMessage({loaded, size})
        }
    })().catch(() => {}) // compiling meets the same failure, and tells of it
    const config = new GraalVM.Config()
    config.wasm_module = await WebAssembly.compileStreaming(response)
    await GraalVM.run([], config)
    if (!globalThis.kotlinAnswer) throw Error("Kotlin's analysis did not start")
}
async function answered(message) {
    for (;;) {
        let answer
        try {
            answer = kotlinAnswer(message)
        } catch (error) {
            // What the analysis itself could not catch, as a stack too deep. Its reply for a failure, but for the length.
            answer = null
            console.error(error)
        }
        if (!awaited.size) return answer
        await Promise.all(awaited.values())
        awaited.clear()
    }
}
load().then(() => {
    // browser.js asks one at a time.
    onmessage = async ({data: message}) => postMessage({answer: await answered(message)})
    postMessage({ready: true})
}, error => postMessage({failed: String(error)}))
