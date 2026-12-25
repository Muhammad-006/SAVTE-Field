package pk.savte.field.data.net

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement

/** The gateway's JSON, version 1. Unknown fields are ignored so an older app survives a newer gateway. */
val WireJson = Json {
    ignoreUnknownKeys = true
    explicitNulls = false
    encodeDefaults = true
}

@Serializable data class LoginRequest(val username: String, val password: String, val device: String)
@Serializable data class RefreshRequest(val refreshToken: String)
@Serializable data class UserDto(val id: String, val username: String, val displayName: String, val role: String, val badge: String = "", val unit: String = "")
@Serializable data class SessionDto(val accessToken: String, val accessExpiresAt: Long, val refreshToken: String, val user: UserDto, val serverTime: Long)

@Serializable data class BoundsDto(val south: Double, val west: Double, val north: Double, val east: Double)
@Serializable data class CameraDto(val id: String, val name: String, val lat: Double, val lon: Double, val online: Boolean = true)
@Serializable data class RoadDto(val id: String, val from: String, val to: String, val distanceM: Double, val speedLimitKmh: Double, val path: List<List<Double>>)
@Serializable data class StreetDto(val name: String = "", val kind: String, val path: List<List<Double>>)
@Serializable data class PlaceDto(val name: String, val lat: Double, val lon: Double)

@Serializable
data class MapDto(
    val version: Int,
    val name: String,
    val bounds: BoundsDto,
    val cameras: List<CameraDto>,
    val roads: List<RoadDto>,
    val minorRoads: List<List<List<Double>>> = emptyList(),
    val water: List<List<List<Double>>> = emptyList(),
    val parks: List<List<List<Double>>> = emptyList(),
    val places: List<PlaceDto> = emptyList(),
    val streets: List<StreetDto> = emptyList(),
    val credit: String = "",
)

@Serializable
data class TargetDto(
    val id: String,
    val label: String,
    val plate: String = "",
    val plateReliable: Boolean = true,
    val make: String = "",
    val model: String = "",
    val color: String = "UNKNOWN",
    val body: String = "UNKNOWN",
    val marks: String = "",
    val priority: String = "NORMAL",
    val status: String = "ACTIVE",
    val photoUrl: String? = null,
    val lastCameraId: String? = null,
    val lastSeenAt: Long? = null,
    val createdBy: String = "",
    val createdAt: Long = 0,
    val updatedAt: Long = 0,
)

@Serializable
data class TargetRequest(
    val label: String,
    val plate: String,
    val plateReliable: Boolean,
    val make: String,
    val model: String,
    val color: String,
    val body: String,
    val marks: String,
    val priority: String,
)

@Serializable data class StatusRequest(val status: String)
@Serializable data class SignalsDto(val appearance: Double, val plate: Double? = null, val type: Double, val timing: Double? = null)
@Serializable data class EvidenceDto(val url: String, val label: String)

@Serializable
data class SightingDto(
    val id: String,
    val targetId: String,
    val cameraId: String,
    val seenAt: Long,
    val plateGuess: String = "",
    val body: String,
    val color: String,
    val headingDeg: Double,
    val signals: SignalsDto,
    val threshold: Double,
    val confidence: Double,
    val withinWindow: Boolean,
    val evidence: List<EvidenceDto> = emptyList(),
    val status: String,
    val decidedBy: String? = null,
    val decidedAt: Long? = null,
    val note: String = "",
    val automatic: Boolean = false,
)

@Serializable
data class WindowDto(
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
    val state: String,
)

@Serializable
data class AuditDto(
    val seq: Long,
    val at: Long,
    val actor: String,
    val role: String,
    val action: String,
    val entity: String,
    val entityId: String,
    val detail: String = "",
    val hash: String = "",
)

@Serializable
data class SnapshotDto(
    val epoch: String,
    val cursor: Long,
    val serverTime: Long,
    val map: MapDto,
    val targets: List<TargetDto>,
    val sightings: List<SightingDto>,
    val windows: List<WindowDto>,
    val audit: List<AuditDto>,
    val source: String = "",
)

/** The decision [id] is made on the phone, so sending it twice cannot count twice. */
@Serializable
data class DecisionDto(
    val id: String,
    val sightingId: String,
    val verdict: String,
    val note: String = "",
    val decidedAt: Long,
    val lat: Double? = null,
    val lon: Double? = null,
)

@Serializable data class StreamDto(val type: String, val seq: Long? = null, val data: JsonElement? = null, val serverTime: Long? = null, val source: String? = null)
@Serializable data class ErrorDto(val message: String? = null, val detail: JsonElement? = null, val current: SightingDto? = null)
