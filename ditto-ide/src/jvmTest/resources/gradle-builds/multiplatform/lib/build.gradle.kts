plugins { kotlin("jvm"); `java-library` }
dependencies {
    api(project(":core"))
    compileOnly("org.jetbrains:annotations:23.0.0")
}
