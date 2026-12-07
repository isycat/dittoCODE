# Markdown in moonshine

A paragraph with **bold**, *italic*, ***both***, ~~struck~~, `inline code`, a [link](https://example.com) and an
autolinked https://example.com/path. A line
broken by two spaces.

## Lists

- One
- Two, with a nested list
  - Nested **bold**
  - Nested `code`
- Three

1. First
2. Second
   1. Inner
3. Third

- [ ] A task to do
- [x] A task done

### Code

```kotlin
fun main() {
    val greeting = "Hello, $name"
    println(greeting) // says hello
}
```

```yaml
name: moonshine
items:
  - one: 1
```

    indented code block

> A quote, with **bold** inside,
> and a second line.
>
> > A nested quote.

#### A table

| Name | Value | Notes |
|:-----|------:|:-----:|
| one | 1 | left, right, centre |
| two | 22 | `code` in a cell |

---

##### Fifth level

###### Sixth level

Text with a footnote.[^1] And <kbd>Ctrl</kbd>+<kbd>S</kbd>.

[^1]: The footnote.
