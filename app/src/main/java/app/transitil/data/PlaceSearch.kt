package app.transitil.data

import android.util.LruCache
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.Callback
import okhttp3.HttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import org.json.JSONArray
import org.json.JSONException
import java.io.IOException
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/** Finds addresses and places. Behind an interface so the provider can be replaced. */
interface PlaceSearch {
    /** Throws [IOException] when the service cannot be reached or gives an unusable answer. */
    suspend fun search(query: String, near: GeoPoint?): List<Place>

    /** The same place with its street before the city, if a street is known there. */
    suspend fun withStreet(place: Place): Place
}

/** Terms: https://transitous.org/api/ */
class TransitousPlaceSearch(private val http: OkHttpClient, private val endpoint: HttpUrl, private val reverse: HttpUrl) : PlaceSearch {
    /** The service is run by volunteers, so nothing is asked twice. */
    private val streets = LruCache<GeoPoint, Place>(200)

    override suspend fun withStreet(place: Place): Place {
        if (!place.noStreet) return place
        streets[place.point]?.let { return it }
        val url = reverse.newBuilder()
            .addQueryParameter("place", "${place.point.lat},${place.point.lon}")
            .addQueryParameter("type", "ADDRESS").addQueryParameter("language", "he").build()
        val street = ask(url) { nearestStreet(it, place.point) }
        return place.copy(area = listOfNotNull(street, place.area.ifEmpty { null }).joinToString(", "), noStreet = false).also { streets.put(place.point, it) }
    }

    override suspend fun search(query: String, near: GeoPoint?): List<Place> {
        val url = endpoint.newBuilder()
            .addQueryParameter("text", query)
            .addQueryParameter("language", "he")
            .apply {
                if (near != null) {
                    // About 1 km precision: enough to prefer the right city, without sending the exact position.
                    addQueryParameter("place", "%.2f,%.2f".format(java.util.Locale.ROOT, near.lat, near.lon))
                    addQueryParameter("placeBias", "3")
                }
            }.build()
        return ask(url) { parsePlaces(it, query) }
    }

    private suspend fun <T> ask(url: HttpUrl, parse: (String) -> T): T {
        val response = http.newCall(Request.Builder().url(url).build()).await()
        return withContext(Dispatchers.IO) {
            response.use {
                if (!it.isSuccessful) throw IOException("HTTP ${it.code}")
                try {
                    parse(it.body.string())
                } catch (e: JSONException) {
                    throw IOException("unexpected answer", e)
                }
            }
        }
    }
}

internal fun parsePlaces(json: String, query: String): List<Place> {
    val array = JSONArray(json)
    val numbers = SearchText.tokens(query).filter { it[0].isDigit() }
    return (0 until array.length()).map { array.getJSONObject(it) }
        // Stops come from the timetable on the phone.
        .filter { it.optString("type") != "STOP" }
        .map { item ->
            val areas = item.optJSONArray("areas") ?: JSONArray()
            val area = (0 until areas.length()).map { areas.getJSONObject(it) }
                .firstOrNull { it.optBoolean("default") }?.optString("name").orEmpty()
            Place(
                item.getString("name"), area, GeoPoint(item.getDouble("lat"), item.getDouble("lon")),
                noStreet = item.optString("type") == "PLACE" && item.optString("category") !in SETTLEMENTS,
            )
        }
        .filter { it.point.lat in 29.3..33.6 && it.point.lon in 34.1..35.95 }
        // Two branches in one city are two places. The same address twice is one.
        .fold(emptyList<Place>()) { kept, new ->
            if (kept.any { it.name == new.name && it.area == new.area && !(new.noStreet && it.point.metersTo(new.point) > 300) }) kept else kept + new
        }
        // The service matches "10" with "106"; the exact house number goes first.
        .sortedByDescending { place -> SearchText.tokens(place.name).let { t -> numbers.all { it in t } } }
}

/** A street says nothing about where these are. */
private val SETTLEMENTS = setOf("city", "town", "village", "hamlet", "locality", "borough", "suburb", "quarter", "neighbourhood")

/**
 * The street of the address nearest to [point]. The map has no street for most places with a name. An address at the same spot is theirs.
 * One that is only close may belong to the house next door, so then it says "near". Null when nothing is close.
 */
internal fun nearestStreet(json: String, point: GeoPoint): String? {
    val array = JSONArray(json)
    val (street, meters) = (0 until array.length()).map { array.getJSONObject(it) }
        // Some streets are also there in Latin letters.
        .filter { item -> item.optString("type") == "ADDRESS" && item.optString("street").any { it in 'א'..'ת' } }
        .map { it.getString("street") to GeoPoint(it.getDouble("lat"), it.getDouble("lon")).metersTo(point) }
        .minByOrNull { it.second } ?: return null
    return if (meters <= 15) street else if (meters <= 200) "ליד $street" else null
}

internal suspend fun Call.await(): Response = suspendCancellableCoroutine { cont ->
    enqueue(object : Callback {
        override fun onFailure(call: Call, e: IOException) {
            if (!cont.isCancelled) cont.resumeWithException(e)
        }

        override fun onResponse(call: Call, response: Response) {
            cont.resume(response) { _, value, _ -> value.close() }
        }
    })
    cont.invokeOnCancellation { cancel() }
}
