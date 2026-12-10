plugins { kotlin("jvm"); `java-test-fixtures` }
dependencies {
    implementation(project(":shared"))
    implementation(project(":lib"))
    testImplementation(kotlin("test"))
    testFixturesImplementation(project(":lib"))
}
