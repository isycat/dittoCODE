// Asks the analysis made for the page (build/page, or the directory given) a few of the page's questions, in Node 22 or later:
//     node ditto-ide-kotlin-web/check.mjs [<directory>]
import { existsSync, readFileSync } from "node:fs"
import { join, resolve } from "node:path"
import { createRequire } from "node:module"

const directory = resolve(process.argv[2] ?? join(import.meta.dirname, "build/page"))
// Read as the script it is: it says where it is by __filename.
const require = createRequire(import.meta.url), script = join(directory, "kotlin.js")
new Function("require", "__filename", "__dirname", readFileSync(script, "utf8") + "\nglobalThis.GraalVM = GraalVM")(require, script, directory)
const fetched = []
// As worker.js: one is there after the question it was first needed for.
const libraries = new Map(), awaited = new Set()
globalThis.kotlinFile = path => {
    if (!libraries.has(path)) awaited.add(path)
    return libraries.get(path)
}
let rounds = 0
const config = new GraalVM.Config()
config.wasm_module = await WebAssembly.compile(readFileSync(join(directory, "kotlin.wasm")))
await GraalVM.run([], config)

// Messages as the editor module's MessageWriter writes them, a character a byte.
const int = value => String.fromCharCode(value & 255, value >> 8 & 255, value >> 16 & 255, value >>> 24)
const long = value => int(value) + int(0)
const string = text => { const bytes = Buffer.from(text); return int(bytes.length) + bytes.toString("latin1") }
const yes = "\x01", no = "\x00"

/** What the analysis answers [call], the method of a service at its codec's version, with the time it took (AnalysisMessages). */
function ask(what, [service, version, method], request) {
    const started = performance.now()
    const message = long(0) + string(service) + int(version) + int(method) + int(request.length) + request
    let reply = kotlinAnswer(message)
    while (awaited.size) {
        rounds++
        for (const path of awaited) {
            fetched.push(path)
            libraries.set(path, existsSync(join(directory, path)) ? readFileSync(join(directory, path), "latin1") : null)
        }
        awaited.clear()
        reply = kotlinAnswer(message)
    }
    const text = Buffer.from(reply.slice(8), "latin1").toString()
    console.log(`${what}: ${Math.round(performance.now() - started)} ms`)
    if (reply[0] !== "\x00") throw Error(`${what} failed: ${text}`)
    return text
}
function expect(what, answer, ...words) {
    for (const word of words) if (!answer.includes(word)) throw Error(`${what}: no "${word}" in ${JSON.stringify(answer)}`)
}

const FILES = ["ditto.ide.AnalysisFiles", 1, 0]
const [COLOUR, INSPECT, USAGE_COUNTS, COMPLETE, INTENTIONS, CHANGE] = [1, 9, 11, 15, 16, 17].map(method => ["ditto.ide.code.kotlin.KotlinAnalyses", 10, method])
const main = "fun main() {\n    val circle = Circle(2.0)\n    println(sqrt(circle.radius) + Math.abs(-1.0))\n}\n"
const file = string("/hello/src/Main.kt"), sources = yes + string("/hello/src"), open = int(0)
ask("files", FILES, int(2) + file + long(1) + yes + string(main) + string("/hello/src/Shapes.kt") + long(1) + yes + string("class Circle(val radius: Double)\n"))
const coloured = ask("first analysis", COLOUR, long(1) + file + string(main) + sources + open)
expect("the problems", coloured, "Unresolved reference 'sqrt'", "Unresolved reference 'Math'")
if (coloured.includes("'Circle'")) throw Error("the file beside it is not read")
for (let i = 0; i < 5; i++) ask("analysis after an edit", COLOUR, long(1) + file + string(main + "\n".repeat(i)) + sources + open)
ask("analysis", COLOUR, long(1) + file + string(main) + sources + open)
const actions = word => ask(`actions on ${word}`, INTENTIONS, long(1) + string(main) + int(main.indexOf(word) + 1) + yes + file + sources + open)
expect("the actions on sqrt", actions("sqrt"), "Import", "kotlin.math.sqrt")
expect("the import", ask("the first action's edits", CHANGE, long(1)), "import kotlin.math.sqrt")
expect("the actions on Math", actions("Math"), "kotlin.math.abs")
const typed = main.replace("sqrt(", "sqr("), at = main.indexOf("sqrt")
for (let i = 0; i < 5; i++) expect("completion", ask("completion", COMPLETE, file + string(typed) + int(at) + int(at + 3) + sources + open), "sqrt", "import kotlin.math.sqrt")
const dotted = main.replace("Math.abs(-1.0)", "Clock.Syste"), dot = dotted.indexOf("Syste")
expect("completion after a name not imported", ask("completion after a name not imported", COMPLETE, file + string(dotted) + int(dot) + int(dot + 5) + sources + open), "System", "import kotlin.time.Clock")
const spent = main.replace("Math.abs(-1.0)", "5.secon"), five = spent.indexOf("secon")
expect("completion of an object's extension", ask("completion of an object's extension", COMPLETE, file + string(spent) + int(five) + int(five + 5) + sources + open), "import kotlin.time.Duration.Companion.seconds")
ask("completion of an object's extension", COMPLETE, file + string(spent) + int(five) + int(five + 5) + sources + open)
const infix = main.replace("Math.abs(-1.0)", "(1 unt 2)"), word = infix.indexOf("unt 2")
expect("completion of an infix function", ask("completion of an infix function", COMPLETE, file + string(infix) + int(word) + int(word + 3) + sources + open), "until")
ask("uses counted", USAGE_COUNTS, file + string(main) + sources + open + no + no)
const listed = "fun main() {\n    val x = listOf(1)\n}\n"
ask("another text", COLOUR, long(1) + file + string(listed) + sources + open)
const inspect = word => ask(`inspect ${word}`, INSPECT, long(1) + file + string(listed) + int(listed.indexOf(word)) + int(listed.indexOf(word) + word.length) + yes + sources + open)
expect("inspect x", inspect("x"), "List<Int>")
expect("inspect listOf", inspect("listOf"), "List<", "fun <T> listOf")
const imported = "import kotlin.math.abs\nimport kotlin.math.max\n\nval most = max(1, 2)\n"
expect("an import nothing uses", ask("analysis of imports", COLOUR, long(1) + file + string(imported) + sources + open), "Unused import directive", "KOTLIN_UNUSED_IMPORT")
expect("its actions", ask("actions on it", INTENTIONS, long(1) + string(imported) + int(10) + yes + file + sources + open), "Remove unused import")

const FOLD = ["ditto.ide.code.LanguageFolding", 1, 0]
const [FORMAT, EDITOR_CONFIG_SAVED] = [0, 2].map(method => ["ditto.ide.code.LanguageFormats", 2, method])
const [READ, READ_ON, FIND] = [0, 1, 2].map(method => ["ditto.ide.code.kotlin.KotlinSymbolsService", 2, method])
expect("the folds", ask("folding", FOLD, string("kotlin") + string("/** What it does. */\nfun main() {\n    println()\n}\n")), "{...}")
const untidy = ask("the first format", FORMAT, string("kotlin") + string("fun  main( ) {\nprintln(1);\n}\n") + yes + string("/hello/src/Untidy.kt") + int(4) + "    ")
expect("formatted", untidy, "fun main() {\n    println(1)\n}\n")
expect("why it is not formatted", ask("a format of what does not parse", FORMAT, string("kotlin") + string("fun main( {\n") + no + int(4) + "    "), "does not parse at")
ask("a second format", FORMAT, string("kotlin") + string(main) + yes + file + int(4) + "    ")
ask("files", FILES, int(1) + string("/hello/.editorconfig") + long(2) + yes + string("root = true\n[*.kt]\nindent_size = 2\n"))
ask(".editorconfig read again", EDITOR_CONFIG_SAVED, string("/hello/.editorconfig"))
expect("formatted as .editorconfig says", ask("a format after .editorconfig changed", FORMAT, string("kotlin") + string("fun main() {\n    println(1)\n}\n") + yes + file + int(4) + "    "), "{\n  println(1)")
ask("symbols begun", READ, string("/hello"))
ask("symbols read", READ_ON, string("/hello"))
expect("the symbols", ask("symbols found", FIND, string("/hello") + string("Circ")), "Circle", "Shapes.kt")

// A Gradle build, read as text: a multiplatform module, one that uses it, a source set between them, Java beside them, and a library.
const shop = {
    "settings.gradle.kts": 'rootProject.name = "shop"\ninclude(":core", ":app")\n',
    "gradle/libs.versions.toml": '[versions]\nkotlin = "2.3.0"\n[plugins]\nmultiplatform = { id = "org.jetbrains.kotlin.multiplatform", version.ref = "kotlin" }\n',
    "core/build.gradle.kts": 'plugins { alias(libs.plugins.multiplatform) }\nkotlin {\n    jvm()\n    linuxX64()\n    sourceSets {\n        val posixMain by creating { dependsOn(commonMain.get()) }\n        linuxX64Main.get().dependsOn(posixMain)\n    }\n}\n',
    "core/src/commonMain/kotlin/shop/Price.kt": "package shop\n\nclass Price(val cents: Int)\nexpect fun today(): String\ninternal val hidden = 1\n",
    "core/src/posixMain/kotlin/shop/Clock.kt": "package shop\n\nfun ticks(): Int = Price(1).cents\n",
    "core/src/linuxX64Main/kotlin/shop/Today.kt": "package shop\n\nactual fun today(): String = ticks().toString()\n",
    "core/src/jvmMain/kotlin/shop/Today.kt": "package shop\n\nactual fun today(): String = java.time.LocalDate.now().toString()\n",
    "app/build.gradle.kts": 'plugins { kotlin("jvm") }\ndependencies {\n    implementation(project(":core"))\n    implementation("org.example:library:1.0")\n}\n',
    "app/src/main/java/shop/app/Till.java": "",
    "app/src/main/kotlin/shop/app/Basket.kt": "package shop.app\n\nclass Basket\n",
}
const files = changed => int(Object.keys(changed).length) + Object.entries(changed).map(([path, text]) => string("/shop/" + path) + long(3) + yes + string(text)).join("")
ask("the build's files", FILES, files(shop))
const problems = (what, path, text) => ask(what, COLOUR, long(9) + string("/shop/" + path) + string(text) + int(0) + open)
function none(what, answer, ...words) {
    for (const word of words) if (answer.includes(word)) throw Error(`${what}: "${word}" in ${JSON.stringify(answer)}`)
}
const app = "app/src/main/kotlin/shop/app/App.kt"
const uses = 'package shop.app\n\nimport org.example.Library\nimport shop.Price\nimport shop.today\n\nfun main() {\n    Library.start { shown -> println(shown) }\n    val price = Price(5)\n    println(price.cents + today().length + Till.count(Basket()))\n    println(System.nanoTime())\n'
none("a module that uses another", problems("first analysis in a build", app, uses + "}\n"), "Unresolved", "KOTLIN_ERROR", "Cannot")
expect("what is wrong whatever the library is", problems("mistakes in a build", app, uses + "    price.centz\n    val n: Int = today()\n    Prise(1)\n    shop.hidden\n}\n"), "'centz'", "mismatch", "'Prise'", "hidden")
none("a source set of the build's own", problems("analysis of a platform's code", "core/src/linuxX64Main/kotlin/shop/Today.kt", shop["core/src/linuxX64Main/kotlin/shop/Today.kt"]), "Unresolved")
expect("what common code can't use", problems("analysis of common code", "core/src/commonMain/kotlin/shop/Price.kt", shop["core/src/commonMain/kotlin/shop/Price.kt"] + "val n = ticks()\n"), "'ticks'")
ask("a build file's change", FILES, files({ "app/build.gradle.kts": 'plugins { kotlin("jvm") }\n' }))
// It may be a library's now, of which nothing is known.
none("a module no longer used", problems("analysis after a build file changed", app, uses + "    val n: Int = today()\n}\n"), "mismatch")

// The libraries beside the page: those a build names are fetched as their code is first analysed, each with what it uses.
if (fetched.length > 1) throw Error(`fetched before a build names one: ${fetched}`)
const web = {
    "settings.gradle.kts": 'include(":ui")\n',
    "gradle/libs.versions.toml": '[versions]\nkotlin = "2.4.21"\n[plugins]\nmultiplatform = { id = "org.jetbrains.kotlin.multiplatform", version.ref = "kotlin" }\ncompose = { id = "org.jetbrains.compose", version = "1.13.0" }\n' +
        '[libraries]\ncoroutines = { module = "org.jetbrains.kotlinx:kotlinx-coroutines-core", version = "1.6.0" }\njson = "org.jetbrains.kotlinx:kotlinx-serialization-json:1.12.0"\n',
    "build.gradle.kts": 'plugins { alias(libs.plugins.multiplatform) }\nkotlin {\n    wasmJs()\n    sourceSets { commonMain.dependencies {\n        implementation(libs.coroutines)\n        implementation(libs.json)\n    } }\n}\n',
    "ui/build.gradle.kts": 'plugins {\n    alias(libs.plugins.multiplatform)\n    alias(libs.plugins.compose)\n}\nkotlin {\n    wasmJs()\n    sourceSets { commonMain.dependencies { implementation(compose.material3) } }\n}\n',
    "src/commonMain/kotlin/Load.kt": "",
    "ui/src/commonMain/kotlin/Screen.kt": "",
}
ask("the web build's files", FILES, int(Object.keys(web).length) + Object.entries(web).map(([path, text]) => string("/web/" + path) + long(4) + yes + string(text)).join(""))
const load = "src/commonMain/kotlin/Load.kt", screen = "ui/src/commonMain/kotlin/Screen.kt"
const flows = "import kotlinx.coroutines.delay\nimport kotlinx.coroutines.flow.Flow\nimport kotlinx.coroutines.flow.flow\nimport kotlinx.serialization.json.Json\n\nfun ticks(): Flow<Int> = flow { delay(5); emit(1) }\nval read = Json.parseToJsonElement(\"1\")\n"
const inWeb = (what, call, id, path, text, rest) => ask(what, call, (id ? long(id) : "") + string("/web/" + path) + string(text) + rest + int(0) + open)
none("code that uses libraries", inWeb("first analysis with coroutines and JSON", COLOUR, 20, load, flows, ""), "Unresolved", "KOTLIN_ERROR", "Cannot")
const names = () => fetched.filter(path => path.endsWith(".bin")).map(path => path.slice("libraries/".length, -".bin".length))
for (const name of ["kotlinx-coroutines-core", "kotlinx-serialization-json"]) if (!names().some(it => it.includes(name))) throw Error(`${name} was not fetched: ${names()}`)
if (names().some(it => it.includes("compose"))) throw Error(`fetched for no code of its: ${names()}`)
const after = flows + "val more = ticks().fir\n"
expect("completion of a library's extension", inWeb("completion after a flow", COMPLETE, 0, load, after, int(after.length - 4) + int(after.length - 1)), "firstOrNull", "import kotlinx.coroutines.flow.first")
const asked = (word, before = "") => { const at = flows.indexOf(before + word) + before.length; return int(at) + int(at + word.length) + yes }
expect("a library's other version", inWeb("inspect delay", INSPECT, 20, load, flows, asked("delay", "{ ")), "delay", "kotlinx-coroutines-core", "the build names 1.6.0")
none("a library's own version", inWeb("inspect a JSON function", INSPECT, 20, load, flows, asked("parseToJsonElement")), "the build names")
const composed = 'import androidx.compose.foundation.layout.Column\nimport androidx.compose.material3.Text\nimport androidx.compose.runtime.Composable\nimport androidx.compose.runtime.mutableStateOf\nimport androidx.compose.runtime.remember\nimport androidx.compose.ui.Modifier\n\n@Composable\nfun Screen(modifier: Modifier = Modifier) {\n    val count = remember { mutableStateOf(1) }\n    Column(modifier) { Text("${count.value}") }\n'
none("Compose", inWeb("first analysis with Compose", COLOUR, 21, screen, composed + "}\n", ""), "Unresolved", "KOTLIN_ERROR", "Cannot")
expect("mistakes with Compose", inWeb("mistakes with Compose", COLOUR, 21, screen, composed + "    Text(5)\n    count.valve\n}\n", ""), "'valve'", "Text")
// The list, then all that each of the two modules needs at once.
if (rounds > 3) throw Error(`fetched in ${rounds} rounds`)
console.log(`${names().length} libraries fetched, in ${rounds} rounds`)
