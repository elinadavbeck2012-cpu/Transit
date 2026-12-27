package app.transitil.data

object SearchText {
    private val quotes = Regex("[\"'`׳״’”“]")
    private val other = Regex("[^0-9A-Za-z\\u05d0-\\u05ea]+")

    private val central = Regex("(^| )ת מרכזית(?= |$)")
    private val railway = Regex("(^| )ת רכבת(?= |$)")

    /** Must stay identical to normalize() in etl/build_db.py. */
    fun normalize(text: String): String =
        text.replace(quotes, "").replace(other, " ").lowercase().trim()
            .replace(central, "$1תחנה מרכזית").replace(railway, "$1תחנת רכבת")

    fun tokens(text: String): List<String> = normalize(text).split(' ').filter { it.isNotEmpty() }
}

/** "אשדוד ↔ ירושלים", or one city for a line that stays inside it. */
fun describeEnds(origin: String, dest: String): String {
    // Names look like "stop-city", and a city may itself contain a hyphen only rarely.
    val a = origin.substringAfterLast('-').trim()
    val b = dest.substringAfterLast('-').trim()
    return if (a == b || b.isEmpty()) a else if (a.isEmpty()) b else "$a ↔ $b"
}
