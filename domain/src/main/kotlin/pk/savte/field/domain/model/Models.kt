package pk.savte.field.domain.model

/** All times are UTC epoch milliseconds, corrected to the gateway's clock. */
enum class Role { OPERATOR, OFFICER }

data class User(
    val id: String,
    val username: String,
    val displayName: String,
    val role: Role,
    val badge: String,
    val unit: String,
) {
    val isOperator get() = role == Role.OPERATOR
    val initials get() = displayName.split(' ').filter { it.isNotBlank() }.take(2).joinToString("") { it.first().uppercase() }
}

data class GeoPoint(val lat: Double, val lon: Double)

data class Camera(val id: String, val name: String, val position: GeoPoint, val online: Boolean = true)

data class Road(
    val id: String,
    val from: String,
    val to: String,
    val distanceM: Double,
    val speedLimitKmh: Double,
    val path: List<GeoPoint>,
) {
    fun otherEnd(cameraId: String) = if (cameraId == from) to else from
    fun touches(cameraId: String) = cameraId == from || cameraId == to

    /** The road's points in driving order when leaving [cameraId]. */
    fun pathFrom(cameraId: String) = if (cameraId == from) path else path.asReversed()
}

data class Bounds(val south: Double, val west: Double, val north: Double, val east: Double) {
    operator fun contains(p: GeoPoint) = p.lat in south..north && p.lon in west..east
}

enum class StreetKind { MAIN, SECOND, LOCAL }

data class Street(val name: String, val kind: StreetKind, val path: List<GeoPoint>)

data class Place(val name: String, val position: GeoPoint)

/** The whole map: small enough to keep in the database, so it never needs a tile server. */
data class MapPack(
    val version: Int,
    val name: String,
    val bounds: Bounds,
    val cameras: List<Camera>,
    val roads: List<Road>,
    val minorRoads: List<List<GeoPoint>>,
    val water: List<List<GeoPoint>>,
    val parks: List<List<GeoPoint>>,
    val places: List<Place>,
    /** Real streets, when the map was made from OpenStreetMap. */
    val streets: List<Street> = emptyList(),
    /** Shown on the map. OpenStreetMap asks for this credit. */
    val credit: String = "",
) {
    private val camerasById = cameras.associateBy { it.id }
    private val roadsById = roads.associateBy { it.id }
    fun camera(id: String?) = camerasById[id]
    fun road(id: String) = roadsById[id]
    fun branches(cameraId: String) = roads.filter { it.touches(cameraId) }
    fun cameraName(id: String?) = camerasById[id]?.name ?: id ?: "Unknown camera"
}

enum class VehicleColor(val label: String, val argb: Long) {
    WHITE("White", 0xFFE2E5E6), BLACK("Black", 0xFF26292E), SILVER("Silver", 0xFFA5ACB2), GREY("Grey", 0xFF666D74),
    RED("Red", 0xFFAA2C28), BLUE("Blue", 0xFF2A5494), GREEN("Green", 0xFF2E6C4E), YELLOW("Yellow", 0xFFD6AA30),
    BROWN("Brown", 0xFF70523C), UNKNOWN("Not known", 0xFF82888C),
}

enum class BodyType(val label: String) {
    SEDAN("Sedan"), HATCHBACK("Hatchback"), SUV("SUV"), PICKUP("Pickup"), VAN("Van"), UNKNOWN("Not known")
}

enum class Priority(val label: String) { LOW("Low"), NORMAL("Normal"), HIGH("High") }

enum class TargetStatus(val label: String) { ACTIVE("Searching"), PAUSED("Paused"), CLOSED("Closed") }

data class Target(
    val id: String,
    val label: String,
    val plate: String = "",
    val plateReliable: Boolean = true,
    val make: String = "",
    val model: String = "",
    val color: VehicleColor = VehicleColor.UNKNOWN,
    val body: BodyType = BodyType.UNKNOWN,
    val marks: String = "",
    val priority: Priority = Priority.NORMAL,
    val status: TargetStatus = TargetStatus.ACTIVE,
    val photo: String? = null,
    val lastCameraId: String? = null,
    val lastSeenAt: Long? = null,
    val createdBy: String = "",
    val createdAt: Long = 0,
    val updatedAt: Long = 0,
    /** True while an edit made on this phone has not reached the gateway. */
    val unsynced: Boolean = false,
) {
    val vehicle get() = listOf(color.takeIf { it != VehicleColor.UNKNOWN }?.label, make, model).filterNot { it.isNullOrBlank() }.joinToString(" ")
        .ifBlank { body.label }
}

/** Each score is 0..1. Null means the signal was not available, which is not the same as zero. */
data class Signals(val appearance: Double, val plate: Double?, val type: Double, val timing: Double?)

data class Evidence(val url: String, val label: String)

enum class SightingStatus(val label: String) { PENDING("Needs a decision"), CONFIRMED("Confirmed"), REJECTED("Rejected"), FLAGGED("Flagged") }

enum class Verdict(val status: SightingStatus, val label: String) {
    CONFIRMED(SightingStatus.CONFIRMED, "Confirm"),
    REJECTED(SightingStatus.REJECTED, "Reject"),
    FLAGGED(SightingStatus.FLAGGED, "Flag"),
}

data class Sighting(
    val id: String,
    val targetId: String,
    val cameraId: String,
    val seenAt: Long,
    val plateGuess: String,
    val body: BodyType,
    val color: VehicleColor,
    val headingDeg: Double,
    val signals: Signals,
    val threshold: Double,
    val confidence: Double,
    val withinWindow: Boolean,
    val evidence: List<Evidence>,
    val status: SightingStatus = SightingStatus.PENDING,
    val decidedBy: String? = null,
    val decidedAt: Long? = null,
    val note: String = "",
    val unsynced: Boolean = false,
    /** Confirmed by the approval rule. No person has looked at it. */
    val automatic: Boolean = false,
) {
    val statusLabel get() = if (automatic) "Auto-confirmed" else status.label
}

enum class WindowState { ARMED, HIT, EXPIRED, CANCELLED }

data class ArrivalWindow(
    val id: String,
    val targetId: String,
    val sightingId: String,
    val roadId: String,
    val fromCameraId: String,
    val toCameraId: String,
    val departedAt: Long,
    val startAt: Long,
    val endAt: Long,
    val probability: Double,
    val state: WindowState = WindowState.ARMED,
)

data class Decision(
    val id: String,
    val sightingId: String,
    val verdict: Verdict,
    val note: String,
    val decidedAt: Long,
    val position: GeoPoint? = null,
)

data class AuditEntry(
    val seq: Long,
    val at: Long,
    val actor: String,
    val role: Role,
    val action: String,
    val entity: String,
    val entityId: String,
    val detail: String,
    val hash: String,
)

/** One row of the alert feed: a sighting with everything needed to draw it. */
data class FeedItem(val sighting: Sighting, val target: Target?, val cameraName: String)

enum class SyncState { WAITING, FAILED, CONFLICT }

/** A change made on this phone that the gateway has not accepted yet. */
data class PendingChange(
    val id: Long,
    val title: String,
    val state: SyncState,
    val attempts: Int,
    val problem: String?,
    val createdAt: Long,
)

/** Where the sightings come from. The officer must never mistake practice data for the real thing. */
enum class DataSource { UNKNOWN, DEMO, SIMULATED, CAMERAS }

sealed interface Connection {
    data object Idle : Connection
    data object Connecting : Connection
    data object Live : Connection
    /** Not reachable; the next try is at [retryAt] on this phone's own clock. */
    data class Offline(val retryAt: Long, val reason: String) : Connection
    data object SignedOut : Connection
}
