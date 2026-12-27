package app.transitil.data

import android.content.Context
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import kotlinx.coroutines.flow.Flow

/** Names are kept too, so that a favourite which left the timetable can still be shown and removed. */
@Entity(tableName = "stop")
data class SavedStop(@PrimaryKey val id: Int, val code: Int?, val name: String, val city: String, val added: Long)

@Entity(tableName = "line")
data class SavedLine(@PrimaryKey val key: String, val number: String, val mode: Mode, val agency: String, val description: String, val added: Long)

enum class PlaceIcon { HOME, SCHOOL, WORK, STAR }

/** A place with a name of the user's own, such as "home". [address] is how the search found it. */
@Entity(tableName = "place")
data class SavedPlace(
    @PrimaryKey(autoGenerate = true) val id: Int, val name: String, val icon: PlaceIcon,
    val address: String, val area: String, val lat: Double, val lon: Double,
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

    @Query("select * from place order by icon = 'HOME' desc, id") fun places(): Flow<List<SavedPlace>>
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun add(place: SavedPlace)
    @Query("delete from place where id = :id") suspend fun removePlace(id: Int)

    @Query("select * from recent order by used desc limit 6") fun recent(): Flow<List<RecentPlace>>
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun add(place: RecentPlace)
    @Query("delete from recent where used not in (select used from recent order by used desc limit 6)") suspend fun trimRecent()
    @Query("delete from recent") suspend fun clearRecent()
}

/** What the user saved. It stays on this phone, and a change of its structure needs a migration: it must never be wiped. */
@Database(entities = [SavedStop::class, SavedLine::class, SavedPlace::class, RecentPlace::class], version = 1)
abstract class UserDb : RoomDatabase() {
    abstract fun favorites(): Favorites

    companion object {
        fun open(context: Context) = Room.databaseBuilder(context, UserDb::class.java, "user.db").build()
    }
}
