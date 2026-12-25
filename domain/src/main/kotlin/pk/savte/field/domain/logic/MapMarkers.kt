package pk.savte.field.domain.logic

import pk.savte.field.domain.model.Sighting
import pk.savte.field.domain.model.SightingStatus
import pk.savte.field.domain.model.Target

/** Where to draw a vehicle: the camera that saw it last. */
data class TargetMarker(val target: Target, val cameraId: String, val confirmed: Boolean)

object MapMarkers {
    /**
     * One marker per target, at its latest sighting that nobody rejected. A sighting that still waits for a decision
     * counts too, otherwise a car stays invisible until someone confirms it.
     */
    fun of(targets: List<Target>, sightings: List<Sighting>): List<TargetMarker> {
        val latest = sightings.filter { it.status != SightingStatus.REJECTED }.groupBy { it.targetId }.mapValues { (_, all) -> all.maxBy { it.seenAt } }
        return targets.mapNotNull { t ->
            val seen = latest[t.id]
            val confirmedAt = t.lastCameraId
            when {
                // The last confirmed place can be newer than anything still in the list on this phone.
                confirmedAt != null && (seen == null || (t.lastSeenAt ?: 0) >= seen.seenAt) -> TargetMarker(t, confirmedAt, true)
                seen != null -> TargetMarker(t, seen.cameraId, seen.status == SightingStatus.CONFIRMED)
                else -> null
            }
        }
    }
}
