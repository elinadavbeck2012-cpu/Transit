package app.transitil.data

object SearchText {
    private const val QUOTES = "\"'`׳״’”“"
    private val central = Regex("(^| )ת מרכזית(?= |$)")
    private val railway = Regex("(^| )ת רכבת(?= |$)")

    /**
     * Must stay identical to normalize() in etl/build_db.py.
     * Goes over the letters by hand, because it runs on every stop and street, and regular expressions took seconds on a phone.
     */
    fun normalize(text: String): String {
        val out = StringBuilder(text.length)
        var gap = false
        for (c in text) when (c) {
            in '0'..'9', in 'a'..'z', in 'A'..'Z', in '\u05d0'..'\u05ea' -> {
                if (gap && out.isNotEmpty()) out.append(' ')
                gap = false
                out.append(if (c in 'A'..'Z') c + 32 else c)
            }
            in QUOTES -> Unit
            else -> gap = true
        }
        val key = out.toString()
        if ("ת מרכזית" !in key && "ת רכבת" !in key) return key
        return key.replace(central, "$1תחנה מרכזית").replace(railway, "$1תחנת רכבת")
    }

    fun tokens(text: String): List<String> = normalize(text).split(' ').filter { it.isNotEmpty() }
}

/** "אשדוד ↔ ירושלים", or one city for a line that stays inside it. */
fun describeEnds(origin: String, dest: String): String {
    // Names look like "stop-city", and a city may itself contain a hyphen only rarely.
    val a = origin.substringAfterLast('-').trim()
    val b = dest.substringAfterLast('-').trim()
    return if (a == b || b.isEmpty()) a else if (a.isEmpty()) b else "$a ↔ $b"
}
