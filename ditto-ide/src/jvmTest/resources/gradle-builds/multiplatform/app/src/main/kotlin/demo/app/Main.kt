package demo.app

import demo.shared.Affection
import demo.shared.jvmOnly
import demo.shared.platformName

fun main() {
    val affection = Affection(0)
    affection.raise(5)
    println("${platformName()} ${affection.current.value} ${jvmOnly(affection)}")
}

internal fun internalOfApp() = demo.lib.Person("a").name + demo.lib.guarded()
