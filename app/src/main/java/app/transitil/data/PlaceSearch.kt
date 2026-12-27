package app.transitil.data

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
}

/** Terms: https://transitous.org/api/ */
class TransitousPlaceSearch(private val http: OkHttpClient, private val endpoint: HttpUrl) : PlaceSearch {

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
        val response = http.newCall(Request.Builder().url(url).build()).await()
        return withContext(Dispatchers.IO) {
            response.use {
                if (!it.isSuccessful) throw IOException("HTTP ${it.code}")
                try {
                    parsePlaces(it.body.string(), query)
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
            Place(item.getString("name"), area, GeoPoint(item.getDouble("lat"), item.getDouble("lon")))
        }
        .filter { it.point.lat in 29.3..33.6 && it.point.lon in 34.1..35.95 }
        .distinctBy { it.name to it.area }
        // The service matches "10" with "106"; the exact house number goes first.
        .sortedByDescending { place -> SearchText.tokens(place.name).let { t -> numbers.all { it in t } } }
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
