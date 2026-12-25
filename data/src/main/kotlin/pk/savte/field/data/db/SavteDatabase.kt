package pk.savte.field.data.db

import android.content.Context
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Insert
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.room.Transaction
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow

@Dao
interface TargetDao {
    @Query("SELECT * FROM targets ORDER BY CASE status WHEN 'ACTIVE' THEN 0 WHEN 'PAUSED' THEN 1 ELSE 2 END, CASE priority WHEN 'HIGH' THEN 0 WHEN 'NORMAL' THEN 1 ELSE 2 END, createdAt DESC")
    fun all(): Flow<List<TargetEntity>>

    @Query("SELECT * FROM targets WHERE id = :id")
    fun watch(id: String): Flow<TargetEntity?>

    @Query("SELECT * FROM targets WHERE id = :id")
    suspend fun get(id: String): TargetEntity?

    @Upsert
    suspend fun put(rows: List<TargetEntity>)

    @Query("DELETE FROM targets")
    suspend fun clear()
}

@Dao
interface SightingDao {
    @Transaction
    @Query("SELECT * FROM sightings ORDER BY seenAt DESC LIMIT :limit")
    fun feed(limit: Int): Flow<List<FeedRow>>

    @Query("SELECT * FROM sightings WHERE id = :id")
    fun watch(id: String): Flow<SightingEntity?>

    @Query("SELECT * FROM sightings WHERE targetId = :targetId ORDER BY seenAt DESC LIMIT 100")
    fun forTarget(targetId: String): Flow<List<SightingEntity>>

    @Query("SELECT * FROM sightings WHERE id = :id")
    suspend fun get(id: String): SightingEntity?

    @Upsert
    suspend fun put(rows: List<SightingEntity>)

    @Query("DELETE FROM sightings")
    suspend fun clear()

    /** Keeps the cache small. Anything with an unsent verdict stays. */
    @Query("DELETE FROM sightings WHERE unsynced = 0 AND id NOT IN (SELECT id FROM sightings ORDER BY seenAt DESC LIMIT :keep)")
    suspend fun prune(keep: Int)
}

@Dao
interface WindowDao {
    @Query("SELECT * FROM windows ORDER BY endAt")
    fun all(): Flow<List<WindowEntity>>

    @Upsert
    suspend fun put(rows: List<WindowEntity>)

    @Query("DELETE FROM windows WHERE id = :id")
    suspend fun delete(id: String)

    @Query("DELETE FROM windows WHERE sightingId = :sightingId")
    suspend fun deleteForSighting(sightingId: String)

    @Query("DELETE FROM windows WHERE endAt < :before")
    suspend fun deleteEnded(before: Long)

    @Query("DELETE FROM windows")
    suspend fun clear()
}

@Dao
interface AuditDao {
    @Query("SELECT * FROM audit ORDER BY seq DESC LIMIT 300")
    fun recent(): Flow<List<AuditEntity>>

    @Upsert
    suspend fun put(rows: List<AuditEntity>)

    @Query("DELETE FROM audit")
    suspend fun clear()
}

@Dao
interface OutboxDao {
    @Insert
    suspend fun add(row: OutboxEntity): Long

    @Query("SELECT * FROM outbox ORDER BY id")
    fun all(): Flow<List<OutboxEntity>>

    @Query("SELECT * FROM outbox WHERE state = 'WAITING' ORDER BY id")
    suspend fun waiting(): List<OutboxEntity>

    @Query("SELECT * FROM outbox WHERE state = 'WAITING' ORDER BY id LIMIT 1")
    suspend fun next(): OutboxEntity?

    @Query("SELECT * FROM outbox WHERE id = :id")
    suspend fun get(id: Long): OutboxEntity?

    @Query("SELECT COUNT(*) FROM outbox WHERE entityId = :entityId AND state = 'WAITING'")
    suspend fun waitingFor(entityId: String): Int

    /** The oldest one shows what the gateway still has, because later ones were made on top of it. */
    @Query("SELECT * FROM outbox WHERE entityId = :entityId AND kind = 'DECISION' AND state = 'WAITING' ORDER BY id LIMIT 1")
    suspend fun oldestDecision(entityId: String): OutboxEntity?

    @Query("UPDATE outbox SET attempts = attempts + 1, problem = :problem, state = :state WHERE id = :id")
    suspend fun mark(id: Long, state: String, problem: String?)

    /** Only succeeds before the row becomes due, so an undone verdict was never sent. */
    @Query("DELETE FROM outbox WHERE id = :id AND attempts = 0 AND notBefore > :now")
    suspend fun deleteIfUnsent(id: Long, now: Long): Int

    @Query("DELETE FROM outbox WHERE id = :id")
    suspend fun delete(id: Long)

    @Query("DELETE FROM outbox")
    suspend fun clear()
}

@Dao
interface MirrorDao {
    @Query("SELECT map FROM mirror WHERE id = 0")
    fun map(): Flow<String?>

    @Query("SELECT source FROM mirror WHERE id = 0")
    fun source(): Flow<String?>

    @Query("SELECT * FROM mirror WHERE id = 0")
    suspend fun get(): MirrorEntity?

    @Upsert
    suspend fun put(row: MirrorEntity)

    @Query("UPDATE mirror SET `cursor` = :cursor WHERE id = 0")
    suspend fun advance(cursor: Long)

    @Query("UPDATE mirror SET source = :source WHERE id = 0")
    suspend fun sourceIs(source: String)

    /** An unknown epoch makes the next connection fetch a fresh snapshot. */
    @Query("UPDATE mirror SET epoch = '' WHERE id = 0")
    suspend fun forgetPosition()

    @Query("DELETE FROM mirror")
    suspend fun clear()
}

/**
 * Schema changes: raise [version], add a Migration, and commit the exported JSON in data/schemas.
 * There is no destructive fallback, because the outbox can hold verdicts that exist nowhere else.
 */
@Database(
    entities = [TargetEntity::class, SightingEntity::class, WindowEntity::class, AuditEntity::class, OutboxEntity::class, MirrorEntity::class],
    version = 2,
    exportSchema = true,
)
abstract class SavteDatabase : RoomDatabase() {
    abstract fun targets(): TargetDao
    abstract fun sightings(): SightingDao
    abstract fun windows(): WindowDao
    abstract fun audit(): AuditDao
    abstract fun outbox(): OutboxDao
    abstract fun mirror(): MirrorDao

    companion object {
        fun open(context: Context): SavteDatabase =
            Room.databaseBuilder(context.applicationContext, SavteDatabase::class.java, "savte-field.db").addMigrations(ADD_AUTOMATIC_AND_SOURCE).build()

        private val ADD_AUTOMATIC_AND_SOURCE = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE sightings ADD COLUMN automatic INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE mirror ADD COLUMN source TEXT NOT NULL DEFAULT ''")
            }
        }
    }
}
