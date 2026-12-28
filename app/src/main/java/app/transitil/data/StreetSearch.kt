package app.transitil.data

import java.io.BufferedReader
import java.io.InputStream
import java.util.zip.GZIPInputStream

/** [point] is on the street, near its middle. */
data class Street(val name: String, val city: String, val point: GeoPoint)

/** [house] is the number the user typed, if any. */
data class StreetMatches(val streets: List<Street>, val house: String?)

/** Every named street, on the phone, so that suggestions follow each letter. Built by etl/build_streets.py. */
class StreetSearch(open: () -> InputStream) {
    private class Entry(val street: Street, val name: String, val city: String)

    /** The same streets without vowel letters, for "אהרון" against "אהרן". */
    private val loose by lazy { entries.map { Entry(it.street, loosen(it.name), loosen(it.city)) } }

    private val entries: List<Entry> by lazy {
        GZIPInputStream(open()).bufferedReader().use(::read)
    }

    private fun read(reader: BufferedReader): List<Entry> {
        val list = ArrayList<Entry>(40_000)
        var city = ""
        var cityKey = ""
        reader.forEachLine { line ->
            if (line.startsWith("=")) {
                city = line.substring(1)
                cityKey = key(city)
            } else {
                val (name, lat, lon) = line.split('\t')
                list += Entry(Street(name, city, GeoPoint(lat.toInt() / 1e5, lon.toInt() / 1e5)), key(name), cityKey)
            }
        }
        return list
    }

    /** Reads the list before the first letter is typed. */
    fun warmUp() { loose.size }

    fun search(query: String, near: GeoPoint?, limit: Int): StreetMatches {
        val typed = key(query).trim().split(' ').filter { it.isNotEmpty() }
        val words = if (typed.size > 1 && typed[0] in STREET_WORDS) typed.drop(1) else typed
        if (words.none { it[0].isLetter() }) return StreetMatches(emptyList(), null)
        val exact = match(entries, words, near, limit)
        return if (exact.streets.isNotEmpty()) exact else match(loose, words.map { loosen(it) }, near, limit)
    }

    private fun match(entries: List<Entry>, words: List<String>, near: GeoPoint?, limit: Int): StreetMatches {
        // A number may be part of the name, as in "1948". Only when it is not, it is a house number.
        val whole = find(entries, words, near, limit)
        if (whole.isNotEmpty()) return StreetMatches(whole, null)
        val house = words.lastOrNull { it[0].isDigit() } ?: return StreetMatches(emptyList(), null)
        return StreetMatches(find(entries, words - house, near, limit), house)
    }

    private fun find(entries: List<Entry>, words: List<String>, near: GeoPoint?, limit: Int): List<Street> {
        val starts = words.map { " $it" }
        val joined = words.joinToString(" ", " ", " ")
        return entries.asSequence()
            .filter { e -> starts.all { it in e.name || it in e.city } && starts.any { it in e.name } }
            .map { e ->
                // Words that name the city say nothing about how well the street fits.
                val own = words.filter { " $it" in e.name }
                val rank = when {
                    e.name == joined || own.size == e.name.count { it == ' ' } - 1 && own.all { " $it " in e.name } -> 0
                    e.name.startsWith(" " + own.first()) -> 1
                    else -> 2
                }
                Triple(e.street, rank, near?.metersTo(e.street.point) ?: 0.0)
            }
            .sortedWith(compareBy({ it.second }, { it.third }, { it.first.name.length }, { it.first.city }))
            .take(limit).map { it.first }.toList()
    }

    companion object {
        private val STREET_WORDS = setOf("רחוב", "רח")

        /** Words between single spaces. Double yod and vav are spelled both ways. */
        internal fun key(text: String): String =
            " " + SearchText.normalize(text).replace("יי", "י").replace("וו", "ו") + " "

        /** The answer that is this house on this street, if the service knows it. */
        fun exactHouse(street: Street, house: String, answers: List<Place>): Place? {
            val wanted = key("${street.name} $house").trim().split(' ').toSet()
            return answers.firstOrNull { key(it.name).trim().split(' ').toSet() == wanted && it.point.metersTo(street.point) < SAME_STREET_M }
                ?.copy(name = "${street.name} $house", area = street.city)
        }

        /** Answers that are not one of [streets] again. */
        fun others(streets: List<Street>, answers: List<Place>): List<Place> = answers.filter { place ->
            streets.none { key(it.name) == key(place.name) && it.point.metersTo(place.point) < SAME_STREET_M }
        }

        /** Without vav and yod, except where they begin a word. */
        private fun loosen(key: String) = buildString(key.length) {
            key.forEachIndexed { i, c -> if (c != 'ו' && c != 'י' || i == 0 || key[i - 1] == ' ') append(c) }
        }

        private const val SAME_STREET_M = 5_000
    }
}
