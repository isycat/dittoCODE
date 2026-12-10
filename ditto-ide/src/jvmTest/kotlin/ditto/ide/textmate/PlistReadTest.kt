package ditto.ide.textmate

import org.w3c.dom.Element
import org.w3c.dom.Node
import javax.xml.parsers.DocumentBuilderFactory
import kotlin.test.Test
import kotlin.test.assertEquals

/** RawData's property list reader (common code) reads what the JVM's DOM reader reads, value for value. */
class PlistReadTest {
    @Test
    fun theBundledKotlinGrammar() {
        val text = javaClass.getResource("/ditto/ide/grammars/kotlin/syntaxes/Kotlin.tmLanguage")!!.readText()
        assertEquals(dom(text), RawData.plist(text))
    }

    @Test
    fun entitiesCdataCommentsAndDoctype() {
        val text = """<?xml version="1.0" encoding="UTF-8"?>
            <!DOCTYPE plist PUBLIC "-//Apple//DTD PLIST 1.0//EN" "http://www.apple.com/DTDs/PropertyList-1.0.dtd">
            <!-- a theme -->
            <plist version="1.0"><dict>
              <key>name</key><string>a &lt;b&gt; &amp; &quot;c&quot; &apos;d&apos; &#65;&#x42;&#x1F600;</string>
              <key>match</key><string><![CDATA[(?<=\s)<x>&]]></string>
              <key>lines</key><string>one${"\r\n"}two${"\r"}three</string>
              <key>empty</key><string/>
              <key>list</key><array><integer> 3 </integer><real>1.5</real><true/><false/><dict/></array>
              <!-- between -->
              <key>attr</key><string id='a>b'>x</string>
            </dict></plist>"""
        assertEquals(dom(text), RawData.plist(text))
    }

    /** The JVM's DOM reader, its DTD never fetched, as RawData read property lists before it was common code. */
    private fun dom(text: String): Any? {
        val factory = DocumentBuilderFactory.newInstance().apply {
            isNamespaceAware = false
            isValidating = false
            setFeature("http://apache.org/xml/features/nonvalidating/load-external-dtd", false)
        }
        val root = factory.newDocumentBuilder().parse(org.xml.sax.InputSource(java.io.StringReader(text))).documentElement
        return children(root).firstOrNull()?.let(::value)
    }

    private fun children(element: Element): List<Element> = buildList {
        var node = element.firstChild
        while (node != null) {
            if (node.nodeType == Node.ELEMENT_NODE) add(node as Element)
            node = node.nextSibling
        }
    }

    private fun value(element: Element): Any? = when (element.tagName) {
        "dict" -> LinkedHashMap<String, Any?>().apply { children(element).chunked(2).filter { it.size == 2 }.forEach { (k, v) -> put(k.textContent, value(v)) } }
        "array" -> children(element).map(::value)
        "string", "date", "data" -> element.textContent
        "integer" -> element.textContent.trim().toInt().toDouble()
        "real" -> element.textContent.trim().toDouble()
        "true" -> true
        "false" -> false
        else -> null
    }
}
