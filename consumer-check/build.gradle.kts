plugins {
    kotlin("jvm")
}

kotlin { jvmToolchain(21) }

val version = gradle.extra["ditto.version"] as String

// Where a program's build takes each of them: the editors and the module, their native library, the fixtures its tests
// use, and the files it packages beside them.
val sources by configurations.creating { isTransitive = false }
val parameterNames by configurations.creating { isTransitive = false }

dependencies {
    api("com.isycat:ditto-ide:$version")
    api("com.isycat:ditto-ide-module:$version")
    runtimeOnly("com.isycat:ditto-ide-native:$version")
    testImplementation(testFixtures("com.isycat:ditto-ide:$version"))
    testImplementation(kotlin("test"))
    sources("com.isycat:ditto-ide:$version:sources@jar")
    sources("com.isycat:ditto-ide-module:$version:sources@jar")
    parameterNames("com.isycat:ditto-ide:$version:jdk-parameter-names@jar")
}

// Fails, naming what could not be taken, unless every file resolves and the code a program writes against the modules and
// the fixtures compiles: a missing variant, capability, classifier or class is a broken consumer.
tasks.register("consumerCheck") {
    group = "verification"
    dependsOn("compileKotlin", "compileTestKotlin")
    val files = listOf(sources, parameterNames, configurations.runtimeClasspath.get(), configurations.testCompileClasspath.get())
    doLast { files.forEach { c -> check(c.files.isNotEmpty()) { "${c.name} resolved no file" } } }
}
