# Output markers

```kotl
people.groupBy { it.city }
```

<!-- output -->
| City   | People |
|--------|--------|
| Berlin | 12     |
| Oslo   | 7      |
<!-- /output -->

Text after the table.

```kotl
a + 22
```
<!-- output -->
42
<!-- /output -->

Text after the value.

```kotl
println(report)
```
<!-- output -->
```
name     count
**new**      3
# done
```
<!-- /output -->

- in a list

  ```kotl
  1 + 1
  ```
  <!-- output -->
  2
  <!-- /output -->

Last line.

## Error and pictures

```kotl
nothingNamedThis
```
<!-- output -->
> [!CAUTION]
> Line 1: `nothingNamedThis` is not declared
<!-- /output -->

Markdown picture:

<!-- output -->
![red](data:image/png;base64,iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR42mP8z8DwHwAFBQIAX8jx0gAAAABJRU5ErkJggg==)
<!-- /output -->

HTML picture:

<img alt="red" width="40" src="data:image/png;base64,iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR42mP8z8DwHwAFBQIAX8jx0gAAAABJRU5ErkJggg==">

End.
