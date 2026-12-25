package pk.savte.field.data.session

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import pk.savte.field.domain.logic.PinHasher
import pk.savte.field.domain.logic.PinLockout

enum class LockState { NO_PIN, LOCKED, OPEN }

sealed interface PinResult {
    data object Right : PinResult
    data class Wrong(val triesLeft: Int) : PinResult
    data class Wait(val untilMs: Long) : PinResult
}

/** The lock on the phone. Wrong tries are counted on disk, so restarting the app does not reset them. */
class PinManager(
    private val secrets: SecretStore,
    private val time: () -> Long = System::currentTimeMillis,
    private val work: CoroutineDispatcher = Dispatchers.Default,
) {
    private val lock = MutableStateFlow(if (secrets.read(PIN) == null) LockState.NO_PIN else LockState.LOCKED)
    val state: StateFlow<LockState> = lock.asStateFlow()
    private var leftAt: Long? = null

    suspend fun create(pin: String) = withContext(work) {
        secrets.write(PIN, PinHasher.hash(pin))
        clearFailures()
        lock.value = LockState.OPEN
    }

    suspend fun check(pin: String): PinResult = withContext(work) {
        val until = secrets.read(UNTIL)?.toLongOrNull() ?: 0
        if (time() < until) return@withContext PinResult.Wait(until)
        if (PinHasher.matches(pin, secrets.read(PIN).orEmpty())) {
            clearFailures()
            return@withContext PinResult.Right
        }
        val failures = (secrets.read(FAILURES)?.toIntOrNull() ?: 0) + 1
        secrets.write(FAILURES, failures.toString())
        val wait = PinLockout.waitMs(failures)
        if (wait == 0L) return@withContext PinResult.Wrong(PinLockout.FREE_TRIES - failures)
        (time() + wait).let {
            secrets.write(UNTIL, it.toString())
            PinResult.Wait(it)
        }
    }

    suspend fun unlock(pin: String): PinResult = check(pin).also { if (it == PinResult.Right) lock.value = LockState.OPEN }

    fun lockNow() {
        if (lock.value == LockState.OPEN) lock.value = LockState.LOCKED
    }

    fun appLeft() {
        leftAt = time()
    }

    fun appReturned(graceMs: Long) {
        leftAt?.let { if (time() - it >= graceMs) lockNow() }
        leftAt = null
    }

    fun forget() {
        secrets.write(PIN, null)
        clearFailures()
        lock.value = LockState.NO_PIN
    }

    private fun clearFailures() {
        secrets.write(FAILURES, null)
        secrets.write(UNTIL, null)
    }

    private companion object {
        const val PIN = "pin"
        const val FAILURES = "pin_failures"
        const val UNTIL = "pin_until"
    }
}
