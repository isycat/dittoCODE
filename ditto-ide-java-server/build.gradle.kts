// Java's analysis (IDE-144): a language server over javac, plain Java with no dependencies, so it runs on the Java the
// person's terminal runs (17 or newer) whatever this program runs on.
plugins {
    java
}

java {
    toolchain.languageVersion = JavaLanguageVersion.of(21)
}

tasks.withType<JavaCompile>().configureEach {
    options.release = 17
    options.encoding = "UTF-8"
}
