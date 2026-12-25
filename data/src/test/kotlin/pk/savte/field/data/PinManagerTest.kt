package pk.savte.field.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import pk.savte.field.data.session.LockState
import pk.savte.field.data.session.PinManager
import pk.savte.field.data.session.PinResult
import pk.savte.field.data.session.SecretStore

class PinManagerTest {
    private val disk = mutableMapOf<String, String>()
    private val secrets = object : SecretStore {
        override fun read(name: String) = disk[name]
        override fun write(name: String, value: String?) {
            if (value == null) disk.remove(name) else disk[name] = value
        }
    }
    private var now = 0L
    private fun manager() = PinManager(secrets, { now }, Dispatchers.Unconfined)

    @Test fun `locks out after five wrong tries, even across a restart`() = runTest {
        manager().create("2580")
        repeat(4) { assertEquals(PinResult.Wrong(4 - it), manager().unlock("0000")) }
        assertEquals(PinResult.Wait(30_000), manager().unlock("0000"))
        assertEquals("the right PIN has to wait too", PinResult.Wait(30_000), manager().unlock("2580"))
        now = 30_000
        val m = manager()
        assertEquals(PinResult.Right, m.unlock("2580"))
        assertEquals(LockState.OPEN, m.state.value)
        assertTrue("pin_failures" !in disk)
    }

    @Test fun `locks only when the app was away long enough`() = runTest {
        val m = manager()
        m.create("2580")
        m.appLeft()
        now += 59_000
        m.appReturned(60_000)
        assertEquals(LockState.OPEN, m.state.value)
        m.appLeft()
        now += 60_000
        m.appReturned(60_000)
        assertEquals(LockState.LOCKED, m.state.value)
    }
}
