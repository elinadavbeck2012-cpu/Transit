package app.transitil

import android.app.Application
import app.transitil.alerts.Alerts
import app.transitil.alerts.PhoneAlerts
import app.transitil.data.AppUpdates
import app.transitil.data.Favorites
import app.transitil.data.GinzburgRealtime
import app.transitil.data.PlaceSearch
import app.transitil.data.RealtimeSource
import app.transitil.data.RoutePlanner
import app.transitil.data.StreetSearch
import app.transitil.data.TimetableStore
import app.transitil.data.TimetableUpdateWorker
import app.transitil.data.TransitousPlaceSearch
import app.transitil.data.TransitousRoutePlanner
import app.transitil.data.UserDb
import app.transitil.location.AndroidLocationSource
import app.transitil.location.LocationSource
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient

/** Everything the screens need. Outside services sit behind interfaces so they can be replaced. */
interface Services {
    val timetable: TimetableStore
    val places: PlaceSearch
    val streets: StreetSearch
    val location: LocationSource
    val realtime: RealtimeSource
    val routes: RoutePlanner
    val updates: AppUpdates
    val favorites: Favorites
    val alerts: Alerts
}

open class TransitApp : Application() {
    lateinit var services: Services
        protected set
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    override fun onCreate() {
        super.onCreate()
        services = createServices()
        scope.launch { services.timetable.start() }
        scope.launch { services.streets.warmUp() }
        scheduleWork()
    }

    protected open fun scheduleWork() = TimetableUpdateWorker.schedule(this)

    protected open fun createServices(): Services {
        val http = OkHttpClient.Builder()
            .callTimeout(90, TimeUnit.SECONDS)
            .connectTimeout(10, TimeUnit.SECONDS)
            // Transitous asks every client to name itself and give a way to reach its authors.
            .addInterceptor { chain ->
                chain.proceed(chain.request().newBuilder().header("User-Agent", "TransitIL/${BuildConfig.VERSION_NAME} (+$REPOSITORY)").build())
            }.build()
        return object : Services {
            override val timetable = TimetableStore(this@TransitApp, http, "$REPOSITORY/releases/download/timetable".toHttpUrl())
            override val places = TransitousPlaceSearch(
                http, "https://api.transitous.org/api/v1/geocode".toHttpUrl(), "https://api.transitous.org/api/v1/reverse-geocode".toHttpUrl(),
            )
            override val streets = StreetSearch { assets.open("streets.bin") }
            override val routes = TransitousRoutePlanner(
                http.newBuilder().callTimeout(30, TimeUnit.SECONDS).build(), "https://api.transitous.org/api/v5/plan".toHttpUrl(),
            )
            // The whole app is about 30 MB, which takes a while on a slow connection.
            override val updates = AppUpdates(
                this@TransitApp, http.newBuilder().callTimeout(15, TimeUnit.MINUTES).build(), BuildConfig.UPDATES_URL.toHttpUrl(), BuildConfig.VERSION_CODE,
            )
            override val favorites = UserDb.open(this@TransitApp).favorites()
            override val alerts = PhoneAlerts(this@TransitApp)
            override val location = AndroidLocationSource(this@TransitApp)
            // An answer that takes longer is of no use to someone at a stop.
            override val realtime = GinzburgRealtime(
                http.newBuilder().callTimeout(12, TimeUnit.SECONDS).build(), "https://api.ginzburg.io/il_transport".toHttpUrl(),
            )
        }
    }

    companion object {
        const val REPOSITORY = "https://github.com/elinadavbeck2012-cpu/Transit"
    }
}
