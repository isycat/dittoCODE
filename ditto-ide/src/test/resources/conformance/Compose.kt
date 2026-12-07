package conformance.compose

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue

@Composable
fun Greeting(name: String) {
    var count by remember { mutableStateOf(0) }
    Label("Hello $name, $count")
    Panel(title = "Count") {
        Label(text())
        count++
    }
}

@Composable
fun Label(text: String) {
    println(text)
}

@Composable
fun Panel(title: String, content: @Composable () -> Unit) {
    Label(title)
    content()
}

val greeting: String
    @Composable get() = remember { "hi" }

@Composable
fun Screen(items: List<String>, footer: () -> Unit) {
    for (item in items) Greeting(item)
    Label(greeting)
    footer()
}

fun text(): String = "plain"
