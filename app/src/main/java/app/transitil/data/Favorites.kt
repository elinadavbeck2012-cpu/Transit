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

@Dao
interface Favorites {
    @Query("select * from stop order by added, id") fun stops(): Flow<List<SavedStop>>
    @Query("select * from line order by added, `key`") fun lines(): Flow<List<SavedLine>>
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun add(stop: SavedStop)
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun add(line: SavedLine)
    @Query("delete from stop where id = :id") suspend fun removeStop(id: Int)
    @Query("delete from line where `key` = :key") suspend fun removeLine(key: String)
}

/** What the user saved. It stays on this phone, and a change of its structure needs a migration: it must never be wiped. */
@Database(entities = [SavedStop::class, SavedLine::class], version = 1)
abstract class UserDb : RoomDatabase() {
    abstract fun favorites(): Favorites

    companion object {
        fun open(context: Context) = Room.databaseBuilder(context, UserDb::class.java, "user.db").build()
    }
}
