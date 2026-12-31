package app.transitil.data

import android.content.Context
import androidx.room.ColumnInfo
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.Transaction
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import kotlinx.coroutines.flow.Flow

/** Names are kept too, so that a favourite which left the timetable can still be shown and removed. */
@Entity(tableName = "stop")
data class SavedStop(@PrimaryKey val id: Int, val code: Int?, val name: String, val city: String, val added: Long)

@Entity(tableName = "line")
data class SavedLine(@PrimaryKey val key: String, val number: String, val mode: Mode, val agency: String, val description: String, val added: Long)

/** Kept by name on the phone: more may be added, but none may be renamed or removed. */
enum class PlaceIcon {
    HOME, SCHOOL, WORK, STAR,
    HEART, PEOPLE, FAMILY, MALL, SHOP, FOOD, CAFE, BASKETBALL, GYM,
    SPORT, POOL, MUSIC, ART, GAME, MOVIE, BOOK, SYNAGOGUE, CAMP,
    HEALTH, PARK, BEACH, PET, OFFICE, BANK, HAIR, PLANE, GIFT,
}

/** A place with a name of the user's own, such as "home". [address] is how the search found it. */
@Entity(tableName = "place")
data class SavedPlace(
    @PrimaryKey(autoGenerate = true) val id: Int, val name: String, val icon: PlaceIcon,
    val address: String, val area: String, val lat: Double, val lon: Double,
    /** The order that the user chose. */
    @ColumnInfo(defaultValue = "0") val position: Int = 0,
) {
    /** Routes show the user's own name for it. */
    fun asPlace() = Place(name, address, GeoPoint(lat, lon))
}

/** Where the user planned to go lately. */
@Entity(tableName = "recent", primaryKeys = ["name", "area"])
data class RecentPlace(val name: String, val area: String, val lat: Double, val lon: Double, val used: Long) {
    fun asPlace() = Place(name, area, GeoPoint(lat, lon))
}

@Dao
interface Favorites {
    @Query("select * from stop order by added, id") fun stops(): Flow<List<SavedStop>>
    @Query("select * from line order by added, `key`") fun lines(): Flow<List<SavedLine>>
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun add(stop: SavedStop)
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun add(line: SavedLine)
    @Query("delete from stop where id = :id") suspend fun removeStop(id: Int)
    @Query("delete from line where `key` = :key") suspend fun removeLine(key: String)

    @Query("select * from place order by position, id") fun places(): Flow<List<SavedPlace>>
    @Query("select * from place order by position, id") suspend fun placesNow(): List<SavedPlace>
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun add(place: SavedPlace)
    @Query("update place set position = :position where id = :id") suspend fun setPosition(id: Int, position: Int)

    /** An edited place stays where it is. A new one goes last, but home goes first. */
    @Transaction suspend fun save(place: SavedPlace) {
        val all = placesNow()
        val position = all.firstOrNull { it.id == place.id }?.position
            ?: if (all.isEmpty()) 0 else if (place.icon == PlaceIcon.HOME) all.first().position - 1 else all.last().position + 1
        add(place.copy(position = position))
    }

    /** Changes places with the one before it or after it. */
    @Transaction suspend fun movePlace(id: Int, later: Boolean) {
        val ids = placesNow().map { it.id }.toMutableList()
        val from = ids.indexOf(id)
        val to = if (later) from + 1 else from - 1
        if (from < 0 || to !in ids.indices) return
        ids.add(to, ids.removeAt(from))
        ids.forEachIndexed { i, each -> setPosition(each, i) }
    }
    @Query("delete from place where id = :id") suspend fun removePlace(id: Int)

    @Query("select * from recent order by used desc limit 6") fun recent(): Flow<List<RecentPlace>>
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun add(place: RecentPlace)
    @Query("delete from recent where used not in (select used from recent order by used desc limit 6)") suspend fun trimRecent()
    @Query("delete from recent") suspend fun clearRecent()
}

/** What the user saved. It stays on this phone, and a change of its structure needs a migration: it must never be wiped. */
@Database(entities = [SavedStop::class, SavedLine::class, SavedPlace::class, RecentPlace::class], version = 2)
abstract class UserDb : RoomDatabase() {
    abstract fun favorites(): Favorites

    companion object {
        /** Until version 1.6 home was first and the others followed by age. They stay that way until the user moves them. */
        private val ORDER_OF_PLACES = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("alter table place add column position integer not null default 0")
                db.execSQL("update place set position = case when icon = 'HOME' then 0 else id end")
            }
        }

        fun open(context: Context) = Room.databaseBuilder(context, UserDb::class.java, "user.db").addMigrations(ORDER_OF_PLACES).build()
    }
}
