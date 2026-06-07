package com.example.data

import androidx.room.*
import kotlinx.coroutines.flow.Flow

@Entity(tableName = "doc_history")
data class DocHistory(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val uriString: String,              // Store Uri string to re-open
    val fileName: String,               // File display name
    val fileSize: Long,                 // File size in bytes
    val fileType: String,               // "PDF", "PPT", or "HWP"
    val lastOpened: Long,               // timestamp
    val isFavorite: Boolean = false,    // Marked as favorite
    val presenterNotes: String = "",    // Speaker notes
    val summary: String = "",           // Gemini-generated document outline/summary
    val editedPagesJson: String = ""    // Store user-edited page titles/bullets/text
)

@Dao
interface DocHistoryDao {
    @Query("SELECT * FROM doc_history ORDER BY lastOpened DESC")
    fun getAllHistory(): Flow<List<DocHistory>>

    @Query("SELECT * FROM doc_history WHERE isFavorite = 1 ORDER BY lastOpened DESC")
    fun getFavorites(): Flow<List<DocHistory>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(doc: DocHistory): Long

    @Update
    suspend fun update(doc: DocHistory)

    @Query("DELETE FROM doc_history WHERE id = :id")
    suspend fun deleteById(id: Long)

    @Query("DELETE FROM doc_history")
    suspend fun clearAll()

    @Query("SELECT * FROM doc_history WHERE uriString = :uri LIMIT 1")
    suspend fun getByUri(uri: String): DocHistory?
}

@Database(entities = [DocHistory::class], version = 2, exportSchema = false)
abstract class DocDatabase : RoomDatabase() {
    abstract val docHistoryDao: DocHistoryDao
}

class DocRepository(private val dao: DocHistoryDao) {
    val allHistory: Flow<List<DocHistory>> = dao.getAllHistory()
    val favorites: Flow<List<DocHistory>> = dao.getFavorites()

    suspend fun getByUri(uriString: String): DocHistory? = dao.getByUri(uriString)

    suspend fun insert(doc: DocHistory): Long = dao.insert(doc)

    suspend fun update(doc: DocHistory) = dao.update(doc)

    suspend fun delete(id: Long) = dao.deleteById(id)

    suspend fun clearAll() = dao.clearAll()
}
