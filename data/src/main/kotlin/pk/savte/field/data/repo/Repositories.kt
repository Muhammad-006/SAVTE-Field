package pk.savte.field.data.repo

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapNotNull
import kotlinx.coroutines.flow.shareIn
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import pk.savte.field.data.db.SavteDatabase
import pk.savte.field.data.gateway.DemoGateway
import pk.savte.field.data.gateway.Gateway
import pk.savte.field.data.net.DecisionDto
import pk.savte.field.data.net.MapDto
import pk.savte.field.data.net.RemoteGateway
import pk.savte.field.data.net.UserDto
import pk.savte.field.data.net.WireJson
import pk.savte.field.data.net.toUrl
import pk.savte.field.data.session.SessionManager
import pk.savte.field.data.session.StoredSession
import pk.savte.field.data.sync.Kind
import pk.savte.field.data.sync.QueuedDecision
import pk.savte.field.data.sync.Standing
import pk.savte.field.data.db.SightingEntity
import pk.savte.field.data.asEnum
import pk.savte.field.domain.model.DataSource
import pk.savte.field.data.sync.QueuedPhoto
import pk.savte.field.data.sync.QueuedStatus
import pk.savte.field.data.sync.QueuedTarget
import pk.savte.field.data.sync.RoomSyncStore
import pk.savte.field.data.sync.SyncEngine
import pk.savte.field.data.toEntity
import pk.savte.field.data.toModel
import pk.savte.field.data.toRequest
import pk.savte.field.domain.model.FeedItem
import pk.savte.field.domain.model.GeoPoint
import pk.savte.field.domain.model.MapPack
import pk.savte.field.domain.model.PendingChange
import pk.savte.field.domain.model.Target
import pk.savte.field.domain.model.TargetStatus
import pk.savte.field.domain.model.Verdict
import pk.savte.field.domain.repo.AuditRepository
import pk.savte.field.domain.repo.MapRepository
import pk.savte.field.domain.repo.Session
import pk.savte.field.domain.repo.SessionRepository
import pk.savte.field.domain.repo.SightingRepository
import pk.savte.field.domain.repo.SyncRepository
import pk.savte.field.domain.repo.TargetRepository
import pk.savte.field.domain.repo.UserError
import java.util.UUID

/** Ties a signed-in session to a running sync engine, and implements the domain's repositories over Room. */
class FieldRepository(
    private val db: SavteDatabase,
    private val store: RoomSyncStore,
    private val engine: SyncEngine,
    private val sessions: SessionManager,
    private val scope: CoroutineScope,
    private val demoMap: () -> MapDto,
    private val onQueued: () -> Unit,
) : SessionRepository, SightingRepository, TargetRepository, MapRepository, AuditRepository, SyncRepository {

    override val session: StateFlow<Session?> = sessions.session.map { it?.toSession() }
        .stateIn(scope, SharingStarted.Eagerly, sessions.session.value?.toSession())

    private fun StoredSession.toSession() = Session(user.toModel(), server.removePrefix("http://").trimEnd('/'), demo)

    /** Rebuilt only when who or where changes; a renewed token must not restart the stream. */
    private val gateway: StateFlow<Gateway?> = sessions.session
        .map { s -> s?.let { Triple(it.server, it.user.id, it.expired) to it } }
        .distinctUntilChanged { a, b -> a?.first == b?.first }
        .map { it?.second?.let(::gatewayFor) }
        .flowOn(Dispatchers.Default)
        .stateIn(scope, SharingStarted.Eagerly, null)

    init {
        scope.launch {
            gateway.collectLatest {
                if (it is DemoGateway) store.wipe() // The demo lives in memory, so a cache from an earlier run would not match it.
                if (it != null) engine.run(it)
            }
        }
    }

    private fun gatewayFor(s: StoredSession): Gateway? =
        if (s.demo) DemoGateway(demoMap(), s.user.toModel()) else s.server.toUrl()?.let { RemoteGateway(it, sessions.client, sessions::renewCurrent) }

    // ---- session
    override suspend fun signIn(server: String, username: String, password: String) {
        val before = sessions.session.value
        sessions.signIn(server, username, password) { next ->
            // The same person returning to the same gateway keeps the cache and any verdicts still waiting.
            if (before == null || before.server != next.server || before.user.id != next.user.id) store.wipe()
        }
    }

    override suspend fun startDemo(operator: Boolean) {
        sessions.startDemo(
            if (operator) UserDto("demo-operator", "operator", "Sana Malik", "OPERATOR", "OP-07", "Command room")
            else UserDto("demo-officer", "officer", "Hamza Khan", "OFFICER", "FO-214", "North patrol"),
        )
    }

    override suspend fun signOut() {
        sessions.signOut()
        store.wipe()
    }

    private fun user() = sessions.session.value?.user ?: throw UserError("Sign in first.")

    // ---- sightings
    private val mapPack: Flow<MapPack?> = db.mirror().map().distinctUntilChanged()
        .map { json -> json?.let { WireJson.decodeFromString<MapDto>(it).toModel() } }
        .flowOn(Dispatchers.Default)
        .shareIn(scope, SharingStarted.WhileSubscribed(5_000), 1)

    override fun feed(): Flow<List<FeedItem>> = combine(db.sightings().feed(FEED_LIMIT), mapPack) { rows, map ->
        rows.map { FeedItem(it.sighting.toModel(), it.target?.toModel(), map?.cameraName(it.sighting.cameraId) ?: it.sighting.cameraId) }
    }.flowOn(Dispatchers.Default)

    override fun sighting(id: String) = db.sightings().watch(id).map { it?.toModel() }.distinctUntilChanged()
    override fun forTarget(targetId: String) = db.sightings().forTarget(targetId).map { rows -> rows.map { it.toModel() } }

    override fun newArrivals(): Flow<FeedItem> = engine.newSightings.mapNotNull { s ->
        val target = db.targets().get(s.targetId)?.toModel()
        FeedItem(s.toEntity().toModel(), target, mapPack.filterNotNull().first().cameraName(s.cameraId))
    }

    override suspend fun decide(sightingId: String, verdict: Verdict, note: String, position: GeoPoint?): Long {
        val sighting = db.sightings().get(sightingId) ?: throw UserError("That sighting is no longer on this phone.")
        val target = db.targets().get(sighting.targetId)
        val now = System.currentTimeMillis()
        val decision = DecisionDto(UUID.randomUUID().toString(), sightingId, verdict.name, note.trim(), now, position?.lat, position?.lon)
        val id = store.enqueue(
            Kind.DECISION, sightingId, "${verdict.status.label} ${target?.label ?: "a sighting"}",
            WireJson.encodeToString(QueuedDecision(decision, user().displayName, sighting.standing())), now, UNDO_MS,
        )
        onQueued()
        return id
    }

    private fun SightingEntity.standing() = Standing(status, decidedBy, decidedAt, note, automatic, unsynced)

    override suspend fun undo(changeId: Long) = store.undo(changeId, System.currentTimeMillis())

    // ---- targets
    override fun targets() = db.targets().all().map { rows -> rows.map { it.toModel() } }
    override fun target(id: String) = db.targets().watch(id).map { it?.toModel() }.distinctUntilChanged()

    override suspend fun save(target: Target, newPhotoPath: String?) {
        val now = System.currentTimeMillis()
        store.enqueue(Kind.TARGET, target.id, "Target ${target.label.trim()}", WireJson.encodeToString(QueuedTarget(target.toRequest())), now)
        if (newPhotoPath != null) store.enqueue(Kind.PHOTO, target.id, "Photo of ${target.label.trim()}", WireJson.encodeToString(QueuedPhoto(newPhotoPath)), now)
        onQueued()
    }

    override suspend fun setStatus(id: String, status: TargetStatus) {
        val label = db.targets().get(id)?.label ?: return
        store.enqueue(Kind.STATUS, id, "$label: ${status.label.lowercase()}", WireJson.encodeToString(QueuedStatus(status.name)), System.currentTimeMillis())
        onQueued()
    }

    // ---- map, audit, sync
    override fun map(): Flow<MapPack?> = mapPack
    override fun windows() = db.windows().all().map { rows -> rows.map { it.toModel() } }
    override fun entries() = db.audit().recent().map { rows -> rows.map { it.toModel() } }
    override val connection get() = engine.connection
    override val source: Flow<DataSource> = db.mirror().source().distinctUntilChanged().map { it.asEnum(DataSource.UNKNOWN) }
    override fun pending(): Flow<List<PendingChange>> = db.outbox().all().map { rows -> rows.map { it.toModel() } }
    override fun retryNow() = engine.retryNow()

    override suspend fun discard(changeId: Long) {
        store.discard(changeId)
        engine.retryNow()
    }

    /** For the background worker. True when there is nothing left to send, or no one is signed in. */
    suspend fun flush(): Boolean {
        val s = sessions.session.value ?: return true
        if (s.expired) return true
        return engine.flush(gateway.filterNotNull().first())
    }

    companion object {
        const val UNDO_MS = 6_000L
        private const val FEED_LIMIT = 300
    }
}
