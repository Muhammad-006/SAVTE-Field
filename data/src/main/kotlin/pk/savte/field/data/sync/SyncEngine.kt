package pk.savte.field.data.sync

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.decodeFromString
import pk.savte.field.data.db.OutboxEntity
import pk.savte.field.data.gateway.Change
import pk.savte.field.data.gateway.Gateway
import pk.savte.field.data.gateway.GatewayError
import pk.savte.field.data.gateway.GatewayMessage
import pk.savte.field.data.net.SightingDto
import pk.savte.field.data.net.WireJson
import pk.savte.field.domain.logic.Backoff
import pk.savte.field.domain.model.Connection
import pk.savte.field.domain.repo.Clock

/** Gateway time, learned from its heartbeat. */
class GatewayClock(private val local: () -> Long = System::currentTimeMillis) : Clock {
    @Volatile private var offset = 0L
    override fun now() = local() + offset
    fun learn(serverTime: Long) {
        offset = serverTime - local()
    }
}

/**
 * Keeps the cache and the gateway in step.
 *
 * Reading: hold the stream open and apply each event in order. After a drop, resume from the saved position.
 * Writing: send the outbox oldest first, one at a time. Stop at the first failure so order is kept.
 */
class SyncEngine(
    private val store: SyncStore,
    private val clock: GatewayClock,
    private val backoff: Backoff = Backoff(),
    private val localTime: () -> Long = System::currentTimeMillis,
) {
    private val connectionState = MutableStateFlow<Connection>(Connection.Idle)
    val connection: StateFlow<Connection> = connectionState.asStateFlow()

    private val arrivals = MutableSharedFlow<SightingDto>(extraBufferCapacity = 32, onBufferOverflow = BufferOverflow.DROP_OLDEST)
    /** Sightings that arrived live. A snapshot does not count, so opening the app is quiet. */
    val newSightings: SharedFlow<SightingDto> = arrivals.asSharedFlow()

    private val hurry = Channel<Unit>(Channel.CONFLATED)
    private val sending = Mutex()

    fun retryNow() {
        hurry.trySend(Unit)
    }

    /** Runs until cancelled, or until the session ends. */
    suspend fun run(gateway: Gateway) = coroutineScope {
        val sender = launch { sendWhenPossible(gateway) }
        while (hurry.tryReceive().isSuccess) Unit
        try {
            while (true) {
                connectionState.value = Connection.Connecting
                val problem = listen(gateway)
                if (problem is GatewayError.SignedOut) {
                    connectionState.value = Connection.SignedOut
                    break
                }
                val wait = backoff.next()
                connectionState.value = Connection.Offline(localTime() + wait, problem.message ?: "Connection lost.")
                withTimeoutOrNull(wait) { hurry.receive() }
            }
        } finally {
            sender.cancel()
            if (connectionState.value != Connection.SignedOut) connectionState.value = Connection.Idle
        }
    }

    private suspend fun listen(gateway: Gateway): Throwable = try {
        gateway.connect(store.position()).collect { message ->
            when (message) {
                is GatewayMessage.Snapshot -> {
                    clock.learn(message.data.serverTime)
                    store.replaceAll(message.data)
                }
                is GatewayMessage.Alive -> {
                    clock.learn(message.serverTime)
                    message.source?.let { store.sourceIs(it) }
                    backoff.reset()
                    connectionState.value = Connection.Live
                }
                is GatewayMessage.Changed -> {
                    val isNew = store.apply(message.seq, message.change)
                    val change = message.change
                    if (isNew && change is Change.SightingChanged && (change.sighting.status == "PENDING" || change.sighting.automatic)) arrivals.tryEmit(change.sighting)
                }
            }
        }
        GatewayError.Unreachable("The connection closed.")
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        e
    }

    private suspend fun sendWhenPossible(gateway: Gateway) {
        while (true) {
            connectionState.first { it == Connection.Live }
            val next = store.outbox().first { rows -> rows.any { it.state == "WAITING" } }.first { it.state == "WAITING" }
            val wait = next.notBefore - localTime()
            if (wait > 0) {
                delay(wait)
                continue // It may have been undone while we waited.
            }
            if (!sendNext(gateway)) delay(RETRY_MS)
        }
    }

    /** Sends everything that is due. True when nothing due is left. Used by the background worker. */
    suspend fun flush(gateway: Gateway): Boolean {
        while (true) {
            val next = store.nextWaiting() ?: return true
            if (next.notBefore > localTime()) delay(next.notBefore - localTime())
            if (!sendNext(gateway)) return false
        }
    }

    private suspend fun sendNext(gateway: Gateway): Boolean = sending.withLock {
        val row = store.nextWaiting()?.takeIf { it.notBefore <= localTime() } ?: return true
        try {
            send(gateway, row)
            true
        } catch (e: GatewayError.Conflict) {
            store.conflicted(row, e.message.orEmpty(), e.current)
            true
        } catch (e: GatewayError.Refused) {
            store.refused(row, e.message.orEmpty())
            retryNow()
            true
        } catch (e: GatewayError) {
            store.failedOnce(row, e.message.orEmpty())
            false
        }
    }

    private suspend fun send(gateway: Gateway, row: OutboxEntity) {
        when (row.kind) {
            Kind.DECISION -> store.accepted(row, gateway.decide(WireJson.decodeFromString<QueuedDecision>(row.payload).decision), null)
            Kind.TARGET -> store.accepted(row, null, gateway.saveTarget(row.entityId, WireJson.decodeFromString<QueuedTarget>(row.payload).target))
            Kind.PHOTO -> store.accepted(row, null, gateway.uploadPhoto(row.entityId, WireJson.decodeFromString<QueuedPhoto>(row.payload).path))
            Kind.STATUS -> store.accepted(row, null, gateway.setTargetStatus(row.entityId, WireJson.decodeFromString<QueuedStatus>(row.payload).status))
            else -> throw GatewayError.Refused("This version of the app can't send that change.")
        }
    }

    private companion object {
        const val RETRY_MS = 3_000L
    }
}
