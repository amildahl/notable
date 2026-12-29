package com.ethran.notable.data.personal

import android.content.Context
import androidx.room.ColumnInfo
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.Upsert
import com.ethran.notable.data.dbDirPath
import com.ethran.notable.data.getDbDirOrNull
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import java.io.File
import javax.inject.Singleton

/** [strokeId] belongs to the ink block [blockId], which is selected and moved as a whole. */
@Entity(tableName = "stroke_block")
data class StrokeBlock(
    @PrimaryKey val strokeId: String,
    @ColumnInfo(index = true) val pageId: String,
    val blockId: String,
)

/** The text recognized in the handwriting of a page, for searching and exports. The ink is never changed. */
@Entity(tableName = "page_text")
data class PageText(
    @PrimaryKey val pageId: String,
    val text: String,
    /** The page's `updatedAt` when its ink was read, in ms: the text is out of date once the page's is later. */
    val pageUpdatedAt: Long,
)

/** The Mermaid source that the image [imageId] was drawn from. */
@Entity(tableName = "diagram_source")
data class DiagramSource(
    @PrimaryKey val imageId: String,
    @ColumnInfo(index = true) val pageId: String,
    val mermaid: String,
)

@Dao
interface StrokeBlockDao {
    @Query("SELECT * FROM stroke_block")
    suspend fun getAll(): List<StrokeBlock>

    @Upsert
    suspend fun upsert(rows: List<StrokeBlock>)

    @Query("DELETE FROM stroke_block WHERE strokeId IN (:strokeIds)")
    suspend fun delete(strokeIds: List<String>)

    @Query("DELETE FROM stroke_block WHERE pageId = :pageId")
    suspend fun deletePage(pageId: String)
}

@Dao
interface PageTextDao {
    @Query("SELECT * FROM page_text WHERE pageId = :pageId")
    suspend fun get(pageId: String): PageText?

    @Query("SELECT * FROM page_text")
    suspend fun getAll(): List<PageText>

    @Upsert
    suspend fun upsert(row: PageText)

    @Query("DELETE FROM page_text WHERE pageId = :pageId")
    suspend fun deletePage(pageId: String)

    @Query("DELETE FROM page_text")
    suspend fun clear()
}

@Dao
interface DiagramSourceDao {
    @Query("SELECT * FROM diagram_source")
    suspend fun getAll(): List<DiagramSource>

    @Query("SELECT * FROM diagram_source WHERE imageId = :imageId")
    suspend fun get(imageId: String): DiagramSource?

    @Query("SELECT * FROM diagram_source WHERE pageId = :pageId")
    suspend fun getOfPage(pageId: String): List<DiagramSource>

    @Upsert
    suspend fun upsert(rows: List<DiagramSource>)

    @Query("DELETE FROM diagram_source WHERE imageId IN (:imageIds)")
    suspend fun delete(imageIds: List<String>)

    @Query("DELETE FROM diagram_source WHERE pageId = :pageId")
    suspend fun deletePage(pageId: String)
}

/**
 * What the personal features store, beside [com.ethran.notable.data.db.AppDatabase] and never in it: upstream's schema
 * moves on, and must not meet versions of ours. Rows refer to its pages, strokes and images by id only; [PersonalData]
 * removes those left behind.
 *
 * All tables are in version 1, also those that only one feature branch uses: branches that each added their own would
 * have different databases with the same version.
 */
@Database(entities = [StrokeBlock::class, PageText::class, DiagramSource::class], version = 1, exportSchema = true)
abstract class PersonalDatabase : RoomDatabase() {
    abstract fun strokeBlockDao(): StrokeBlockDao
    abstract fun pageTextDao(): PageTextDao
    abstract fun diagramSourceDao(): DiagramSourceDao
}

@Module
@InstallIn(SingletonComponent::class)
object PersonalDatabaseModule {

    // As for AppDatabase, the file is opened by the first query, not here: there may be no storage access yet.
    @Provides
    @Singleton
    fun provideDatabase(@ApplicationContext context: Context): PersonalDatabase = Room.databaseBuilder(
        context, PersonalDatabase::class.java, File(getDbDirOrNull() ?: dbDirPath(), "personal.db").absolutePath
    ).build()

    @Provides
    fun provideStrokeBlockDao(db: PersonalDatabase): StrokeBlockDao = db.strokeBlockDao()

    @Provides
    fun providePageTextDao(db: PersonalDatabase): PageTextDao = db.pageTextDao()

    @Provides
    fun provideDiagramSourceDao(db: PersonalDatabase): DiagramSourceDao = db.diagramSourceDao()
}
