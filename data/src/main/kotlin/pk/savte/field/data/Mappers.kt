package pk.savte.field.data

import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import pk.savte.field.data.db.AuditEntity
import pk.savte.field.data.db.OutboxEntity
import pk.savte.field.data.db.SightingEntity
import pk.savte.field.data.db.TargetEntity
import pk.savte.field.data.db.WindowEntity
import pk.savte.field.data.net.AuditDto
import pk.savte.field.data.net.EvidenceDto
import pk.savte.field.data.net.MapDto
import pk.savte.field.data.net.SightingDto
import pk.savte.field.data.net.SignalsDto
import pk.savte.field.data.net.TargetDto
import pk.savte.field.data.net.TargetRequest
import pk.savte.field.data.net.UserDto
import pk.savte.field.data.net.WindowDto
import pk.savte.field.data.net.WireJson
import pk.savte.field.domain.model.ArrivalWindow
import pk.savte.field.domain.model.AuditEntry
import pk.savte.field.domain.model.Bounds
import pk.savte.field.domain.model.Camera
import pk.savte.field.domain.model.Evidence
import pk.savte.field.domain.model.GeoPoint
import pk.savte.field.domain.model.MapPack
import pk.savte.field.domain.model.PendingChange
import pk.savte.field.domain.model.Place
import pk.savte.field.domain.model.Priority
import pk.savte.field.domain.model.Road
import pk.savte.field.domain.model.Role
import pk.savte.field.domain.model.Sighting
import pk.savte.field.domain.model.Signals
import pk.savte.field.domain.model.Street
import pk.savte.field.domain.model.StreetKind
import pk.savte.field.domain.model.SyncState
import pk.savte.field.domain.model.Target
import pk.savte.field.domain.model.User

/** Reads an enum by name; a value this version does not know becomes [fallback] instead of a crash. */
internal inline fun <reified E : Enum<E>> String?.asEnum(fallback: E): E = enumValues<E>().firstOrNull { it.name == this } ?: fallback

fun UserDto.toModel() = User(id, username, displayName, role.asEnum(Role.OFFICER), badge, unit)

private fun List<Double>.toPoint() = GeoPoint(this[0], this[1])

fun MapDto.toModel() = MapPack(
    version = version,
    name = name,
    bounds = Bounds(bounds.south, bounds.west, bounds.north, bounds.east),
    cameras = cameras.map { Camera(it.id, it.name, GeoPoint(it.lat, it.lon), it.online) },
    roads = roads.map { r -> Road(r.id, r.from, r.to, r.distanceM, r.speedLimitKmh, r.path.map { it.toPoint() }) },
    minorRoads = minorRoads.map { line -> line.map { it.toPoint() } },
    water = water.map { line -> line.map { it.toPoint() } },
    parks = parks.map { line -> line.map { it.toPoint() } },
    places = places.map { Place(it.name, GeoPoint(it.lat, it.lon)) },
    streets = streets.map { s -> Street(s.name, s.kind.asEnum(StreetKind.LOCAL), s.path.map { it.toPoint() }) },
    credit = credit,
)

fun TargetDto.toEntity() = TargetEntity(
    id, label, plate, plateReliable, make, model, color, body, marks, priority, status, photoUrl, lastCameraId, lastSeenAt, createdBy, createdAt, updatedAt, false,
)

fun TargetEntity.toModel() = Target(
    id, label, plate, plateReliable, make, model, color.asEnum(pk.savte.field.domain.model.VehicleColor.UNKNOWN),
    body.asEnum(pk.savte.field.domain.model.BodyType.UNKNOWN), marks, priority.asEnum(Priority.NORMAL),
    status.asEnum(pk.savte.field.domain.model.TargetStatus.ACTIVE), photo, lastCameraId, lastSeenAt, createdBy, createdAt, updatedAt, unsynced,
)

fun Target.toEntity() = TargetEntity(
    id, label, plate, plateReliable, make, model, color.name, body.name, marks, priority.name, status.name, photo, lastCameraId, lastSeenAt, createdBy,
    createdAt, updatedAt, unsynced,
)

fun Target.toDto() = TargetDto(
    id, label, plate, plateReliable, make, model, color.name, body.name, marks, priority.name, status.name, photo, lastCameraId, lastSeenAt, createdBy,
    createdAt, updatedAt,
)

fun Target.toRequest() = TargetRequest(label.trim(), plate.trim().uppercase(), plateReliable, make.trim(), model.trim(), color.name, body.name, marks.trim(), priority.name)

fun SightingDto.toEntity() = SightingEntity(
    id, targetId, cameraId, seenAt, plateGuess, body, color, headingDeg, signals.appearance, signals.plate, signals.type, signals.timing, threshold, confidence,
    withinWindow, WireJson.encodeToString(evidence), status, decidedBy, decidedAt, note, false, automatic,
)

fun SightingEntity.toModel() = Sighting(
    id, targetId, cameraId, seenAt, plateGuess, body.asEnum(pk.savte.field.domain.model.BodyType.UNKNOWN),
    color.asEnum(pk.savte.field.domain.model.VehicleColor.UNKNOWN), headingDeg, Signals(appearance, plate, type, timing), threshold, confidence, withinWindow,
    WireJson.decodeFromString<List<EvidenceDto>>(evidence).map { Evidence(it.url, it.label) },
    status.asEnum(pk.savte.field.domain.model.SightingStatus.PENDING), decidedBy, decidedAt, note, unsynced, automatic,
)

fun Sighting.toDto() = SightingDto(
    id, targetId, cameraId, seenAt, plateGuess, body.name, color.name, headingDeg,
    SignalsDto(signals.appearance, signals.plate, signals.type, signals.timing), threshold, confidence, withinWindow,
    evidence.map { EvidenceDto(it.url, it.label) }, status.name, decidedBy, decidedAt, note, automatic,
)

fun WindowDto.toEntity() = WindowEntity(id, targetId, sightingId, roadId, fromCameraId, toCameraId, departedAt, startAt, endAt, probability)
fun WindowEntity.toModel() = ArrivalWindow(id, targetId, sightingId, roadId, fromCameraId, toCameraId, departedAt, startAt, endAt, probability)
fun ArrivalWindow.toDto() = WindowDto(id, targetId, sightingId, roadId, fromCameraId, toCameraId, departedAt, startAt, endAt, probability, state.name)

fun AuditDto.toEntity() = AuditEntity(seq, at, actor, role, action, entity, entityId, detail, hash)
fun AuditEntity.toModel() = AuditEntry(seq, at, actor, role.asEnum(Role.OFFICER), action, entity, entityId, detail, hash)

fun OutboxEntity.toModel() = PendingChange(id, title, state.asEnum(SyncState.WAITING), attempts, problem, createdAt)
