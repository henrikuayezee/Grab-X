package io.github.henrikuayezee.grab.data

import android.content.Context
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow

/**
 * One saved post. One row per post ([key] = "platform:id"): saving the same post
 * again moves it to the top instead of adding a duplicate.
 */
@Entity(tableName = "history")
data class HistoryEntry(
    @PrimaryKey val key: String,
    /** The link as pasted, so the post can be looked up again. */
    val url: String,
    val platform: String,
    val name: String,
    val handle: String,
    val savedAt: Long,
    /** The MediaStore item in Movies/Grab. Null for entries imported from the 1.x app. */
    val mediaUri: String?,
    val sizeBytes: Long,
    /** A small square JPEG. Poster URLs are signed and expire, so the image itself is kept. */
    val thumb: ByteArray?,
) {
    override fun equals(other: Any?) = other is HistoryEntry && other.key == key && other.savedAt == savedAt &&
        other.mediaUri == mediaUri
    override fun hashCode() = key.hashCode() * 31 + savedAt.hashCode()
}

@Dao
interface HistoryDao {
    @Query("SELECT * FROM history ORDER BY savedAt DESC")
    fun all(): Flow<List<HistoryEntry>>

    @Upsert
    suspend fun put(entry: HistoryEntry)

    @Upsert
    suspend fun putAll(entries: List<HistoryEntry>)

    @Query("DELETE FROM history WHERE `key` = :key")
    suspend fun remove(key: String)

    @Query("DELETE FROM history")
    suspend fun clear()
}

@Database(entities = [HistoryEntry::class], version = 1, exportSchema = true)
abstract class GrabDatabase : RoomDatabase() {
    abstract fun history(): HistoryDao

    companion object {
        @Volatile private var instance: GrabDatabase? = null

        fun get(context: Context): GrabDatabase = instance ?: synchronized(this) {
            instance ?: Room.databaseBuilder(context.applicationContext, GrabDatabase::class.java, "grab.db")
                .build().also { instance = it }
        }
    }
}
