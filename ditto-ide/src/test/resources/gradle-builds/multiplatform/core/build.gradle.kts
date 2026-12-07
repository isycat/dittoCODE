plugins { kotlin("multiplatform") }
kotlin {
    jvm()
    applyDefaultHierarchyTemplate()
    sourceSets {
        val jvmAndroidMain by creating { dependsOn(commonMain.get()) }
        jvmMain.get().dependsOn(jvmAndroidMain)
        commonMain.dependencies { api(project(":shared")) }
        commonTest.dependencies { implementation(kotlin("test")) }
    }
}
