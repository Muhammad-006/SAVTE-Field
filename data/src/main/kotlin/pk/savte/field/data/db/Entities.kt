package pk.savte.field.data.db

import androidx.room.ColumnInfo
import androidx.room.Embedded
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey
import androidx.room.Relation

/** The gateway's records, mirrored so the app works without a signal. Enums are stored by name. */
@Entity(tableName = "targets", indices = [Index("status")])
data class TargetEntity(
    @PrimaryKey val id: String,
    val label: String,
    val plate: String,
    val plateReliable: Boolean,
    val make: String,
    val model: String,
    val color: String,
    val body: String,
    val marks: String,
    val priority: String,
    val status: String,
    val photo: String?,
    val lastCameraId: String?,
    val lastSeenAt: Long?,
    val createdBy: String,
    val createdAt: Long,
    val updatedAt: Long,
    val unsynced: Boolean,
)

@Entity(tableName = "sightings", indices = [Index("seenAt"), Index("targetId", "seenAt"), Index("status")])
data class SightingEntity(
    @PrimaryKey val id: String,
    val targetId: String,
    val cameraId: String,
    val seenAt: Long,
    val plateGuess: String,
    val body: String,
    val color: String,
    val headingDeg: Double,
    @ColumnInfo(name = "sAppearance") val appearance: Double,
    @ColumnInfo(name = "sPlate") val plate: Double?,
    @ColumnInfo(name = "sType") val type: Double,
    @ColumnInfo(name = "sTiming") val timing: Double?,
    val threshold: Double,
    val confidence: Double,
    val withinWindow: Boolean,
    /** JSON list; always read and written whole. */
    val evidence: String,
    val status: String,
    val decidedBy: String?,
    val decidedAt: Long?,
    val note: String,
    val unsynced: Boolean,
    @ColumnInfo(defaultValue = "0") val automatic: Boolean = false,
)

@Entity(tableName = "windows", indices = [Index("targetId"), Index("endAt")])
data class WindowEntity(
    @PrimaryKey val id: String,
    val targetId: String,
    val sightingId: String,
    val roadId: String,
    val fromCameraId: String,
    val toCameraId: String,
    val departedAt: Long,
    val startAt: Long,
    val endAt: Long,
    val probability: Double,
)

@Entity(tableName = "audit")
data class AuditEntity(
    @PrimaryKey val seq: Long,
    val at: Long,
    val actor: String,
    val role: String,
    val action: String,
    val entity: String,
    val entityId: String,
    val detail: String,
    val hash: String,
)

/** Changes made on this phone, sent in order. A row leaves only when the gateway accepts it. */
@Entity(tableName = "outbox", indices = [Index("state", "id"), Index("entityId")])
data class OutboxEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val kind: String,
    val entityId: String,
    val payload: String,
    val title: String,
    /** Not sent before this time, which is what makes Undo possible. */
    val notBefore: Long,
    val createdAt: Long,
    val attempts: Int = 0,
    val state: String = "WAITING",
    val problem: String? = null,
)

/** One row: which database the cache mirrors, how far it has read, and the map. */
@Entity(tableName = "mirror")
data class MirrorEntity(@PrimaryKey val id: Int = 0, val epoch: String, val cursor: Long, val map: String, @ColumnInfo(defaultValue = "") val source: String = "")

data class FeedRow(
    @Embedded val sighting: SightingEntity,
    @Relation(parentColumn = "targetId", entityColumn = "id") val target: TargetEntity?,
)
