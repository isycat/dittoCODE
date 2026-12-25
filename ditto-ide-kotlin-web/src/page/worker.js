// The analysis' worker (browser.js starts it). Tells how much of it has loaded, then answers each question in turn.
importScripts("kotlin.js")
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
load().then(() => {
    onmessage = ({data: [method, request]}) => {
        let answer
        try {
            answer = kotlinAnswer(method, request)
        } catch (error) {
            // What the analysis itself could not catch, as a stack too deep. Its reply for a failure, but for the length.
            answer = null
            console.error(error)
        }
        postMessage({answer})
    }
    postMessage({ready: true})
}, error => postMessage({failed: String(error)}))
