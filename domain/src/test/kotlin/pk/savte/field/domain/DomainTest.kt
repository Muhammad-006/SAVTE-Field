package pk.savte.field.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import pk.savte.field.domain.logic.AutoApproval
import pk.savte.field.domain.logic.Backoff
import pk.savte.field.domain.logic.Confidence
import pk.savte.field.domain.logic.MapMarkers
import pk.savte.field.domain.logic.Permissions
import pk.savte.field.domain.logic.PinHasher
import pk.savte.field.domain.logic.PinLockout
import pk.savte.field.domain.logic.Plates
import pk.savte.field.domain.logic.Polyline
import pk.savte.field.domain.logic.TargetValidator
import pk.savte.field.domain.logic.WindowCalculator
import pk.savte.field.domain.logic.WindowPhase
import pk.savte.field.domain.logic.at
import pk.savte.field.domain.logic.countdown
import pk.savte.field.domain.model.ArrivalWindow
import pk.savte.field.domain.model.BodyType
import pk.savte.field.domain.model.Bounds
import pk.savte.field.domain.model.Camera
import pk.savte.field.domain.model.GeoPoint
import pk.savte.field.domain.model.MapPack
import pk.savte.field.domain.model.Road
import pk.savte.field.domain.model.Role
import pk.savte.field.domain.model.Sighting
import pk.savte.field.domain.model.SightingStatus
import pk.savte.field.domain.model.Signals
import pk.savte.field.domain.model.Target
import pk.savte.field.domain.model.TargetStatus
import pk.savte.field.domain.model.User
import pk.savte.field.domain.model.VehicleColor
import pk.savte.field.domain.model.WindowState
import pk.savte.field.domain.simulation.DemoWorld
import kotlin.random.Random

class DomainTest {
    private val officer = User("u1", "officer", "Hamza Khan", Role.OFFICER, "FO-1", "North")
    private val operator = officer.copy(id = "u2", role = Role.OPERATOR)

    private fun window(start: Long = 18_000, end: Long = 39_000) = ArrivalWindow("w", "t", "s", "r", "A", "B", 0, start, end, 0.5)

    @Test fun `window for 400 m at 54 kmh matches the SAVTE report`() {
        val t = WindowCalculator.travel(400.0, 54.0)
        assertEquals(18.3, t.earliestS, 0.05)
        assertEquals(38.6, t.latestS, 0.05)
    }

    @Test fun `window without a speed uses the road range`() {
        val t = WindowCalculator.travel(400.0)
        assertEquals(16.2, t.earliestS, 0.05)
        assertEquals(51.0, t.latestS, 0.05)
    }

    @Test fun `a very short road never opens before one second`() = assertEquals(1.0, WindowCalculator.travel(20.0, 60.0).earliestS, 0.0)

    @Test fun `window moves through its phases`() {
        val w = window()
        assertEquals(WindowPhase.APPROACHING, w.at(10_000).phase)
        assertEquals(8_000, w.at(10_000).remainingMs)
        assertEquals(WindowPhase.OPEN, w.at(20_000).phase)
        assertEquals(19_000, w.at(20_000).remainingMs)
        assertEquals(WindowPhase.CLOSED, w.at(39_001).phase)
    }

    @Test fun `the possible stretch of road starts at the camera and ends at the next`() {
        val w = window()
        assertEquals(0f, w.at(0).roadTo)
        val middle = w.at(15_000)
        assertTrue(middle.roadFrom < middle.roadTo)
        assertEquals(1f, w.at(w.startAt + 3_000).roadTo)
        assertEquals(1f, w.at(w.endAt).roadFrom)
    }

    @Test fun `countdown rounds up`() {
        assertEquals("0:01", countdown(1))
        assertEquals("0:00", countdown(0))
        assertEquals("1:05", countdown(65_000))
    }

    @Test fun `a missing plate does not lower the confidence but a wrong one does`() {
        assertEquals(0.9, Confidence.fuse(Signals(0.9, null, 0.9, null)), 1e-9)
        assertTrue(Confidence.fuse(Signals(0.9, 0.0, 0.9, null)) < 0.65)
    }

    @Test fun `plate similarity ignores case and dashes`() {
        assertEquals(1.0, Plates.similarity("LEB-4817", "leb 4817"), 0.0)
        assertEquals(0.0, Plates.similarity("", "LEB-4817"), 0.0)
        assertEquals(6.0 / 7, Plates.similarity("LEB-4817", "LEB-4B17"), 1e-9)
        assertEquals(setOf(5), Plates.mismatches("LEB-4B17", "LEB-4817"))
    }

    @Test fun `officers cannot reopen a settled sighting but operators can`() {
        val s = sighting(SightingStatus.CONFIRMED)
        assertFalse(Permissions.canDecide(officer, s))
        assertTrue(Permissions.canDecide(operator, s))
        assertTrue(Permissions.canDecide(officer, s.copy(status = SightingStatus.FLAGGED)))
    }

    @Test fun `a target needs a name and something to search for`() {
        val empty = TargetValidator.check(Target("t", ""), hasPhoto = false)
        assertNotNull(empty.label)
        assertNotNull(empty.identity)
        assertTrue(TargetValidator.check(Target("t", "Van"), hasPhoto = true).none)
        assertNotNull(TargetValidator.check(Target("t", "Van", plate = "!!"), hasPhoto = true).plate)
        assertTrue(TargetValidator.check(Target("t", "Van", plate = "leb-4817"), hasPhoto = false).none)
    }

    @Test fun `pin hash is salted and checks out`() {
        val hash = PinHasher.hash("2580")
        assertTrue(PinHasher.matches("2580", hash))
        assertFalse(PinHasher.matches("2581", hash))
        assertFalse(hash == PinHasher.hash("2580"))
        assertFalse(PinHasher.matches("2580", "garbage"))
    }

    @Test fun `pin lockout grows and is capped`() {
        assertEquals(0, PinLockout.waitMs(4))
        assertEquals(30_000, PinLockout.waitMs(5))
        assertEquals(60_000, PinLockout.waitMs(6))
        assertEquals(900_000, PinLockout.waitMs(500))
        assertTrue(PinLockout.isWeak("1111") && PinLockout.isWeak("1234") && !PinLockout.isWeak("2580"))
    }

    @Test fun `backoff grows, stays capped and resets`() {
        val b = Backoff(1_000, 30_000, Random(1))
        val waits = List(12) { b.next() }
        assertTrue(waits.first() in 500..1_000)
        assertTrue(waits.all { it <= 30_000 } && waits.last() >= 15_000)
        b.reset()
        assertTrue(b.next() <= 1_000)
    }

    @Test fun `polyline cuts by distance`() {
        val line = Polyline(floatArrayOf(0f, 10f, 10f), floatArrayOf(0f, 0f, 10f))
        assertEquals(20f, line.length)
        assertEquals(10f to 5f, line.point(0.75f))
        assertEquals(listOf(5f to 0f, 10f to 0f, 10f to 5f), line.slice(0.25f, 0.75f))
    }

    @Test fun `an hour of demo traffic keeps its promises`() {
        val p = GeoPoint(0.0, 0.0)
        val map = MapPack(
            1, "Test", Bounds(0.0, 0.0, 1.0, 1.0), listOf("A", "B", "C", "D").map { Camera(it, it, p) },
            listOf("A" to "B", "B" to "C", "C" to "D", "D" to "A", "A" to "C").mapIndexed { i, (a, b) -> Road("R$i", a, b, 500.0 + 40 * i, 60.0, listOf(p, p)) },
            emptyList(), emptyList(), emptyList(), emptyList(),
        )
        val target = Target("t1", "Car", plate = "LEB-4817", color = VehicleColor.WHITE, body = BodyType.SEDAN)
        val world = DemoWorld(map, Random(7))
        val open = mutableMapOf<String, ArrivalWindow>()
        val seen = mutableListOf<Sighting>()
        for (now in 0L..3_600_000L step 500) {
            val step = world.step(now, listOf(target))
            step.windows.forEach { if (it.state == WindowState.ARMED) open[it.id] = it else assertNotNull(open.remove(it.id)) }
            seen += step.sightings
            assertTrue("windows of one sighting only", open.values.map { it.sightingId }.toSet().size <= 1)
        }
        assertTrue(seen.size > 40)
        assertTrue(seen.all { it.signals.appearance >= it.threshold })
        assertTrue("most arrivals fall inside their window", seen.drop(1).count { it.withinWindow } > seen.size * 0.75)
        assertTrue("some are look-alikes", seen.any { (it.signals.plate ?: 1.0) < 0.6 })
        world.rejected(seen.last().id, 3_600_000).forEach { open.remove(it.id) }
        assertTrue(open.isEmpty())
        assertTrue(world.step(3_700_000, listOf(target.copy(status = TargetStatus.PAUSED))).isEmpty)
        assertNull(open["none"])
    }

    @Test fun `only an exact plate with high appearance approves itself`() {
        fun signals(appearance: Double, plate: Double?) = Signals(appearance, plate, 0.9, null)
        assertTrue(AutoApproval.applies(signals(0.80, 1.0), plateReliable = true))
        assertFalse(AutoApproval.applies(signals(0.79, 1.0), plateReliable = true))
        assertFalse(AutoApproval.applies(signals(0.95, 0.86), plateReliable = true))
        assertFalse(AutoApproval.applies(signals(0.95, null), plateReliable = true))
        assertFalse(AutoApproval.applies(signals(0.95, 1.0), plateReliable = false))
    }

    @Test fun `every target gets its own marker before anyone confirms`() {
        val targets = listOf("a", "b", "c").map { Target(it, it) }
        fun seen(target: String, camera: String, at: Long, status: SightingStatus) = sighting(status).copy(id = "$target$at", targetId = target, cameraId = camera, seenAt = at)
        val markers = MapMarkers.of(
            targets,
            listOf(
                seen("a", "C1", 1, SightingStatus.PENDING), seen("a", "C2", 2, SightingStatus.PENDING),
                seen("b", "C3", 1, SightingStatus.CONFIRMED), seen("b", "C4", 2, SightingStatus.REJECTED),
            ),
        )
        assertEquals(listOf("C2" to false, "C3" to true), markers.map { it.cameraId to it.confirmed })
    }

    @Test fun `a confirmed place newer than the list still counts`() {
        val markers = MapMarkers.of(listOf(Target("a", "a", lastCameraId = "C9", lastSeenAt = 50)), emptyList())
        assertEquals(listOf("C9"), markers.map { it.cameraId })
    }

    private fun sighting(status: SightingStatus) = Sighting(
        "s", "t", "A", 0, "", BodyType.SEDAN, VehicleColor.WHITE, 0.0, Signals(0.9, null, 0.9, null), 0.73, 0.9, false, emptyList(), status,
    )
}
