package com.speeddaemon.app

import kotlin.math.*

const val MPH_PER_MPS = 3600.0 / 1609.344
const val STALE_MS = 4_000L

data class Options(
    val caution: Boolean = true, val x: Int = 3,
    val warn: Boolean = true, val y: Int = 10,
    val rotate: Boolean = false, val awake: Boolean = true,
    val sound: Boolean = false, val smooth: Boolean = true,
    val logging: Boolean = true
) {
    fun checked(): Options {
        val low = x.coerceIn(1, 5)
        return copy(x = low, y = y.coerceIn(low + 1, 20))
    }

    fun signal(speed: Int?, limit: Int?): Signal {
        if (limit == null || limit <= 0 || speed == null) return Signal.NORMAL
        return when {
            warn && speed - limit >= y -> Signal.WARN
            caution && speed - limit >= x -> Signal.CAUTION
            else -> Signal.NORMAL
        }
    }
}

enum class Signal { NORMAL, CAUTION, WARN }

data class Fix(
    val lat: Double, val lon: Double, val accuracy: Double,
    val elapsed: Long, val wall: Long, val mps: Double?, val heading: Double?
)

data class Reading(val speed: Int? = null, val limit: Int? = null)

class SpeedFilter {
    private var last: Fix? = null
    private var filtered: Double? = null

    fun reset() { last = null; filtered = null }

    /** The first value is for the gauge. Integrate the unsmoothed value for the log. */
    fun measure(fix: Fix, smoothing: Boolean): Pair<Int?, Double?> {
        val previous = last
        if (previous != null && fix.elapsed <= previous.elapsed) return null to null
        val gap = previous?.let { fix.elapsed - it.elapsed } ?: Long.MAX_VALUE
        if (gap > STALE_MS) filtered = null
        val raw = fix.mps ?: if (previous != null && gap in 800..STALE_MS &&
            max(fix.accuracy, previous.accuracy) <= 12) {
            val north = (fix.lat - previous.lat) * 111_195
            val east = (fix.lon - previous.lon) * 111_195 * cos(Math.toRadians(fix.lat))
            val distance = hypot(north, east)
            if (distance > max(3.0, hypot(previous.accuracy, fix.accuracy)))
                distance * 1000 / gap else null
        } else null
        // Retain a longer baseline when receiver velocity is unavailable.
        if (fix.mps != null || previous == null || gap >= 800) last = fix
        if (raw == null || !raw.isFinite() || raw !in 0.0..135.0) {
            filtered = null
            return null to null
        }
        val mph = if (raw < 0.65) 0.0 else raw * MPH_PER_MPS
        val old = filtered
        val value = if (!smoothing || old == null || mph == 0.0 || abs(old - mph) > 5) mph
            else old + (mph - old) * (1 - exp(-gap / 530.0)).coerceIn(0.42, 1.0)
        filtered = value
        return value.roundToInt() to mph
    }
}

data class Trip(
    val id: Long, val started: Long, val duration: Long,
    val miles: Double, val topMph: Int
) {
    val average get() = if (duration > 0) miles * 3600000 / duration else 0.0
}

/** No coordinates enter this class. Elapsed times are monotonic, wall time is for labels only. */
class LogBook(private val save: (Trip) -> Unit) {
    var active: Trip? = null
        private set
    private var provisional: Trip? = null
    private var lastTime = -1L
    private var lastMotion = -1L
    private var lastCheckpoint = -1L
    private var lastSpeed = 0.0

    fun finish(keep: Boolean = true) {
        if (keep) active?.let(save)
        active = null
        provisional = null
        lastTime = -1L
        lastMotion = -1L
        lastCheckpoint = -1L
        lastSpeed = 0.0
    }

    fun tick(now: Long) {
        if (lastMotion >= 0 && now - lastMotion >= 180_000) finish()
    }

    fun sample(now: Long, wall: Long, mph: Double) {
        if (!mph.isFinite() || mph < 0 || now <= lastTime) return
        tick(now)
        val dt = now - lastTime
        if (active == null && (mph < 5 || dt > STALE_MS)) provisional = null
        val base = active ?: provisional
        if (base == null) {
            if (mph < 5) return
            provisional = Trip(wall, wall, 0, 0.0, mph.roundToInt())
            lastMotion = now
        } else {
            // Never connect distant fixes across tunnels, GPS loss or an app suspension.
            val increment = if (dt in 1..STALE_MS) (mph + lastSpeed) * 0.5 * dt / 3600000 else 0.0
            if (mph >= 1.5 || lastSpeed >= 1.5) lastMotion = now
            val next = base.copy(
                duration = base.duration + dt, miles = base.miles + increment,
                topMph = max(base.topMph, mph.roundToInt())
            )
            if (active != null || next.duration >= 3000) {
                active = next
                provisional = null
                if (lastCheckpoint < 0 || now - lastCheckpoint >= 10_000) {
                    lastCheckpoint = now
                    save(next)
                }
            } else provisional = next
        }
        lastTime = now
        lastSpeed = mph
    }
}

/** One short tone on entering red. A brief loss of a map match cannot cause a beep loop. */
class ToneGate {
    private var red = false
    private var soundedAt = -60_000L
    fun enter(signal: Signal, enabled: Boolean, now: Long): Boolean {
        val play = signal == Signal.WARN && !red && enabled && now - soundedAt >= 12_000
        red = signal == Signal.WARN
        if (play) soundedAt = now
        return play
    }
}
