package pk.savte.field.data

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.encodeToString
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import pk.savte.field.data.db.OutboxEntity
import pk.savte.field.data.gateway.Change
import pk.savte.field.data.gateway.Gateway
import pk.savte.field.data.gateway.GatewayError
import pk.savte.field.data.gateway.GatewayMessage
import pk.savte.field.data.gateway.Position
import pk.savte.field.data.net.BoundsDto
import pk.savte.field.data.net.DecisionDto
import pk.savte.field.data.net.MapDto
import pk.savte.field.data.net.SightingDto
import pk.savte.field.data.net.SignalsDto
import pk.savte.field.data.net.SnapshotDto
import pk.savte.field.data.net.TargetDto
import pk.savte.field.data.net.TargetRequest
import pk.savte.field.data.net.WireJson
import pk.savte.field.data.sync.GatewayClock
import pk.savte.field.data.sync.Kind
import pk.savte.field.data.sync.QueuedDecision
import pk.savte.field.data.sync.SyncEngine
import pk.savte.field.data.sync.SyncStore
import pk.savte.field.domain.logic.Backoff
import pk.savte.field.domain.model.Connection
import kotlin.random.Random

@OptIn(ExperimentalCoroutinesApi::class)
class SyncEngineTest {
    private fun sighting(id: String, status: String = "PENDING") =
        SightingDto(id, "t", "C1", 0, "", "SEDAN", "WHITE", 0.0, SignalsDto(0.9, null, 0.9, null), 0.73, 0.9, false, emptyList(), status)

    private val snapshot = SnapshotDto("e1", 10, 0, MapDto(1, "m", BoundsDto(0.0, 0.0, 1.0, 1.0), emptyList(), emptyList()), emptyList(), emptyList(), emptyList(), emptyList())

    private class FakeStore : SyncStore {
        var at: Position? = null
        val seen = mutableSetOf<String>()
        val rows = MutableStateFlow<List<OutboxEntity>>(emptyList())
        fun queue(id: Long, notBefore: Long = 0) {
            val payload = WireJson.encodeToString(QueuedDecision(DecisionDto("d$id", "s$id", "CONFIRMED", decidedAt = 0), "Hamza"))
            rows.value += OutboxEntity(id, Kind.DECISION, "s$id", payload, "row $id", notBefore, 0)
        }

        override suspend fun position() = at
        override suspend fun replaceAll(snapshot: SnapshotDto) {
            at = Position(snapshot.epoch, snapshot.cursor)
        }

        override suspend fun apply(seq: Long, change: Change): Boolean {
            at = at?.copy(cursor = seq)
            return change is Change.SightingChanged && seen.add(change.sighting.id)
        }

        override fun outbox() = rows
        override suspend fun nextWaiting() = rows.value.firstOrNull { it.state == "WAITING" }
        override suspend fun accepted(row: OutboxEntity, sighting: SightingDto?, target: TargetDto?) = discard(row.id)
        override suspend fun conflicted(row: OutboxEntity, message: String, current: SightingDto?) = mark(row, "CONFLICT", message)
        override suspend fun refused(row: OutboxEntity, message: String) = mark(row, "FAILED", message)
        override suspend fun failedOnce(row: OutboxEntity, message: String) = mark(row, "WAITING", message)
        override suspend fun discard(id: Long) {
            rows.value = rows.value.filterNot { it.id == id }
        }

        private fun mark(row: OutboxEntity, state: String, problem: String) {
            rows.value = rows.value.map { if (it.id == row.id) it.copy(state = state, problem = problem, attempts = it.attempts + 1) else it }
        }
    }

    private inner class FakeGateway(val sessions: List<suspend kotlinx.coroutines.flow.FlowCollector<GatewayMessage>.() -> Unit>) : Gateway {
        val connects = mutableListOf<Position?>()
        val sent = mutableListOf<String>()
        var answer: (DecisionDto) -> SightingDto = { sighting(it.sightingId, it.verdict) }
        override fun connect(from: Position?): Flow<GatewayMessage> = flow {
            connects += from
            sessions[minOf(connects.size, sessions.size) - 1](this)
        }

        override suspend fun decide(decision: DecisionDto): SightingDto {
            sent += decision.id
            return answer(decision)
        }

        override suspend fun saveTarget(id: String, target: TargetRequest) = error("not used")
        override suspend fun uploadPhoto(targetId: String, path: String) = error("not used")
        override suspend fun setTargetStatus(targetId: String, status: String) = error("not used")
    }

    private fun TestScope.engine(store: SyncStore): SyncEngine {
        val now = { testScheduler.currentTime }
        return SyncEngine(store, GatewayClock(now), Backoff(1_000, 30_000, Random(1)), now)
    }

    @Test fun `resumes from the saved position after a drop`() = runTest {
        val store = FakeStore()
        val gateway = FakeGateway(
            listOf(
                {
                    emit(GatewayMessage.Snapshot(snapshot))
                    emit(GatewayMessage.Alive(0))
                    emit(GatewayMessage.Changed(11, Change.SightingChanged(sighting("a"))))
                    throw GatewayError.Unreachable("dropped")
                },
                {
                    emit(GatewayMessage.Alive(0))
                    awaitCancellation()
                },
            ),
        )
        val engine = engine(store)
        val job = launch { engine.run(gateway) }
        runCurrent()
        assertTrue(engine.connection.value is Connection.Offline)
        advanceTimeBy(1_100)
        assertEquals(listOf(null, Position("e1", 11)), gateway.connects)
        assertEquals(Connection.Live, engine.connection.value)
        job.cancel()
    }

    @Test fun `announces live sightings once and never those in a snapshot`() = runTest {
        val store = FakeStore()
        val gateway = FakeGateway(
            listOf {
                emit(GatewayMessage.Snapshot(snapshot.copy(sightings = listOf(sighting("old")))))
                emit(GatewayMessage.Changed(11, Change.SightingChanged(sighting("a"))))
                emit(GatewayMessage.Changed(12, Change.SightingChanged(sighting("a", "CONFIRMED"))))
                emit(GatewayMessage.Changed(13, Change.SightingChanged(sighting("b", "REJECTED"))))
                emit(GatewayMessage.Changed(14, Change.SightingChanged(sighting("c", "CONFIRMED").copy(automatic = true))))
                awaitCancellation()
            },
        )
        val engine = engine(store)
        val heard = mutableListOf<String>()
        val listening = launch { engine.newSightings.collect { heard += it.id } }
        runCurrent()
        val job = launch { engine.run(gateway) }
        runCurrent()
        assertEquals(listOf("a", "c"), heard) // An automatic approval is news too.
        job.cancel()
        listening.cancel()
    }

    @Test fun `sends the outbox in order and waits out the undo time`() = runTest {
        val store = FakeStore().apply {
            queue(1, notBefore = 6_000)
            queue(2)
        }
        val gateway = FakeGateway(listOf { emit(GatewayMessage.Alive(0)); awaitCancellation() })
        val job = launch { engine(store).run(gateway) }
        advanceTimeBy(5_900)
        assertTrue(gateway.sent.isEmpty())
        advanceTimeBy(200)
        assertEquals(listOf("d1", "d2"), gateway.sent)
        assertTrue(store.rows.value.isEmpty())
        job.cancel()
    }

    @Test fun `an undone verdict is never sent`() = runTest {
        val store = FakeStore().apply { queue(1, notBefore = 6_000) }
        val gateway = FakeGateway(listOf { emit(GatewayMessage.Alive(0)); awaitCancellation() })
        val job = launch { engine(store).run(gateway) }
        advanceTimeBy(3_000)
        store.discard(1)
        advanceTimeBy(20_000)
        assertTrue(gateway.sent.isEmpty())
        job.cancel()
    }

    @Test fun `a network failure keeps the change and tries again`() = runTest {
        val store = FakeStore().apply { queue(1) }
        val gateway = FakeGateway(listOf { emit(GatewayMessage.Alive(0)); awaitCancellation() })
        var calls = 0
        gateway.answer = { if (++calls < 3) throw GatewayError.Unreachable("no signal") else sighting(it.sightingId, it.verdict) }
        val job = launch { engine(store).run(gateway) }
        advanceTimeBy(10_000)
        assertEquals(listOf("d1", "d1", "d1"), gateway.sent) // Same id each time, so the gateway counts it once.
        assertTrue(store.rows.value.isEmpty())
        job.cancel()
    }

    @Test fun `a conflict is kept for the officer to see and does not block the queue`() = runTest {
        val store = FakeStore().apply {
            queue(1)
            queue(2)
        }
        val gateway = FakeGateway(listOf { emit(GatewayMessage.Alive(0)); awaitCancellation() })
        gateway.answer = { if (it.id == "d1") throw GatewayError.Conflict("Ayesha already marked this confirmed.", null) else sighting(it.sightingId, it.verdict) }
        val job = launch { engine(store).run(gateway) }
        advanceTimeBy(100)
        assertEquals(listOf("CONFLICT"), store.rows.value.map { it.state })
        assertEquals(listOf("d1", "d2"), gateway.sent)
        job.cancel()
    }

    @Test fun `stops when the session ends`() = runTest {
        val gateway = FakeGateway(listOf { throw GatewayError.SignedOut() })
        val engine = engine(FakeStore())
        engine.run(gateway)
        assertEquals(Connection.SignedOut, engine.connection.value)
        assertEquals(1, gateway.connects.size)
    }

    @Test fun `the worker empties the queue without a stream`() = runTest {
        val store = FakeStore().apply {
            queue(1, notBefore = 2_000)
            queue(2)
        }
        val gateway = FakeGateway(emptyList())
        assertTrue(engine(store).flush(gateway))
        assertEquals(listOf("d1", "d2"), gateway.sent)
    }
}
