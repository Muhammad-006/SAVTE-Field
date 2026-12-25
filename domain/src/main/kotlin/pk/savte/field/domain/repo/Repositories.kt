package pk.savte.field.domain.repo

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import pk.savte.field.domain.model.ArrivalWindow
import pk.savte.field.domain.model.AuditEntry
import pk.savte.field.domain.model.Connection
import pk.savte.field.domain.model.DataSource
import pk.savte.field.domain.model.FeedItem
import pk.savte.field.domain.model.GeoPoint
import pk.savte.field.domain.model.MapPack
import pk.savte.field.domain.model.PendingChange
import pk.savte.field.domain.model.Sighting
import pk.savte.field.domain.model.Target
import pk.savte.field.domain.model.TargetStatus
import pk.savte.field.domain.model.User
import pk.savte.field.domain.model.Verdict

/** Shown to the user as is, so every message says what happened and what to do. */
class UserError(message: String) : Exception(message)

data class Session(val user: User, val server: String, val demo: Boolean)

interface SessionRepository {
    /** Null until someone signs in. */
    val session: StateFlow<Session?>
    suspend fun signIn(server: String, username: String, password: String)
    suspend fun startDemo(operator: Boolean)
    suspend fun signOut()
}

interface SightingRepository {
    fun feed(): Flow<List<FeedItem>>
    fun sighting(id: String): Flow<Sighting?>
    fun forTarget(targetId: String): Flow<List<Sighting>>
    fun newArrivals(): Flow<FeedItem>

    /** Stores the verdict at once and queues it. Returns the queue id, which [undo] accepts for a few seconds. */
    suspend fun decide(sightingId: String, verdict: Verdict, note: String, position: GeoPoint?): Long

    /** False when the verdict has already left the phone. */
    suspend fun undo(changeId: Long): Boolean
}

interface TargetRepository {
    fun targets(): Flow<List<Target>>
    fun target(id: String): Flow<Target?>
    suspend fun save(target: Target, newPhotoPath: String?)
    suspend fun setStatus(id: String, status: TargetStatus)
}

interface MapRepository {
    fun map(): Flow<MapPack?>
    fun windows(): Flow<List<ArrivalWindow>>
}

interface AuditRepository {
    fun entries(): Flow<List<AuditEntry>>
}

interface SyncRepository {
    val connection: StateFlow<Connection>
    val source: Flow<DataSource>
    fun pending(): Flow<List<PendingChange>>
    fun retryNow()
    suspend fun discard(changeId: Long)
}

/** Gateway time. Countdowns must not depend on a phone whose clock is wrong. */
interface Clock {
    fun now(): Long
}
