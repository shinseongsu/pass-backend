package com.pass.insight.domain

/**
 * Plain text of a filing's HTML or XML (DART `document.xml`, EDGAR primary documents): scripts and styles dropped, block
 * tags become line breaks, the common entities decoded, spaces collapsed. Nothing is interpreted beyond that.
 */
object PlainText {
    private val DROP = Regex("<(script|style|head)\\b.*?</\\1>", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
    private val BLOCK = Regex("</?(p|div|br|tr|li|h[1-6]|table|title|section|td)\\b[^>]*>", RegexOption.IGNORE_CASE)
    private val TAG = Regex("<[^>]+>")
    private val SPACES = Regex("[ \\t\\u00a0]+")
    private val LINES = Regex("\\s*\\n\\s*")
    private val NUMERIC = Regex("&#(x?)([0-9a-fA-F]+);")

    fun of(markup: String): String {
        var text = DROP.replace(markup, " ")
        text = BLOCK.replace(text, "\n")
        text = TAG.replace(text, " ")
        text = text.replace("&nbsp;", " ").replace("&amp;", "&").replace("&lt;", "<").replace("&gt;", ">").replace("&quot;", "\"")
            .replace("&apos;", "'")
        text = NUMERIC.replace(text) { m ->
            val code = m.groupValues[2].toIntOrNull(if (m.groupValues[1].isEmpty()) 10 else 16)
            if (code == null || !Character.isValidCodePoint(code)) " " else String(Character.toChars(code))
        }
        return LINES.replace(SPACES.replace(text, " "), "\n").trim()
    }
}
