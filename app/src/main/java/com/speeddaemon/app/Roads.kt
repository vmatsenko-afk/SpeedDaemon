package com.speeddaemon.app

import java.io.File
import java.io.FileInputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.zip.Inflater
import kotlin.math.*

data class Region(val name: String, val date: Int, val builtin: Boolean = false) {
    val version: String get() = date.toString().let {
        if (it.length != 8) "Undated map" else "${it.take(4)}-${it.substring(4,6)}-${it.takeLast(2)}"
    }
}

/**
 * The pack is a read-only, indexed road database. Only a small neighborhood is inflated.
 * Both tagged and untagged ways participate so a side road can veto a nearby freeway.
 */
class Roads(private val data: ByteBuffer, builtin: Boolean = false) {
    val region: Region
    private val tiles: Int
    private val cache = object : LinkedHashMap<Int, ByteArray>(24, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Int, ByteArray>?) = size > 18
    }

    init {
        data.order(ByteOrder.LITTLE_ENDIAN)
        require(data.limit() >= HEADER && data.getInt(0) == 0x31524453) { "Unknown road file" }
        val name = ByteArray(32).also { data.position(12); data.get(it) }.toString(Charsets.US_ASCII)
            .substringBefore('\u0000')
        require(name.matches(Regex("[A-Za-z0-9 ._-]{1,31}")) && name.isNotBlank())
        region = Region(name, data.getInt(4), builtin)
        tiles = data.getInt(8)
        require(tiles in 1..1_000_000)
        var end = HEADER + 12 * tiles
        require(end <= data.limit())
        var previous = -1
        repeat(tiles) { i ->
            val pos = HEADER + i*12
            val key = data.getInt(pos)
            val count = data.getInt(pos+8)
            require(key in 0..648_036_000 && key > previous && end == data.getInt(pos+4))
            require(count in 1..2_001_000 && count <= data.limit() - end)
            end += count
            previous = key
        }
        require(end == data.limit())
    }

    private fun position(key: Int): Int {
        var lo = 0
        var hi = tiles - 1
        while (lo <= hi) {
            val mid = (lo + hi) ushr 1
            val pos = HEADER + 12*mid
            val cmp = data.getInt(pos).compareTo(key)
            when {
                cmp == 0 -> return pos
                cmp < 0 -> lo = mid + 1
                else -> hi = mid - 1
            }
        }
        return -1
    }

    private fun inflate(pos: Int): ByteArray {
        val offset = data.getInt(pos+4)
        val count = data.getInt(pos+8)
        val compressed = ByteArray(count)
        data.duplicate().apply { position(offset); get(compressed) }
        val inflater = Inflater()
        try {
            inflater.setInput(compressed)
            var out = ByteArray(min(2_000_000, count*2 + 80))
            var used = 0
            while (!inflater.finished()) {
                if (used == out.size) {
                    require(used < 2_000_000)
                    out = out.copyOf(min(used*2, 2_000_000))
                }
                val n = inflater.inflate(out, used, out.size-used)
                require(n > 0 || inflater.finished())
                used += n
            }
            require(used > 0 && used % 10 == 0)
            return out.copyOf(used)
        } finally {
            inflater.end()
        }
    }

    fun validateBlocks() {
        var bytes = 0L
        repeat(tiles) {
            bytes += inflate(HEADER + it * 12).size
            require(bytes <= 1_600_000_000L)
        }
    }

    /** False means this region contains no geometry here and a different pack may apply. */
    @Synchronized
    fun visit(fix: Fix, match: Match): Boolean {
        val i = floor(fix.lat*100).toInt()
        val j = floor(fix.lon*100).toInt()
        val northScale = 0.111195
        val eastScale = northScale * cos(Math.toRadians(fix.lat))
        if (eastScale < .015) return false
        var found = false
        for (row in i-1..i+1) for (col in j-1..j+1) {
            val key = (row+9000)*36000 + col+18000
            val pos = position(key)
            if (pos < 0) continue
            val bytes = cache.getOrPut(key) { inflate(pos) }
            val buf = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
            val lat = fix.lat * 1e6 - row*10000
            val lon = fix.lon * 1e6 - col*10000
            while (buf.hasRemaining()) {
                val ay = (buf.short - lat) * northScale
                val ax = (buf.short - lon) * eastScale
                val by = (buf.short - lat) * northScale
                val bx = (buf.short - lon) * eastScale
                val f = buf.get().toInt() and 255
                val b = buf.get().toInt() and 255
                if (match.consider(ax,ay,bx,by,f,b)) found = true
            }
        }
        return found
    }

    fun limit(fix: Fix): Int? {
        if (fix.accuracy !in 0.0..25.0) return null
        val m = Match(fix.accuracy, fix.heading)
        visit(fix, m)
        return m.result()
    }

    companion object {
        const val HEADER = 240
        fun open(file: File): Roads = FileInputStream(file).channel.use {
            Roads(it.map(java.nio.channels.FileChannel.MapMode.READ_ONLY, 0, it.size()))
        }
    }
}

class Match(accuracy: Double, heading: Double?) {
    private val radius = (10 + accuracy * .85).coerceIn(13.0, 24.0)
    private val margin = (1.6 + accuracy * .36).coerceIn(2.4, 8.5)
    private val hasHeading = heading != null && heading.isFinite()
    private val east = sin(Math.toRadians(heading ?: 0.0))
    private val north = cos(Math.toRadians(heading ?: 0.0))
    private var best = Double.POSITIVE_INFINITY
    private var other = Double.POSITIVE_INFINITY
    private var value = 0

    /** Coordinates in metres east and north of the fix. 0 = unknown, 255 = wrong way. */
    fun consider(ax: Double, ay: Double, bx: Double, by: Double, forward: Int, back: Int): Boolean {
        if (min(ax,bx) > radius || max(ax,bx) < -radius || min(ay,by) > radius || max(ay,by) < -radius)
            return false
        val dx = bx-ax
        val dy = by-ay
        val length2 = dx*dx + dy*dy
        if (length2 < .01) return false
        val t = (-(ax*dx + ay*dy)/length2).coerceIn(0.0, 1.0)
        val distance = hypot(ax + t*dx, ay + t*dy)
        if (distance > radius) return false
        val dot = if (hasHeading) ((east*dx + north*dy)/sqrt(length2)).coerceIn(-1.0,1.0) else 1.0
        val candidate = when {
            hasHeading -> if (dot >= 0) forward else back
            back == 255 || forward == back -> forward
            forward == 255 -> back
            else -> 0
        }
        val speed = if (candidate in 1..150 && abs(dot) > .5) candidate else 0
        val score = distance + 30*(1-abs(dot)) + if (candidate == 255) 14 else 0
        if (score < best) {
            if (value != speed) other = best
            value = speed
            best = score
        } else if (value != speed && score < other) other = score
        return true
    }

    fun result(): Int? = value.takeIf { it > 0 && best <= radius && other-best >= margin }
}
