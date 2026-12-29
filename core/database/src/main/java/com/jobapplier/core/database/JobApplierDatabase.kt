package com.jobapplier.core.database

import android.content.Context
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Index
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import kotlinx.coroutines.flow.Flow

@Entity(
    tableName = "jobs",
    indices = [
        Index(value = ["url"], unique = true),
        Index(value = ["status"]),
        Index(value = ["platform"])
    ]
)
data class JobEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val url: String,
    val platform: String,
    val company: String,
    val title: String,
    val location: String,
    val matchScore: Int?,
    val matchReasoning: String,
    val status: String,
    val notes: String,
    val jdText: String,
    val matchDetailsJson: String,
    val postedAt: String,
    val postedTimestamp: String,
    val applyType: String,
    val salary: String,
    val discoveredAtMs: Long,
    val updatedAtMs: Long
)

@Entity(
    tableName = "career_sites",
    indices = [Index(value = ["ats", "slug"], unique = true)]
)
data class CareerSiteEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val company: String,
    val ats: String,
    val slug: String,
    val category: String,
    val careerUrl: String,
    val slot: Int,
    val enabled: Boolean = true
)

@Entity(
    tableName = "cover_letters",
    indices = [Index(value = ["createdAtMs"])]
)
data class CoverLetterEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val companyName: String,
    val position: String,
    val hiringManager: String,
    val companyAddress: String,
    val fileName: String,
    val displayPath: String,
    val contentUri: String,
    val generatedDate: String,
    val createdAtMs: Long
)

@Dao
interface JobDao {
    @Query("SELECT * FROM jobs ORDER BY COALESCE(matchScore, -1) DESC, updatedAtMs DESC")
    fun observeAllJobs(): Flow<List<JobEntity>>

    @Query("SELECT * FROM jobs WHERE url = :url LIMIT 1")
    suspend fun getByUrl(url: String): JobEntity?

    @Query("SELECT * FROM jobs WHERE id = :id LIMIT 1")
    suspend fun getById(id: Long): JobEntity?

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertJob(job: JobEntity): Long

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertJob(job: JobEntity): Long

    @Query("UPDATE jobs SET status = :status, notes = :notes, updatedAtMs = :updatedAtMs WHERE id = :id")
    suspend fun updateStatus(id: Long, status: String, notes: String, updatedAtMs: Long)

    @Query("DELETE FROM jobs WHERE id = :id")
    suspend fun deleteById(id: Long)

    @Query("DELETE FROM jobs WHERE status IN ('DISCOVERED', 'SKIPPED') AND discoveredAtMs < :cutoffMs")
    suspend fun pruneOldNonSubmitted(cutoffMs: Long): Int
}

@Dao
interface CareerSiteDao {
    @Query("SELECT * FROM career_sites ORDER BY slot ASC, company ASC")
    fun observeAllSites(): Flow<List<CareerSiteEntity>>

    @Query("SELECT * FROM career_sites WHERE enabled = 1 ORDER BY slot ASC, company ASC")
    suspend fun getEnabledSites(): List<CareerSiteEntity>

    @Query("SELECT COUNT(*) FROM career_sites")
    suspend fun count(): Int

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertAll(sites: List<CareerSiteEntity>)

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertSite(site: CareerSiteEntity): Long

    @Query("DELETE FROM career_sites WHERE id = :id")
    suspend fun deleteById(id: Long)

    @Query("DELETE FROM career_sites")
    suspend fun deleteAll()

    @Query("UPDATE career_sites SET enabled = :enabled WHERE id = :id")
    suspend fun setEnabled(id: Long, enabled: Boolean)
}

@Dao
interface CoverLetterDao {
    @Query("SELECT * FROM cover_letters ORDER BY createdAtMs DESC")
    fun observeAll(): Flow<List<CoverLetterEntity>>

    @Query("SELECT * FROM cover_letters WHERE id = :id LIMIT 1")
    suspend fun getById(id: Long): CoverLetterEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(entity: CoverLetterEntity): Long

    @Query("DELETE FROM cover_letters WHERE id = :id")
    suspend fun deleteById(id: Long)
}

@Database(
    entities = [JobEntity::class, CareerSiteEntity::class, CoverLetterEntity::class],
    version = 2,
    exportSchema = false
)
abstract class JobApplierDatabase : RoomDatabase() {
    abstract fun jobDao(): JobDao
    abstract fun careerSiteDao(): CareerSiteDao
    abstract fun coverLetterDao(): CoverLetterDao

    companion object {
        val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `cover_letters` (
                        `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        `companyName` TEXT NOT NULL,
                        `position` TEXT NOT NULL,
                        `hiringManager` TEXT NOT NULL,
                        `companyAddress` TEXT NOT NULL,
                        `fileName` TEXT NOT NULL,
                        `displayPath` TEXT NOT NULL,
                        `contentUri` TEXT NOT NULL,
                        `generatedDate` TEXT NOT NULL,
                        `createdAtMs` INTEGER NOT NULL
                    )
                    """.trimIndent()
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_cover_letters_createdAtMs` ON `cover_letters` (`createdAtMs`)")
            }
        }

        fun build(context: Context): JobApplierDatabase =
            Room.databaseBuilder(
                context.applicationContext,
                JobApplierDatabase::class.java,
                "job_applier.db"
            )
                .addMigrations(MIGRATION_1_2)
                .build()
    }
}
