package app.transitil.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import org.json.JSONException
import org.json.JSONObject
import java.io.IOException
import java.time.DateTimeException
import java.time.Instant
import java.time.OffsetDateTime

/** One vehicle on its way to a stop, as the live source describes it. */
data class LiveVehicle(
    val journey: String,
    val plate: String?,
    val line: LineRef,
    /** When the trip was planned to leave its first stop. Together with the route it identifies the trip in the timetable. */
    val tripStart: Instant,
    val expected: Instant,
    /** When the source last listed it. Null while it still does. See [keepDue]. */
    val lastSeen: Instant? = null,
)

data class LiveSnapshot(val checkedAt: Instant, val vehicles: List<LiveVehicle>)

/** Live arrivals. Behind an interface so the unofficial source can be replaced by the Ministry's. */
interface RealtimeSource {
    /** Throws [IOException] when there is no usable answer. An empty list means that no vehicle is reported. */
    suspend fun arrivals(stopCode: Int): LiveSnapshot

    /** Where a vehicle is now, or null when that is unknown. Throws [IOException] like [arrivals]. */
    suspend fun position(vehicle: LiveVehicle, stopCode: Int): GeoPoint?
}

/** Allows [perMinute] requests in any minute. */
class RequestBudget(private val perMinute: Int, private val clock: () -> Instant) {
    private val sent = ArrayDeque<Instant>()

    /** Takes one request, unless fewer than [keep] others would be left for more important ones. */
    @Synchronized fun take(keep: Int = 0): Boolean {
        val now = clock()
        while (sent.isNotEmpty() && sent.first() <= now.minusSeconds(60)) sent.removeFirst()
        if (sent.size + keep >= perMinute) return false
        sent.addLast(now)
        return true
    }
}

/** The free service at api.ginzburg.io. Unofficial, no key, up to 30 requests a minute. See docs/data-sources.md. */
class GinzburgRealtime(
    private val http: OkHttpClient,
    private val base: HttpUrl,
    private val clock: () -> Instant = Instant::now,
) : RealtimeSource {
    private val budget = RequestBudget(28, clock)

    override suspend fun arrivals(stopCode: Int): LiveSnapshot {
        if (!budget.take()) throw IOException("too many requests")
        val url = base.newBuilder().addPathSegments("siri/get_routes_for_stop/$stopCode").build()
        return http.newCall(Request.Builder().url(url).build()).await().parse { parseLive(it, clock()) }
    }

    override suspend fun position(vehicle: LiveVehicle, stopCode: Int): GeoPoint? {
        val plate = vehicle.plate ?: return null
        if (!budget.take(keep = 10)) return null
        val call = JSONObject()
            .put("jsonrpc", "2.0").put("id", 1).put("method", "tools/call")
            .put("params", JSONObject().put("name", "get_vehicle_location")
                .put("arguments", JSONObject().put("vehicle_plate_number", plate).put("stop_code", stopCode)))
        val request = Request.Builder().url(base.newBuilder().addPathSegment("mcp").build())
            .header("Accept", "application/json, text/event-stream")
            .post(call.toString().toRequestBody("application/json".toMediaType())).build()
        return http.newCall(request).await().parse(::parsePosition)
    }

    private suspend fun <T> Response.parse(read: (String) -> T): T = withContext(Dispatchers.IO) {
        use {
            if (!it.isSuccessful) throw IOException("HTTP ${it.code}")
            try {
                read(it.body.string())
            } catch (e: JSONException) {
                throw IOException("unexpected answer", e)
            } catch (e: DateTimeException) {
                throw IOException("unexpected time", e)
            }
        }
    }
}

private fun JSONObject.text(key: String): String = if (isNull(key)) "" else optString(key)

internal fun parseLive(json: String, checkedAt: Instant): LiveSnapshot {
    val routes = JSONObject(json).getJSONArray("incoming_routes")
    val vehicles = (0 until routes.length()).map { routes.getJSONObject(it) }.mapNotNull { item ->
        val route = item.getJSONObject("route")
        val start = item.text("origin_aimed_departure_time").ifEmpty { return@mapNotNull null }
        val expected = item.text("expected_arrival_time").ifEmpty { return@mapNotNull null }
        LiveVehicle(
            journey = item.text("data_frame_ref") + "/" + route.getInt("id") + "/" + item.text("dated_vehicle_journey_ref"),
            plate = item.text("plate_number").ifEmpty { null },
            line = LineRef(
                routeId = route.getInt("id"),
                number = route.text("short_name"),
                mode = Mode.of(route.getInt("type")),
                agency = route.optJSONObject("agency")?.text("name").orEmpty(),
                description = listOf(route.text("to_city"), route.text("to_stop_name")).filter { it.isNotEmpty() }.distinct().joinToString(", "),
            ),
            tripStart = OffsetDateTime.parse(start).toInstant(),
            expected = OffsetDateTime.parse(expected).toInstant(),
        )
    }
    return LiveSnapshot(checkedAt, vehicles.distinctBy { it.journey })
}

internal fun parsePosition(json: String): GeoPoint? {
    val found = JSONObject(json).optJSONObject("result")?.takeIf { !it.optBoolean("isError") }?.optJSONObject("structuredContent") ?: return null
    val point = GeoPoint(found.optDouble("Latitude"), found.optDouble("Longitude"))
    // Zeros and other impossible places mean that the vehicle does not report where it is.
    return point.takeIf { it.lat in 29.3..33.6 && it.lon in 34.1..35.95 }
}
