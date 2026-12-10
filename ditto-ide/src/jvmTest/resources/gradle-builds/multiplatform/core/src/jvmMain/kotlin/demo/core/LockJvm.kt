package demo.core

actual typealias Lock = java.util.concurrent.locks.ReentrantLock

actual open class Named actual constructor(actual val name: String) {
    fun upper() = name.uppercase() + shared()
}
