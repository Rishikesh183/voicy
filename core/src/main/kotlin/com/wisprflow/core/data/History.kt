package com.wisprflow.core.data

import android.content.Context
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import kotlinx.coroutines.flow.Flow

@Entity(tableName = "dictations")
data class Dictation(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val createdAt: Long,
    val rawText: String,
    val cleanedText: String,
    val mode: String,
    val sttEngine: String,
    val cleanupEngine: String,
    val language: String,
    val audioMs: Long,
    val sttMs: Long,
    val cleanupMs: Long,
)

@Dao
interface DictationDao {
    @Insert
    suspend fun insert(d: Dictation): Long

    @Query(
        "SELECT * FROM dictations WHERE (:q = '' OR cleanedText LIKE '%' || :q || '%' OR rawText LIKE '%' || :q || '%') " +
            "ORDER BY createdAt DESC LIMIT :limit"
    )
    fun observe(q: String, limit: Int): Flow<List<Dictation>>

    @Query("DELETE FROM dictations WHERE id = :id")
    suspend fun delete(id: Long)

    @Query("DELETE FROM dictations")
    suspend fun deleteAll()

    @Query("DELETE FROM dictations WHERE createdAt < :before")
    suspend fun deleteOlderThan(before: Long): Int
}

@Database(entities = [Dictation::class], version = 1, exportSchema = true)
abstract class HistoryDatabase : RoomDatabase() {
    abstract fun dictations(): DictationDao

    companion object {
        fun build(context: Context): HistoryDatabase =
            Room.databaseBuilder(context, HistoryDatabase::class.java, "history.db").build()
    }
}

class HistoryRepository(private val dao: DictationDao) {
    fun observe(query: String = "", limit: Int = 500): Flow<List<Dictation>> = dao.observe(query.trim(), limit)
    suspend fun add(d: Dictation): Long = dao.insert(d)
    suspend fun delete(id: Long) = dao.delete(id)
    suspend fun deleteAll() = dao.deleteAll()

    /** Applies the auto-delete setting. Returns rows removed. */
    suspend fun prune(retentionDays: Int, now: Long = System.currentTimeMillis()): Int {
        if (retentionDays <= 0) return 0
        return dao.deleteOlderThan(now - retentionDays * 24L * 60 * 60 * 1000)
    }
}
