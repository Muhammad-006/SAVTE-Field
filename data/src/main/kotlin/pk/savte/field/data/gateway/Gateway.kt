package pk.savte.field.data.gateway

import kotlinx.coroutines.flow.Flow
import pk.savte.field.data.net.AuditDto
import pk.savte.field.data.net.DecisionDto
import pk.savte.field.data.net.SightingDto
import pk.savte.field.data.net.SnapshotDto
import pk.savte.field.data.net.TargetDto
import pk.savte.field.data.net.TargetRequest
import pk.savte.field.data.net.WindowDto

/** How far a cache has read, and in which database. */
data class Position(val epoch: String, val cursor: Long)

sealed interface GatewayMessage {
    /** Replace everything. */
    data class Snapshot(val data: SnapshotDto) : GatewayMessage
    data class Changed(val seq: Long, val change: Change) : GatewayMessage
    /** The stream is open; sent again with every heartbeat. */
    data class Alive(val serverTime: Long, val source: String? = null) : GatewayMessage
}

sealed interface Change {
    data class SightingChanged(val sighting: SightingDto) : Change
    data class TargetChanged(val target: TargetDto) : Change
    data class WindowChanged(val window: WindowDto) : Change
    data class AuditAdded(val entry: AuditDto) : Change
    /** A kind this version does not know. The position still advances past it. */
    data object Unknown : Change
}

sealed class GatewayError(message: String) : Exception(message) {
    /** Worth trying again. */
    class Unreachable(message: String) : GatewayError(message)
    /** The session has ended and only a new sign-in helps. */
    class SignedOut : GatewayError("Your session has ended. Sign in again.")
    /** Trying again would give the same answer. */
    class Refused(message: String) : GatewayError(message)
    /** Someone else settled it first; [current] is how it stands. */
    class Conflict(message: String, val current: SightingDto?) : GatewayError(message)
}

/**
 * Everything the app needs from a server. The real gateway and the on-phone demo both implement it,
 * so nothing above this line knows which one is running.
 */
interface Gateway {
    /** Runs until the connection ends, which is always reported as a [GatewayError]. */
    fun connect(from: Position?): Flow<GatewayMessage>
    suspend fun decide(decision: DecisionDto): SightingDto
    suspend fun saveTarget(id: String, target: TargetRequest): TargetDto
    suspend fun uploadPhoto(targetId: String, path: String): TargetDto
    suspend fun setTargetStatus(targetId: String, status: String): TargetDto
}
