package ditto.commonmark

/** One example of a spec file (commonmark's spec.txt format): its Markdown, its section and its number in the file. */
class SpecExample(val number: Int, val section: String, val info: String, val markdown: String)

/** The examples of a spec file, numbered from 1 in the order they come; `→` stands for a tab, as the spec writes it. */
fun specExamples(text: String): List<SpecExample> {
    val fence = "````````````````````````````````"
    val examples = ArrayList<SpecExample>()
    var section = ""
    var lines: MutableList<String>? = null
    var info = ""
    var inMarkdown = false
    for (line in text.split('\n')) {
        when {
            lines == null && line.startsWith("$fence example") -> {
                lines = ArrayList()
                info = line.removePrefix("$fence example").trim()
                inMarkdown = true
            }
            lines == null && line.startsWith("#") -> section = line.trimStart('#').trim()
            lines != null && line == fence -> {
                examples.add(SpecExample(examples.size + 1, section, info, lines.joinToString("") { "$it\n" }.replace('→', '\t')))
                lines = null
            }
            lines != null && inMarkdown && line == "." -> inMarkdown = false
            lines != null && inMarkdown -> lines.add(line)
        }
    }
    return examples
}
