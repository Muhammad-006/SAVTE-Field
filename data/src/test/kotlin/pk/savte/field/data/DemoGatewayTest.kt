package pk.savte.field.data

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.decodeFromString
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import pk.savte.field.data.gateway.Change
import pk.savte.field.data.gateway.DemoGateway
import pk.savte.field.data.gateway.GatewayError
import pk.savte.field.data.gateway.GatewayMessage
import pk.savte.field.data.net.DecisionDto
import pk.savte.field.data.net.MapDto
import pk.savte.field.data.net.SnapshotDto
import pk.savte.field.data.net.WireJson
import pk.savte.field.domain.model.Role
import pk.savte.field.domain.model.User
import java.io.File
import kotlin.random.Random

@OptIn(ExperimentalCoroutinesApi::class)
class DemoGatewayTest {
    private val map = WireJson.decodeFromString<MapDto>(File("src/main/assets/map_pack.json").readText())
    private val officer = User("demo-officer", "officer", "Hamza Khan", Role.OFFICER, "FO-214", "North patrol")

    @Test fun `the shipped map is complete`() {
        val model = map.toModel()
        assertTrue(model.cameras.size >= 4)
        assertTrue(model.cameras.all { model.branches(it.id).size >= 2 })
        assertTrue(model.cameras.all { it.position in model.bounds })
    }

    @Test fun `starts with history, stays live and settles conflicts`() = runTest {
        val gateway = DemoGateway(map, officer, Random(3)) { 1_000_000_000 + testScheduler.currentTime }
        var snapshot: SnapshotDto? = null
        val changes = mutableListOf<GatewayMessage.Changed>()
        val job = launch {
            gateway.connect(null).collect {
                if (it is GatewayMessage.Snapshot) snapshot = it.data
                if (it is GatewayMessage.Changed) changes += it
            }
        }
        advanceTimeBy(120_000)
        val first = snapshot!!
        assertTrue(first.sightings.size > 8)
        assertTrue(first.windows.isNotEmpty())
        assertTrue(changes.count { it.change is Change.SightingChanged } > 2)
        assertEquals("positions have no gaps", changes.map { it.seq }, (first.cursor + 1..first.cursor + changes.size).toList())

        assertEquals("DEMO", first.source)
        val auto = first.sightings.filter { it.automatic }
        assertTrue(auto.isNotEmpty() && auto.all { it.status == "CONFIRMED" && it.signals.plate == 1.0 && it.signals.appearance >= 0.80 })
        val pending = first.sightings.last { it.status == "PENDING" }
        val decided = gateway.decide(DecisionDto("d1", pending.id, "CONFIRMED", "", 1_000_000_000))
        assertEquals("CONFIRMED", decided.status)
        val conflict = assertThrows(GatewayError.Conflict::class.java) {
            kotlinx.coroutines.runBlocking { gateway.decide(DecisionDto("d2", pending.id, "REJECTED", "", 1_000_000_000)) }
        }
        assertEquals("CONFIRMED", conflict.current?.status)
        assertNull(pending.decidedBy)
        job.cancel()
    }
}
