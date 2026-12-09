package com.michael.myandroidai

/**
 * Converts assistant Markdown/status output into plain, speakable text.
 * Keep this shared by every Android TextToSpeech entry point.
 */
object SpeechTextSanitizer {
    private val codeFence = Regex("(?s)```.*?```")
    private val markdownLink = Regex("""\[([^\]]+)]\((?:https?://)?[^)]+\)""")
    private val heading = Regex("""(?m)^\s{0,3}#{1,6}\s*""")
    private val emphasis = Regex("""(\*\*|__)(.*?)\1""")
    private val markup = Regex("""[*_~`#>]+""")
    private val bullet = Regex("""(?m)^\s*[-•]+\s*""")
    private val whitespace = Regex("""\s+""")

    fun clean(input: String?): String {
        var value = input.orEmpty()
        if (value.isBlank()) return ""
        value = value.replace(codeFence, " ")
        value = value.replace(markdownLink) { it.groupValues[1] }
        value = value.replace(heading, "")
        value = value.replace(emphasis, "$2")
        value = value.replace(bullet, " ")
        value = value.replace(markup, " ")
        value = value.replace(Regex("""https?://\S+"""), " ")
        value = value.replace(Regex("""(?i)^\s*(thinking|processing|loading)(?:\.{2,}|…)?\s*$"""), "")
        value = value.replace(Regex("""[.…]{2,}"""), " ")
        value = value.replace(whitespace, " ").trim()
        return value
    }
}
