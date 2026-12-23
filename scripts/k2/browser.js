// Load beside openjdk21-web.js with data-coi="off" on a cross-origin isolated page.
// One local K2 session. Only runtime assets are fetched. Editor text goes to Wasm stdin.
(() => {
    const base = new URL(".", document.currentScript.src)
    if (!crossOriginIsolated || !globalThis.OpenJDK21) return
    let boot, pending, failed, timer, warming
    const queue = []
    function fail(error) {
        clearTimeout(timer)
        failed = error
        pending?.reject(error)
        pending = undefined
        for (const item of queue.splice(0)) item.reject(error)
    }
    function start() {
        return fetch(new URL("jars.json", base)).then(response => {
            if (!response.ok) throw Error("K2 manifest unavailable")
            return response.json()
        }).then(jars => {
            const files = Object.fromEntries([...jars, "stdlib.klib", "classes.txt"].map(name =>
                ["/app/" + name, new URL(name, base).href]))
            return OpenJDK21.run({
                base: base.href, files, heap: "768m", stdin: true, documentTitle: false,
                jvmArgs: ["-Djava.awt.headless=true"],
                args: ["-cp", jars.map(name => "/app/" + name).join(":"),
                    "ditto.ide.code.kotlin.BrowserK2", "/app/stdlib.klib", "/app/classes.txt"],
                onExit: code => fail(Error("K2 stopped (" + code + ")")),
                onStdout(line) {
                    if (!line.startsWith("K2 ") || !pending) return
                    clearTimeout(timer)
                    pending.resolve(line.slice(3))
                    pending = undefined
                    pump()
                }
            })
        })
    }
    // The first completion costs seconds of loading. Asked once here, as the page rests after the first answer.
    function warm() {
        const word = "val warm = listOf(1).fi"
        globalThis.dittoK2(JSON.stringify(["complete", [["Warm.kt", word]], 0, word.length - 2, word.length])).catch(() => {})
    }
    function pump() {
        if (failed || pending) return
        if (!queue.length) {
            warming ??= setTimeout(warm, 1000)
            return
        }
        pending = queue.shift()
        timer = setTimeout(() => fail(Error("K2 stopped responding")), 120000)
        boot ??= start()
        boot.then(vm => {
            if (pending) vm.writeStdin(pending.request + "\n")
        }).catch(fail)
    }
    globalThis.dittoK2 = request => {
        let item
        const reply = new Promise((resolve, reject) => {
            if (failed) return reject(failed)
            item = {request, resolve, reject}
            queue.push(item)
            pump()
        })
        // A running request must still consume its reply. Drop superseded queued edits immediately.
        reply.cancel = () => {
            const index = queue.indexOf(item)
            if (index >= 0) queue.splice(index, 1)
        }
        return reply
    }
})()
