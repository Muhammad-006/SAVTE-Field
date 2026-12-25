package pk.savte.field.domain.simulation

import pk.savte.field.domain.logic.AutoApproval
import pk.savte.field.domain.logic.Confidence
import pk.savte.field.domain.logic.Plates
import pk.savte.field.domain.logic.WindowCalculator
import pk.savte.field.domain.model.ArrivalWindow
import pk.savte.field.domain.model.BodyType
import pk.savte.field.domain.model.MapPack
import pk.savte.field.domain.model.Road
import pk.savte.field.domain.model.Sighting
import pk.savte.field.domain.model.SightingStatus
import pk.savte.field.domain.model.Signals
import pk.savte.field.domain.model.Target
import pk.savte.field.domain.model.TargetStatus
import pk.savte.field.domain.model.VehicleColor
import pk.savte.field.domain.model.WindowState
import kotlin.math.abs
import kotlin.random.Random

/** What changed in one step of the demo. */
data class DemoChanges(val sightings: List<Sighting> = emptyList(), val windows: List<ArrivalWindow> = emptyList()) {
    val isEmpty get() = sightings.isEmpty() && windows.isEmpty()
}

/**
 * The gateway's simulator, on the phone. Targets drive the road graph, cameras report them,
 * and roughly one report in six is a look-alike. It has no clock of its own: the caller passes
 * the time, so tests can run an hour of traffic in a millisecond.
 */
class DemoWorld(private val map: MapPack, private val random: Random = Random.Default) {
    private data class Car(val at: String, val from: String?, val due: Long, val speedKmh: Double)

    private val cars = mutableMapOf<String, Car>()
    private val windows = mutableMapOf<String, ArrivalWindow>()
    private var counter = 0

    fun step(now: Long, targets: List<Target>): DemoChanges {
        val active = targets.filter { it.status == TargetStatus.ACTIVE }.associateBy { it.id }
        cars.keys.retainAll(active.keys)
        val sightings = mutableListOf<Sighting>()
        val changed = mutableListOf<ArrivalWindow>()
        active.values.forEachIndexed { i, target ->
            val car = cars[target.id]
            when {
                car == null -> cars[target.id] = Car(map.cameras.random(random).id, null, now + 2_000 + i * 8_000L, 50.0)
                now >= car.due -> {
                    report(target, car, now)?.let { (sighting, opened) ->
                        sightings += sighting
                        changed += opened
                    }
                    cars[target.id] = drive(car, now)
                }
            }
        }
        changed += end(now, WindowState.EXPIRED) { it.endAt < now }
        return DemoChanges(sightings, changed)
    }

    /** Call when a sighting is rejected: the windows it opened were a mistake. */
    fun rejected(sightingId: String, now: Long) = end(now, WindowState.CANCELLED) { it.sightingId == sightingId }
    fun stopped(targetId: String, now: Long) = end(now, WindowState.CANCELLED) { it.targetId == targetId }

    private fun end(@Suppress("UNUSED_PARAMETER") now: Long, state: WindowState, which: (ArrivalWindow) -> Boolean): List<ArrivalWindow> {
        val ended = windows.values.filter(which).map { it.copy(state = state) }
        ended.forEach { windows.remove(it.id) }
        return ended
    }

    private fun ahead(cameraId: String, cameFrom: String?): List<Road> {
        val all = map.branches(cameraId)
        return all.filter { it.otherEnd(cameraId) != cameFrom }.ifEmpty { all }
    }

    private fun drive(car: Car, now: Long): Car {
        val road = ahead(car.at, car.from).random(random)
        // Drivers keep roughly the same pace, which is what makes a window from the last speed useful.
        val speed = (car.speedKmh * random.nextDouble(0.86, 1.16)).coerceIn(34.0, 68.0).coerceAtMost(road.speedLimitKmh + 5)
        return Car(road.otherEnd(car.at), car.at, now + (road.distanceM / (speed / 3.6) * 1000).toLong(), speed)
    }

    private fun report(target: Target, car: Car, now: Long): Pair<Sighting, List<ArrivalWindow>>? {
        val decoy = random.nextDouble() < 0.17
        if (!decoy && random.nextDouble() < 0.06) return null
        val known = target.body.takeIf { it != BodyType.UNKNOWN } ?: BodyType.SEDAN
        val body = if (decoy && random.nextDouble() < 0.4) BodyType.entries.filter { it != BodyType.UNKNOWN }.random(random) else known
        val plate = if (decoy) randomPlate() else misread(target.plate)
        val appearance = if (decoy) random.nextDouble(0.675, 0.79) else random.nextDouble(0.76, 0.95)
        val window = windows.values.filter { it.targetId == target.id && it.toCameraId == car.at && now in it.startAt..it.endAt }.maxByOrNull { it.probability }
        val threshold = if (window != null) Confidence.WINDOW_THRESHOLD else Confidence.SEARCH_THRESHOLD
        if (appearance < threshold) return null
        val signals = Signals(
            appearance = appearance,
            plate = if (plate.isNotEmpty() && target.plate.isNotEmpty() && target.plateReliable) Plates.similarity(plate, target.plate) else null,
            type = if (body == known) random.nextDouble(0.86, 0.98) else random.nextDouble(0.2, 0.45),
            timing = window?.let {
                val middle = (it.startAt + it.endAt) / 2.0
                1 - 0.5 * abs(now - middle) / ((it.endAt - it.startAt) / 2.0)
            },
        )
        val sighting = Sighting(
            id = "demo-s-$now-${counter++}", targetId = target.id, cameraId = car.at, seenAt = now, plateGuess = plate, body = body,
            color = target.color.takeIf { it != VehicleColor.UNKNOWN } ?: VehicleColor.GREY, headingDeg = random.nextDouble(0.0, 360.0), signals = signals,
            threshold = threshold, confidence = Confidence.fuse(signals), withinWindow = window != null, evidence = emptyList(), status = SightingStatus.PENDING,
        ).let { if (AutoApproval.applies(signals, target.plateReliable)) it.copy(status = SightingStatus.CONFIRMED, decidedBy = AutoApproval.SIGNED_BY, decidedAt = now, automatic = true) else it }
        val ended = buildList {
            window?.let { hit -> addAll(end(now, WindowState.HIT) { it.id == hit.id }) }
            addAll(end(now, WindowState.CANCELLED) { it.targetId == target.id })
        }
        val roads = ahead(car.at, car.from)
        val speed = car.speedKmh.takeIf { random.nextDouble() < 0.6 }
        val opened = roads.map { road ->
            val travel = WindowCalculator.travel(road.distanceM, speed)
            ArrivalWindow(
                id = "demo-w-$now-${counter++}", targetId = target.id, sightingId = sighting.id, roadId = road.id, fromCameraId = car.at,
                toCameraId = road.otherEnd(car.at), departedAt = now, startAt = now + (travel.earliestS * 1000).toLong(),
                endAt = now + (travel.latestS * 1000).toLong(), probability = 1.0 / roads.size,
            )
        }
        opened.forEach { windows[it.id] = it }
        return sighting to ended + opened
    }

    private fun randomPlate() = (1..3).map { ('A'..'Z').random(random) }.joinToString("") + "-" + (1..4).map { ('0'..'9').random(random) }.joinToString("")

    private fun misread(plate: String): String {
        val roll = random.nextDouble()
        if (plate.isEmpty() || roll < 0.18) return ""
        if (roll < 0.42) {
            val i = plate.indices.random(random)
            if (plate[i].isLetterOrDigit()) {
                return plate.replaceRange(i, i + 1, (if (plate[i].isDigit()) ('0'..'9') else ('A'..'Z')).random(random).toString())
            }
        }
        return plate
    }
}
