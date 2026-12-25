package pk.savte.field.data.gateway

import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import pk.savte.field.data.asEnum
import pk.savte.field.data.net.AuditDto
import pk.savte.field.data.net.DecisionDto
import pk.savte.field.data.net.MapDto
import pk.savte.field.data.net.SightingDto
import pk.savte.field.data.net.SnapshotDto
import pk.savte.field.data.net.TargetDto
import pk.savte.field.data.net.TargetRequest
import pk.savte.field.data.toDto
import pk.savte.field.data.toModel
import pk.savte.field.domain.logic.AutoApproval
import pk.savte.field.domain.logic.percent
import pk.savte.field.domain.model.BodyType
import pk.savte.field.domain.model.SightingStatus
import pk.savte.field.domain.model.Target
import pk.savte.field.domain.model.TargetStatus
import pk.savte.field.domain.model.User
import pk.savte.field.domain.model.VehicleColor
import pk.savte.field.domain.simulation.DemoChanges
import pk.savte.field.domain.simulation.DemoWorld
import java.security.MessageDigest
import java.util.UUID
import kotlin.random.Random

/** A complete gateway in memory, so the app can be tried with no server at all. */
class DemoGateway(
    private val map: MapDto,
    private val user: User,
    random: Random = Random.Default,
    private val time: () -> Long = System::currentTimeMillis,
) : Gateway {
    private val world = DemoWorld(map.toModel(), random)
    private val lock = Mutex()
    private val targets = linkedMapOf<String, TargetDto>()
    private val sightings = linkedMapOf<String, SightingDto>()
    private val windows = linkedMapOf<String, pk.savte.field.data.net.WindowDto>()
    private val audit = mutableListOf<AuditDto>()
    private val epoch = UUID.randomUUID().toString()
    private var seq = 0L
    private val changes = MutableSharedFlow<GatewayMessage.Changed>(extraBufferCapacity = 512)

    init {
        val start = time() - WARM_UP_MS
        listOf(
            TargetDto("demo-t-1", "White Corolla, stolen", "LEB-4817", true, "Toyota", "Corolla", "WHITE", "SEDAN", "Dent on the rear left door", "HIGH"),
            TargetDto("demo-t-2", "Black Hilux", "KDA-3309", true, "Toyota", "Hilux", "BLACK", "PICKUP", "Roof bar with two lamps"),
            TargetDto("demo-t-3", "Red Cultus", "RIM-9042", true, "Suzuki", "Cultus", "RED", "HATCHBACK", "Cracked tail lamp"),
        ).forEach {
            targets[it.id] = it.copy(createdBy = "demo", createdAt = start, updatedAt = start)
            log(start, "TARGET_ADDED", "target", it.id, it.label)
        }
        // Drive a few minutes of traffic first, so the feed and the map are not empty.
        for (now in start..time() step STEP_MS) apply(world.step(now, activeTargets()))
    }

    private fun activeTargets(): List<Target> = targets.values.map {
        Target(it.id, it.label, it.plate, it.plateReliable, color = it.color.asEnum(VehicleColor.UNKNOWN), body = it.body.asEnum(BodyType.UNKNOWN), status = it.status.asEnum(TargetStatus.ACTIVE))
    }

    private fun apply(step: DemoChanges) {
        step.sightings.forEach { s ->
            if (s.automatic) logAs(AutoApproval.SIGNED_BY, "OPERATOR", s.seenAt, "SIGHTING_AUTO", "sighting", s.id, "${targets[s.targetId]?.label} at ${cameraName(s.cameraId)}. Appearance ${percent(s.signals.appearance)}, exact plate")
            put(s.toDto())
            if (s.automatic) refreshLastSeen(s.targetId)
        }
        step.windows.map { it.toDto() }.forEach {
            if (it.state == "ARMED") windows[it.id] = it else windows.remove(it.id)
            emit(Change.WindowChanged(it))
        }
    }

    private fun put(s: SightingDto) = s.also {
        sightings[it.id] = it
        emit(Change.SightingChanged(it))
    }

    private fun put(t: TargetDto) = t.also {
        targets[it.id] = it
        emit(Change.TargetChanged(it))
    }

    private fun emit(change: Change) {
        changes.tryEmit(GatewayMessage.Changed(++seq, change))
    }

    private fun cameraName(id: String) = map.cameras.first { it.id == id }.name

    private fun refreshLastSeen(targetId: String) {
        val last = sightings.values.filter { it.targetId == targetId && it.status == "CONFIRMED" }.maxByOrNull { it.seenAt }
        targets[targetId]?.let { put(it.copy(lastCameraId = last?.cameraId, lastSeenAt = last?.seenAt)) }
    }

    private fun log(at: Long, action: String, entity: String, id: String, detail: String) = logAs(user.displayName, user.role.name, at, action, entity, id, detail)

    private fun logAs(actor: String, role: String, at: Long, action: String, entity: String, id: String, detail: String) {
        val previous = audit.lastOrNull()?.hash ?: ""
        val hash = MessageDigest.getInstance("SHA-256").digest("$previous|$at|$action|$id|$detail".toByteArray()).joinToString("") { "%02x".format(it) }
        val entry = AuditDto(audit.size + 1L, at, actor, role, action, entity, id, detail, hash)
        audit += entry
        emit(Change.AuditAdded(entry))
    }

    override fun connect(from: Position?): Flow<GatewayMessage> = channelFlow {
        lock.withLock {
            // Subscribed before the snapshot is taken, under the lock, so nothing falls in between.
            launch(start = kotlinx.coroutines.CoroutineStart.UNDISPATCHED) { changes.collect { send(it) } }
            send(GatewayMessage.Snapshot(SnapshotDto(epoch, seq, time(), map, targets.values.toList(), sightings.values.toList(), windows.values.toList(), audit.toList(), "DEMO")))
        }
        send(GatewayMessage.Alive(time()))
        while (true) {
            delay(STEP_MS)
            lock.withLock { apply(world.step(time(), activeTargets())) }
        }
    }

    override suspend fun decide(decision: DecisionDto): SightingDto = lock.withLock {
        val s = sightings[decision.sightingId] ?: throw GatewayError.Refused("That sighting no longer exists.")
        val settled = s.status == SightingStatus.CONFIRMED.name || s.status == SightingStatus.REJECTED.name
        val questioned = s.automatic && decision.verdict == "FLAGGED"
        if (settled && !user.isOperator && !questioned) throw GatewayError.Conflict("${s.decidedBy} already marked this ${s.status.lowercase()}.", s)
        val target = targets[s.targetId]
        log(time(), "SIGHTING_${decision.verdict}", "sighting", s.id, "${target?.label} at ${cameraName(s.cameraId)}" + if (decision.note.isBlank()) "" else ". ${decision.note}")
        val decided = put(s.copy(status = decision.verdict, decidedBy = user.displayName, decidedAt = decision.decidedAt, note = decision.note, automatic = false))
        if (decision.verdict == "REJECTED") apply(DemoChanges(windows = world.rejected(s.id, time())))
        refreshLastSeen(s.targetId)
        decided
    }

    override suspend fun saveTarget(id: String, target: TargetRequest): TargetDto = lock.withLock {
        val old = targets[id]
        val now = time()
        log(now, if (old == null) "TARGET_ADDED" else "TARGET_EDITED", "target", id, target.label)
        put(
            (old ?: TargetDto(id, target.label, createdBy = user.id, createdAt = now)).copy(
                label = target.label, plate = target.plate, plateReliable = target.plateReliable, make = target.make, model = target.model,
                color = target.color, body = target.body, marks = target.marks, priority = target.priority, updatedAt = now,
            ),
        )
    }

    override suspend fun uploadPhoto(targetId: String, path: String): TargetDto = lock.withLock {
        val t = targets[targetId] ?: throw GatewayError.Refused("That target no longer exists.")
        log(time(), "PHOTO_ADDED", "target", targetId, t.label)
        put(t.copy(photoUrl = path, updatedAt = time()))
    }

    override suspend fun setTargetStatus(targetId: String, status: String): TargetDto = lock.withLock {
        val t = targets[targetId] ?: throw GatewayError.Refused("That target no longer exists.")
        if (!user.isOperator) throw GatewayError.Refused("Only an operator can pause or close a target.")
        log(time(), "TARGET_$status", "target", targetId, t.label)
        if (status != "ACTIVE") apply(DemoChanges(windows = world.stopped(targetId, time())))
        put(t.copy(status = status, updatedAt = time()))
    }

    private companion object {
        const val STEP_MS = 500L
        const val WARM_UP_MS = 6 * 60_000L
    }
}
