plugins {
    kotlin("multiplatform")
    kotlin("plugin.allopen")
}
kotlin {
    jvm()
    linuxX64()
}
allOpen.annotation("acme.shared.Open")
