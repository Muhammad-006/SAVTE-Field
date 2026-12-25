package pk.savte.field.domain.logic

import pk.savte.field.domain.model.Signals
import kotlin.math.max
import kotlin.math.min

object Confidence {
    const val SEARCH_THRESHOLD = 0.73
    const val WINDOW_THRESHOLD = 0.67
    private const val APPEARANCE = 0.45
    private const val PLATE = 0.30
    private const val TIMING = 0.15
    private const val TYPE = 0.10

    /** Weighted mean of the signals that exist, so an unread plate does not count against the car. */
    fun fuse(s: Signals): Double {
        val parts = listOfNotNull(APPEARANCE to s.appearance, s.plate?.let { PLATE to it }, s.timing?.let { TIMING to it }, TYPE to s.type)
        return parts.sumOf { (w, v) -> w * v } / parts.sumOf { it.first }
    }

    /** The one thing an officer should look at first. */
    fun advice(s: Signals): String = when {
        s.plate != null && s.plate < 0.6 -> "The plate does not match. Check it before you confirm."
        s.type < 0.5 -> "The body shape looks different from the target."
        s.plate == null -> "No plate was read. Judge by the vehicle itself."
        s.plate >= 0.99 && s.appearance >= 0.85 -> "Plate and appearance both match."
        s.plate < 0.99 -> "The plate is close but not exact. A misread is possible."
        else -> "The plate matches, but the appearance is only fair."
    }
}

/** When a sighting needs no person. Both proofs are required: a very similar car, and its exact plate. */
object AutoApproval {
    const val THRESHOLD = 0.80
    const val SIGNED_BY = "SAVTE"

    fun applies(s: Signals, plateReliable: Boolean) = plateReliable && s.plate != null && s.plate >= 1.0 && s.appearance >= THRESHOLD
}

object Plates {
    fun normalise(plate: String) = plate.uppercase().filter { it.isLetterOrDigit() }

    /** 1 minus the edit distance over the longer length. */
    fun similarity(first: String, second: String): Double {
        val a = normalise(first)
        val b = normalise(second)
        if (a.isEmpty() || b.isEmpty()) return 0.0
        var previous = IntArray(b.length + 1) { it }
        for (i in 1..a.length) {
            val row = IntArray(b.length + 1)
            row[0] = i
            for (j in 1..b.length) {
                row[j] = min(min(previous[j] + 1, row[j - 1] + 1), previous[j - 1] + if (a[i - 1] == b[j - 1]) 0 else 1)
            }
            previous = row
        }
        return 1.0 - previous[b.length].toDouble() / max(a.length, b.length)
    }

    /** Characters of [read] that differ from [expected] at the same place, for highlighting. */
    fun mismatches(read: String, expected: String): Set<Int> {
        if (normalise(read).length != normalise(expected).length || read.length != expected.length) return emptySet()
        return read.indices.filterTo(mutableSetOf()) { !read[it].equals(expected[it], ignoreCase = true) }
    }
}
