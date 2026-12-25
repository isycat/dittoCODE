// Gives the page globalThis.dittoKotlin(method, request), by which it asks dittoCODE's Kotlin analysis, in a worker of its own
// that starts with the first question. Bytes cross as strings, a character each. While it loads, the window gets "dittok2"
// events, as from Kotlin's compiler alone: their detail is {loaded, size} in bytes, {ready: true} or {failed: why}.
(() => {
    const base = new URL(".", document.currentScript.src)
    // A browser without garbage collected WebAssembly can't run it: the smallest module with a struct type.
    if (!WebAssembly.validate(new Uint8Array([0, 97, 115, 109, 1, 0, 0, 0, 1, 3, 1, 95, 0]))) return
    let worker, ready, asked, failed
    const queue = []
    function fail(error) {
        failed = error
        worker?.terminate()
        for (const item of [asked, ...queue.splice(0)]) item?.reject(error)
        asked = undefined
        dispatchEvent(new CustomEvent("dittok2", {detail: {failed: error.message}}))
    }
    function start() {
        worker = new Worker(new URL("worker.js", base))
        worker.onerror = event => fail(Error(event.message || "Kotlin's analysis could not be loaded"))
        worker.onmessage = ({data}) => {
            if (data.failed) return fail(Error(data.failed))
            if ("answer" in data) {
                asked.resolve(data.answer)
                asked = undefined
            } else {
                ready = data.ready
                dispatchEvent(new CustomEvent("dittok2", {detail: data}))
            }
            next()
        }
    }
    function next() {
        if (failed || asked || !queue.length) return
        if (!worker) start()
        if (!ready) return
        asked = queue.shift()
        worker.postMessage([asked.method, asked.request()])
    }
    // `request` is called as its turn comes: what it says of the files is then as they are.
    globalThis.dittoKotlin = (method, request) => {
        let item
        const reply = new Promise((resolve, reject) => {
            if (failed) return reject(failed)
            item = {method, request, resolve, reject}
            queue.push(item)
            next()
        })
        // One being answered goes on to its end, and no one reads its answer.
        reply.cancel = () => {
            const at = queue.indexOf(item)
            if (at >= 0) queue.splice(at, 1)
        }
        return reply
    }
})()
