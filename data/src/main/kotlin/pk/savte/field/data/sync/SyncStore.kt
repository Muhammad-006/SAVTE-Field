package pk.savte.field.data.sync

import kotlinx.coroutines.flow.Flow
import kotlinx.serialization.Serializable
import pk.savte.field.data.db.OutboxEntity
import pk.savte.field.data.gateway.Change
import pk.savte.field.data.gateway.Position
import pk.savte.field.data.net.DecisionDto
import pk.savte.field.data.net.SightingDto
import pk.savte.field.data.net.SnapshotDto
import pk.savte.field.data.net.TargetDto
import pk.savte.field.data.net.TargetRequest

/** Kinds of queued change, and what each one stores. */
object Kind {
    const val DECISION = "DECISION"
    const val TARGET = "TARGET"
    const val PHOTO = "PHOTO"
    const val STATUS = "STATUS"
}

/** [before] is what the officer saw. It is put back by Undo, and tells whether someone else decided meanwhile. */
@Serializable data class QueuedDecision(val decision: DecisionDto, val by: String, val before: Standing = Standing())

@Serializable
data class Standing(val status: String = "PENDING", val by: String? = null, val at: Long? = null, val note: String = "", val automatic: Boolean = false, val unsynced: Boolean = false)
@Serializable data class QueuedTarget(val target: TargetRequest)
@Serializable data class QueuedPhoto(val path: String)
@Serializable data class QueuedStatus(val status: String)

/** The storage the sync engine needs. Each call is one transaction. */
interface SyncStore {
    suspend fun position(): Position?
    /** What the gateway says its sightings are made of. */
    suspend fun sourceIs(source: String) = Unit
    suspend fun replaceAll(snapshot: SnapshotDto)

    /** Applies the change and advances the position together, so a crash can neither lose nor repeat it. Returns true for a sighting not seen before. */
    suspend fun apply(seq: Long, change: Change): Boolean

    fun outbox(): Flow<List<OutboxEntity>>
    suspend fun nextWaiting(): OutboxEntity?
    suspend fun accepted(row: OutboxEntity, sighting: SightingDto?, target: TargetDto?)
    suspend fun conflicted(row: OutboxEntity, message: String, current: SightingDto?)
    suspend fun refused(row: OutboxEntity, message: String)
    suspend fun failedOnce(row: OutboxEntity, message: String)
    suspend fun discard(id: Long)
}
