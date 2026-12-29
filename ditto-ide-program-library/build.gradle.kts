// dittoCODE's native program as a library, ditto-ide.dll, which Windows' single-file launcher runs in its own
// process (toolkit_program_main, toolkit-single-native's program.h). A module of its own because a library exports
// its module's whole public API, and the C export fails on ditto-ide-program's Compose functions ("No file for
// ditto.ide.app/ideProgram"). Linux's launcher starts the executable itself. Never published.
plugins {
    kotlin("multiplatform")
    id("com.isycat.native")
}

kotlin {
    mingwX64().binaries.sharedLib(listOf(org.jetbrains.kotlin.gradle.plugin.mpp.NativeBuildType.RELEASE)) {
        // Named apart from the JVM program's launcher (ditto-ide.exe): the launcher's name is its app's name, which
        // keys the directory it unpacks into, so each program keeps one unpacked copy of its own.
        baseName = "ditto-ide-native"
        // Links where it is packaged and run (Windows), and in the cloud on request (-Pditto.windowsLink=true: the mingw
        // toolchain cross-links it on Linux, which takes 5 to 6 minutes and a 6 GB compiler heap, so `build` does not).
        linkTaskProvider.configure {
            enabled = System.getProperty("os.name").startsWith("Windows") || providers.gradleProperty("ditto.windowsLink").orNull == "true"
        }
        // Whole-program optimisation once, at link time (ditto-ide-program's build says why).
        freeCompilerArgs += "-Xllvm-module-passes=globaldce"
        // Machine code on every core, where the compiler's own step takes one (76 s for 152 on 4 cores, 12-23): the optimised
        // program is handed to the linker as LLVM's bitcode, which cuts it in parts and compiles them side by side, with
        // the flags the compiler's step has (konan.properties, clangFlags.mingw_x64) and nothing optimised again.
        freeCompilerArgs += "-Xoverride-clang-options=-cc1,-emit-llvm-bc,-disable-llvm-passes,-x,ir,-femulated-tls,-ffunction-sections,-fdata-sections,-triple,x86_64-pc-windows-gnu,-O3"
        // Export toolkit_program_main explicitly: toolkit-crash emits -export:toolkit_dump_linked, which disables MinGW lld's implicit export-all.
        linkerOpts("-Wl,-Xlink=/export:toolkit_program_main,-Xlink=/opt:lldltopartitions=8,-Xlink=/opt:lldlto=0,-Xlink=/opt:lldltocgo=3,-mllvm,-emulated-tls")
        // A part names what it takes from another, and a name of the program's own then met the system library's of the same
        // name (fprintf): so they lose their names, but the one the compiler still looks for (its safepoints').
        freeCompilerArgs += "-Xllvm-lto-passes=internalize<preserve-gv=Kotlin_mm_safePointFunctionPrologue>,globaldce,lto<O3>,strip"
    }
    sourceSets {
        mingwX64Main.dependencies {
            implementation(project(":ditto-ide-program"))
        }
    }
}
