package pk.savte.field.domain.logic

import pk.savte.field.domain.model.Sighting
import pk.savte.field.domain.model.SightingStatus
import pk.savte.field.domain.model.Target
import pk.savte.field.domain.model.User
import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec
import kotlin.math.min
import kotlin.random.Random

/** Who may do what. The gateway enforces the same rules; the app uses them to avoid dead buttons. */
object Permissions {
    fun canDecide(user: User, sighting: Sighting) =
        sighting.status == SightingStatus.PENDING || sighting.status == SightingStatus.FLAGGED || user.isOperator

    /** Anyone may question an approval that no person made. */
    fun canQuestion(sighting: Sighting) = sighting.automatic && sighting.status == SightingStatus.CONFIRMED

    fun canEdit(user: User, target: Target) = user.isOperator || target.createdBy == user.id || target.createdBy.isEmpty()
    fun canChangeStatus(user: User) = user.isOperator
}

object TargetValidator {
    data class Problems(val label: String? = null, val plate: String? = null, val identity: String? = null) {
        val none get() = label == null && plate == null && identity == null
    }

    private val plateShape = Regex("^[A-Z0-9][A-Z0-9 -]{2,12}[A-Z0-9]$")

    fun check(t: Target, hasPhoto: Boolean): Problems {
        val plate = t.plate.trim().uppercase()
        return Problems(
            label = "Give the target a short name, so others know which car you mean.".takeIf { t.label.isBlank() },
            plate = "Use 4 to 14 letters, digits, spaces or dashes.".takeIf { plate.isNotEmpty() && !plateShape.matches(plate) },
            identity = "Add a plate, a photo or a make, so the cameras have something to look for."
                .takeIf { plate.isEmpty() && !hasPhoto && t.make.isBlank() },
        )
    }
}

/** Wait times between reconnect tries: doubling, capped, with jitter so phones do not return in step. */
class Backoff(private val firstMs: Long = 1_000, private val maxMs: Long = 30_000, private val random: Random = Random.Default) {
    private var tries = 0
    fun next(): Long {
        val ceiling = min(maxMs, firstMs shl min(tries++, 10))
        return ceiling / 2 + random.nextLong(ceiling / 2 + 1)
    }

    fun reset() {
        tries = 0
    }
}

/** The PIN is stored only as a salted PBKDF2 hash. */
object PinHasher {
    private const val ITERATIONS = 60_000

    fun hash(pin: String): String {
        val salt = ByteArray(16).also { SecureRandom().nextBytes(it) }
        return "${salt.hex()}:${derive(pin, salt).hex()}"
    }

    fun matches(pin: String, stored: String): Boolean {
        val (salt, digest) = stored.split(':').takeIf { it.size == 2 } ?: return false
        return MessageDigest.isEqual(derive(pin, salt.unhex()), digest.unhex())
    }

    private fun derive(pin: String, salt: ByteArray) =
        SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(PBEKeySpec(pin.toCharArray(), salt, ITERATIONS, 256)).encoded

    private fun ByteArray.hex() = joinToString("") { "%02x".format(it) }
    private fun String.unhex() = chunked(2).map { it.toInt(16).toByte() }.toByteArray()
}

/** Five wrong PINs cost 30 seconds, and each further one doubles the wait up to 15 minutes. */
object PinLockout {
    const val FREE_TRIES = 5
    fun waitMs(failures: Int): Long =
        if (failures < FREE_TRIES) 0 else min(15 * 60_000L, 30_000L shl min(failures - FREE_TRIES, 10))

    fun isWeak(pin: String) = pin.toSet().size == 1 || pin in "0123456789" || pin in "9876543210"
}
