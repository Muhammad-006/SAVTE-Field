package pk.savte.field.data

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.encodeToString
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import pk.savte.field.data.db.SavteDatabase
import pk.savte.field.data.gateway.Change
import pk.savte.field.data.net.BoundsDto
import pk.savte.field.data.net.DecisionDto
import pk.savte.field.data.net.MapDto
import pk.savte.field.data.net.SightingDto
import pk.savte.field.data.net.SignalsDto
import pk.savte.field.data.net.SnapshotDto
import pk.savte.field.data.net.WireJson
import pk.savte.field.data.sync.Kind
import pk.savte.field.data.sync.QueuedDecision
import pk.savte.field.data.sync.RoomSyncStore
import pk.savte.field.data.sync.Standing

/** Runs on a device or emulator, because Room needs Android's SQLite. */
@RunWith(AndroidJUnit4::class)
class RoomSyncStoreTest {
    private val db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(), SavteDatabase::class.java).build()
    private val store = RoomSyncStore(db)
    private val sighting = SightingDto("s1", "t1", "C1", 5, "", "SEDAN", "WHITE", 0.0, SignalsDto(0.9, null, 0.9, null), 0.73, 0.9, false, emptyList(), "PENDING")
    private val snapshot = SnapshotDto("e1", 10, 0, MapDto(1, "m", BoundsDto(0.0, 0.0, 1.0, 1.0), emptyList(), emptyList()), emptyList(), listOf(sighting), emptyList(), emptyList())

    @After fun close() = db.close()

    private suspend fun confirm(now: Long = 1_000, delay: Long = 6_000) = store.enqueue(
        Kind.DECISION, "s1", "Confirmed", WireJson.encodeToString(QueuedDecision(DecisionDto("d1", "s1", "CONFIRMED", decidedAt = now), "Hamza")), now, delay,
    )

    private suspend fun row() = db.sightings().watch("s1").first()!!

    @Test fun waitingVerdictSurvivesUpdatesAndSnapshots() = runBlocking {
        store.replaceAll(snapshot)
        confirm()
        assertEquals("CONFIRMED", row().status)
        assertFalse(store.apply(11, Change.SightingChanged(sighting)))
        assertEquals("CONFIRMED", row().status)
        store.replaceAll(snapshot)
        assertEquals("CONFIRMED", row().status)
        assertTrue(row().unsynced)
    }

    @Test fun someoneElsesVerdictWins() = runBlocking {
        store.replaceAll(snapshot)
        confirm()
        store.apply(11, Change.SightingChanged(sighting.copy(status = "REJECTED", decidedBy = "Ayesha Raza")))
        assertEquals("REJECTED", row().status)
    }

    @Test fun undoWorksOnlyBeforeSending() = runBlocking {
        store.replaceAll(snapshot)
        val id = confirm(now = 1_000, delay = 6_000)
        assertFalse(store.undo(id, 7_500))
        assertTrue(store.undo(id, 2_000))
        assertEquals("PENDING", row().status)
    }

    @Test fun undoPutsBackAnAutomaticApproval() = runBlocking {
        val auto = sighting.copy(status = "CONFIRMED", decidedBy = "SAVTE", decidedAt = 5, automatic = true)
        store.replaceAll(snapshot.copy(sightings = listOf(auto)))
        val flag = QueuedDecision(DecisionDto("d1", "s1", "FLAGGED", decidedAt = 1_000), "Hamza", Standing("CONFIRMED", "SAVTE", 5, "", true))
        val id = store.enqueue(Kind.DECISION, "s1", "Flagged", WireJson.encodeToString(flag), 1_000, 6_000)
        assertEquals("FLAGGED", row().status)
        store.apply(11, Change.SightingChanged(auto))
        assertEquals("FLAGGED", row().status)
        assertTrue(store.undo(id, 2_000))
        assertEquals("CONFIRMED", row().status)
        assertTrue(row().automatic)
    }

    @Test fun applyingAdvancesThePosition() = runBlocking {
        store.replaceAll(snapshot)
        assertTrue(store.apply(11, Change.SightingChanged(sighting.copy(id = "s2"))))
        assertEquals(11, store.position()!!.cursor)
    }
}
