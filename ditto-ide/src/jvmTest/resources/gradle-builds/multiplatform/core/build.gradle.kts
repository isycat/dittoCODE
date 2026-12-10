plugins { kotlin("multiplatform") }
kotlin {
    jvm()
    applyDefaultHierarchyTemplate()
    sourceSets {
        val jvmAndroidMain by creating { dependsOn(commonMain.get()) }
        jvmMain.get().dependsOn(jvmAndroidMain)
        commonMain.dependencies { api(project(":shared")) }
        commonTest.dependencies { implementation(kotlin("test")) }
        // A project its tests use that uses its main code: the tests still see main's internals.
        jvmTest.dependencies { implementation(project(":lib")) }
    }
}
