package pk.savte.field.data.sync

import androidx.room.withTransaction
import kotlinx.coroutines.flow.Flow
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import pk.savte.field.data.db.MirrorEntity
import pk.savte.field.data.db.OutboxEntity
import pk.savte.field.data.db.SavteDatabase
import pk.savte.field.data.db.SightingEntity
import pk.savte.field.data.db.TargetEntity
import pk.savte.field.data.gateway.Change
import pk.savte.field.data.gateway.Position
import pk.savte.field.data.net.SightingDto
import pk.savte.field.data.net.SnapshotDto
import pk.savte.field.data.net.TargetDto
import pk.savte.field.data.net.WireJson
import pk.savte.field.data.toEntity
import pk.savte.field.domain.model.SyncState

/**
 * Merges the gateway's records with changes still waiting on this phone. The rule everywhere:
 * the gateway wins, except for fields a waiting change is about to set.
 */
class RoomSyncStore(private val db: SavteDatabase) : SyncStore {
    override suspend fun position() = db.mirror().get()?.let { Position(it.epoch, it.cursor) }

    override suspend fun sourceIs(source: String) = db.mirror().sourceIs(source)

    override suspend fun replaceAll(snapshot: SnapshotDto) = db.withTransaction {
        db.targets().clear()
        db.sightings().clear()
        db.windows().clear()
        db.audit().clear()
        db.targets().put(snapshot.targets.map { it.toEntity() })
        db.sightings().put(snapshot.sightings.map { it.toEntity() })
        db.windows().put(snapshot.windows.filter { it.state == ARMED }.map { it.toEntity() })
        db.audit().put(snapshot.audit.map { it.toEntity() })
        db.mirror().put(MirrorEntity(epoch = snapshot.epoch, cursor = snapshot.cursor, map = WireJson.encodeToString(snapshot.map), source = snapshot.source))
        db.outbox().waiting().forEach { overlay(it) }
    }

    override suspend fun apply(seq: Long, change: Change): Boolean = db.withTransaction {
        var isNew = false
        when (change) {
            is Change.SightingChanged -> {
                isNew = db.sightings().get(change.sighting.id) == null
                merge(change.sighting)
                if (isNew && seq % 50 == 0L) db.sightings().prune(KEEP)
            }
            is Change.TargetChanged -> merge(change.target)
            is Change.WindowChanged -> {
                if (change.window.state == ARMED) db.windows().put(listOf(change.window.toEntity())) else db.windows().delete(change.window.id)
                db.windows().deleteEnded(change.window.departedAt - WINDOW_GRACE_MS)
            }
            is Change.AuditAdded -> db.audit().put(listOf(change.entry.toEntity()))
            Change.Unknown -> Unit
        }
        db.mirror().advance(seq)
        isNew
    }

    private suspend fun merge(remote: SightingDto) {
        val fresh = remote.toEntity()
        val local = db.sightings().get(remote.id)
        val before = db.outbox().oldestDecision(remote.id)?.let { WireJson.decodeFromString<QueuedDecision>(it.payload).before }
        val waiting = local != null && remote.status == before?.status
        db.sightings().put(
            listOf(if (waiting) fresh.copy(status = local!!.status, decidedBy = local.decidedBy, decidedAt = local.decidedAt, note = local.note, automatic = false, unsynced = true) else fresh),
        )
    }

    private suspend fun merge(remote: TargetDto) {
        val fresh = remote.toEntity()
        val local = db.targets().get(remote.id)
        val waiting = local != null && db.outbox().waitingFor(remote.id) > 0
        db.targets().put(listOf(if (waiting) local!!.copy(lastCameraId = fresh.lastCameraId, lastSeenAt = fresh.lastSeenAt, createdBy = fresh.createdBy, createdAt = fresh.createdAt) else fresh))
    }

    /** Puts a waiting change back on top of freshly fetched records. */
    private suspend fun overlay(row: OutboxEntity) {
        when (row.kind) {
            Kind.DECISION -> {
                val waiting = WireJson.decodeFromString<QueuedDecision>(row.payload)
                db.sightings().get(row.entityId)?.takeIf { it.status == waiting.before.status }?.let { db.sightings().put(listOf(it.withVerdict(waiting))) }
            }
            Kind.TARGET -> db.targets().put(listOf(db.targets().get(row.entityId).withEdit(row, WireJson.decodeFromString(row.payload))))
            Kind.PHOTO -> db.targets().get(row.entityId)?.let { db.targets().put(listOf(it.copy(photo = WireJson.decodeFromString<QueuedPhoto>(row.payload).path, unsynced = true))) }
            Kind.STATUS -> db.targets().get(row.entityId)?.let { db.targets().put(listOf(it.copy(status = WireJson.decodeFromString<QueuedStatus>(row.payload).status, unsynced = true))) }
        }
    }

    /** Queues a change and shows its effect at once, in one transaction. */
    suspend fun enqueue(kind: String, entityId: String, title: String, payload: String, now: Long, delayMs: Long = 0): Long = db.withTransaction {
        val row = OutboxEntity(kind = kind, entityId = entityId, payload = payload, title = title, notBefore = now + delayMs, createdAt = now)
        overlay(row)
        db.outbox().add(row)
    }

    /** Takes back a verdict that has not been sent. */
    suspend fun undo(id: Long, now: Long): Boolean = db.withTransaction {
        val row = db.outbox().get(id) ?: return@withTransaction false
        if (db.outbox().deleteIfUnsent(id, now) == 0) return@withTransaction false
        val was = WireJson.decodeFromString<QueuedDecision>(row.payload).before
        db.sightings().get(row.entityId)?.let {
            db.sightings().put(listOf(it.copy(status = was.status, decidedBy = was.by, decidedAt = was.at, note = was.note, automatic = was.automatic, unsynced = was.unsynced)))
        }
        true
    }

    override fun outbox(): Flow<List<OutboxEntity>> = db.outbox().all()
    override suspend fun nextWaiting() = db.outbox().next()

    override suspend fun accepted(row: OutboxEntity, sighting: SightingDto?, target: TargetDto?) = db.withTransaction {
        db.outbox().delete(row.id)
        sighting?.let { merge(it) }
        target?.let { merge(it) }
        Unit
    }

    override suspend fun conflicted(row: OutboxEntity, message: String, current: SightingDto?) = db.withTransaction {
        db.outbox().mark(row.id, SyncState.CONFLICT.name, message)
        current?.let { merge(it) }
        Unit
    }

    override suspend fun refused(row: OutboxEntity, message: String) = db.withTransaction {
        db.outbox().mark(row.id, SyncState.FAILED.name, message)
        db.mirror().forgetPosition() // This phone shows something the gateway refused; a snapshot puts it right.
    }

    override suspend fun failedOnce(row: OutboxEntity, message: String) = db.outbox().mark(row.id, SyncState.WAITING.name, message)

    override suspend fun discard(id: Long) = db.withTransaction {
        val row = db.outbox().get(id)
        db.outbox().delete(id)
        if (row?.state == SyncState.WAITING.name) db.mirror().forgetPosition()
    }

    suspend fun wipe() = db.withTransaction {
        db.targets().clear()
        db.sightings().clear()
        db.windows().clear()
        db.audit().clear()
        db.outbox().clear()
        db.mirror().clear()
    }

    private fun SightingEntity.withVerdict(q: QueuedDecision) =
        copy(status = q.decision.verdict, decidedBy = q.by, decidedAt = q.decision.decidedAt, note = q.decision.note, automatic = false, unsynced = true)

    private fun TargetEntity?.withEdit(row: OutboxEntity, q: QueuedTarget): TargetEntity {
        val base = this ?: TargetEntity(
            row.entityId, "", "", true, "", "", "UNKNOWN", "UNKNOWN", "", "NORMAL", "ACTIVE", null, null, null, "", row.createdAt, row.createdAt, true,
        )
        val t = q.target
        return base.copy(
            label = t.label, plate = t.plate, plateReliable = t.plateReliable, make = t.make, model = t.model, color = t.color, body = t.body, marks = t.marks,
            priority = t.priority, updatedAt = row.createdAt, unsynced = true,
        )
    }

    private companion object {
        const val ARMED = "ARMED"
        const val KEEP = 500
        const val WINDOW_GRACE_MS = 10 * 60_000L
    }
}
