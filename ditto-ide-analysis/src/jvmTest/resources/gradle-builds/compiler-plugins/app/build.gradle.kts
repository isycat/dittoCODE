plugins { kotlin("jvm") }
dependencies {
    implementation(project(":shared"))
    kotlinCompilerPluginClasspath(project(":opening"))
}
kotlin.compilerOptions.freeCompilerArgs.addAll("-P", "plugin:acme.opening:name=Base")
