## Side by side

Code blocks in an HTML table, as READMEs set two versions of one change side by side.

<table>
<tr><th>Kotlin &middot; before</th><th>Rust &middot; after</th></tr>
<tr><td>

```kotlin
Modifier
    .height(32.dp)
    .padding(vertical = 4.dp, horizontal = 8.dp)
```

</td><td>

```rust
Modifier::new()
    .height(Dp(32.))
    .padding_symmetric(Dp(8.), Dp(4.))
```

</td></tr>
<tr><td>

```kotlin
onSelected = {
    if (it == state.category) state.clear()
    state.category = it
}
```

</td><td>

```rust
move |index| {
    if category.get() == index {
        history.with_mut(Vec::clear);
    }
    category.set_if_changed(index);
}
```

</td></tr>
</table>

[First link](https://example.com/one) · [Second link](https://example.com/two)

| Left | Right |
| --- | --- |
| **Wide** ![A wide picture](pictures/wide-a.png) | **Also wide** ![Another wide picture](pictures/wide-b.png) |

After the tables.
