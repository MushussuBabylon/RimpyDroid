package com.rimpydroid.manager.core

/**
 * The words the core says to the person (a problem with the load order, the note of a fix) go through here, so the UI
 * layer can put them in the language of the app. [translate] is set once by the UI; without it (tests) the text stays
 * English. A text is an English sentence with {0}, {1} for the values; the translations keep the same placeholders.
 */
object Msg {

    /** English text in, the same text in the language of the app out. */
    @Volatile
    var translate: (String) -> String = { it }

    /**
     * True while the language of the app reads from the right (Arabic, Persian). The values that are put into a text are
     * then laid out as islands (see [Bidi.isolate]), so that a size or a mod name inside a sentence is not reordered.
     */
    @Volatile
    var rtl: Boolean = false

    private val placeholder = Regex("""\{(\d)\}""")

    /** A value that is put into a text as it is: it is made of islands already (see [NameList]) and must not be wrapped again. */
    class Plain(val text: String) {
        override fun toString(): String = text
    }

    /** [template] (already translated) with the [args] put in for {0}, {1}, ... in one pass (a value is never searched for placeholders). */
    fun fill(template: String, args: List<Any?>): String {
        if (args.isEmpty()) return template
        val isolate = rtl
        return placeholder.replace(template) { m ->
            val raw = args.getOrNull(m.groupValues[1].toInt())
            when {
                raw == null -> m.value
                isolate && raw !is Plain && raw !is NameList -> Bidi.isolate(raw.toString())
                else -> raw.toString()
            }
        }
    }

    /** [template] translated, and the [args] put in for {0}, {1}, ... in one pass (a value is never searched for placeholders). */
    fun t(template: String, args: List<Any?>): String = fill(translate(template), args)

    fun t(template: String, vararg args: Any?): String = t(template, args.toList())

    /** A name in quotes of the language ("Name" in English, «Name» in Russian). */
    fun quoted(name: String): String = t("\"{0}\"", name)

    /**
     * Names joined the way the language does it (a comma; the Arabic comma in Arabic). Empty list gives an empty text.
     * In a right-to-left language each name is an island, unless [isolate] is false (the names are islands already).
     */
    fun join(items: List<String>, isolate: Boolean = true): String {
        if (items.isEmpty()) return ""
        // the separator is whatever the language puts between "{0}" and "{1}"
        val separator = translate("{0}, {1}").replace("{0}", "").replace("{1}", "")
        return items.joinToString(separator) { if (rtl && isolate) Bidi.isolate(it) else it }
    }
}

/**
 * Some names for a sentence: the first ones, and "and N more" for the rest. Turned into text only when it is shown, so
 * it follows a change of language without the problems being worked out again.
 */
data class NameList(val names: List<String>, val more: Int = 0, val quote: Boolean = true) {
    override fun toString(): String {
        // a quoted name is an island already (Msg.quoted), a bare one is made an island by join
        val shown = Msg.join(names.map { if (quote) Msg.quoted(it) else it }, isolate = !quote)
        return if (more > 0) Msg.t("{0} and {1} more", Msg.Plain(shown), more) else shown
    }
}
