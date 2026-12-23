// The compiler's worker (browser.js starts it). Tells how much of it has loaded, then answers each request in turn.
importScripts("k2.js")
const size = K2_SIZE // unpacked: a page gets it compressed
async function load() {
    const response = await fetch("k2.wasm")
    if (!response.ok) throw Error("K2 could not be loaded (" + response.status + ")")
    let loaded = 0
    const counted = response.body.pipeThrough(new TransformStream({
        transform(chunk, to) {
            loaded += chunk.length
            postMessage({loaded, size})
            to.enqueue(chunk)
        }
    }))
    const held = URL.createObjectURL(await new Response(counted).blob())
    try {
        const config = new GraalVM.Config()
        config.wasm_path = held
        await GraalVM.run([], config)
    } finally {
        URL.revokeObjectURL(held)
    }
    if (!globalThis.k2Answer) throw Error("K2 did not start")
}
load().then(() => {
    onmessage = event => {
        let answer
        try {
            answer = k2Answer(event.data)
        } catch (error) {
            answer = JSON.stringify(String(error)) // as the compiler tells of its own failures
        }
        postMessage({answer})
    }
    postMessage({ready: true})
}, error => postMessage({failed: String(error)}))
