package com.speeddaemon.app

import java.io.*
import java.time.Instant
import java.time.ZoneOffset
import java.util.zip.Inflater
import kotlin.math.roundToInt

/** Streaming reader for the sorted, zlib-compressed OSMPBF files published by Geofabrik.
 * Unsupported formats fail the current state without modifying any installed pack.
 * Format: https://wiki.openstreetmap.org/wiki/PBF_Format
 */
private class Slice(val bytes: ByteArray, var pos: Int = 0, val end: Int = bytes.size) {
    fun more() = pos < end
    fun number(): Long {
        var v = 0L
        var shift = 0
        while (pos < end && shift < 64) {
            val b = bytes[pos++].toInt()
            v = v or ((b.toLong() and 127L) shl shift)
            if (b >= 0) return v
            shift += 7
        }
        throw IOException("Invalid integer in road data")
    }
    fun signed(): Long {
        val v = number()
        return (v ushr 1) xor -(v and 1)
    }
    fun part(): Slice {
        val n = number().toInt()
        require(n in 0..(end-pos))
        val result = Slice(bytes,pos,pos+n)
        pos += n
        return result
    }
    fun text() = String(bytes, pos, end-pos, Charsets.UTF_8)
    fun skip(tag: Int) {
        when (tag and 7) {
            0 -> number()
            1 -> pos += 8
            2 -> { val len = number().toInt(); require(len in 0..(end-pos)); pos += len }
            5 -> pos += 4
            else -> throw IOException("Unknown field type")
        }
        require(pos <= end)
    }
}

internal object RoadTags {
    val classes = setOf("motorway","trunk","primary","secondary","tertiary","residential",
        "living_street","unclassified","service","road","motorway_link","trunk_link",
        "primary_link","secondary_link","tertiary_link")
    private val numeric = Regex("""([0-9]{1,3}(?:[.][0-9])?)\s*(mph|km/h|kmh|kph)?""")
    fun speed(tag: String?): Int {
        val m = numeric.matchEntire(tag?.trim()?.lowercase() ?: return 0) ?: return 0
        val value = m.groupValues[1].toDouble() / if (m.groupValues[2] == "mph") 1.0 else 1.609344
        return if (value in 1.0..150.0) value.roundToInt() else 0
    }
}

internal class OsmReader(private val output: RoadWriter) {
    private var granularity = 100
    private var latOrigin = 0L
    private var lonOrigin = 0L
    private var stamp = 0
    private val inflater = Inflater()
    private var compressed = ByteArray(0)
    private var uncompressed = ByteArray(0)

    fun read(input: InputStream, progress: (Long) -> Unit): Int {
        var bytes = 0L
        var headerSeen = false
        val stream = DataInputStream(input.buffered(128*1024))
        try {
            while (true) {
                val first = stream.read()
                if (first < 0) break
                val length = (first shl 24) or (stream.readUnsignedByte() shl 16) or stream.readUnsignedShort()
                require(length in 1..65536)
                val header = Slice(ByteArray(length).also { stream.readFully(it) })
                var type = ""
                var size = 0
                while (header.more()) when (val tag = header.number().toInt()) {
                    10 -> type = header.part().text()
                    24 -> size = header.number().toInt()
                    else -> header.skip(tag)
                }
                require(size in 1..33554432)
                if (compressed.size < size) compressed = ByteArray(size + 2048)
                stream.readFully(compressed,0,size)
                bytes += size + length + 4
                val payload = blob(Slice(compressed,0,size))
                when (type) {
                    "OSMHeader" -> {
                        require(!headerSeen)
                        headerSeen = true
                        while (payload.more()) when (val tag = payload.number().toInt()) {
                            256 -> {
                                val date = Instant.ofEpochSecond(payload.number()).atZone(ZoneOffset.UTC)
                                stamp = date.year*10000 + date.monthValue*100 + date.dayOfMonth
                            }
                            else -> payload.skip(tag)
                        }
                    }
                    "OSMData" -> { require(headerSeen); block(payload) }
                }
                progress(bytes)
            }
            require(headerSeen && stamp > 0)
            return stamp
        } finally {
            inflater.end()
            uncompressed = ByteArray(0)
            compressed = ByteArray(0)
        }
    }

    private fun blob(s: Slice): Slice {
        var length = 0
        var payload: Slice? = null
        while (s.more()) when (val tag = s.number().toInt()) {
            10 -> return s.part()
            16 -> length = s.number().toInt()
            26 -> payload = s.part()
            else -> s.skip(tag)
        }
        val z = requireNotNull(payload)
        require(length in 1..33554432)
        if (uncompressed.size < length) uncompressed = ByteArray(length+4096)
        inflater.reset()
        inflater.setInput(z.bytes,z.pos,z.end-z.pos)
        var total = 0
        while (!inflater.finished()) {
            val n = inflater.inflate(uncompressed,total,uncompressed.size-total)
            require(n > 0 || inflater.finished())
            total += n
        }
        require(total == length)
        return Slice(uncompressed,0,length)
    }

    private fun block(s: Slice) {
        granularity = 100; latOrigin = 0; lonOrigin = 0
        var table: Slice? = null
        val groups = ArrayList<Slice>()
        while (s.more()) when (val tag = s.number().toInt()) {
            10 -> table = s.part()
            18 -> groups.add(s.part())
            136 -> granularity = s.number().toInt()
            152 -> latOrigin = s.number()
            160 -> lonOrigin = s.number()
            else -> s.skip(tag)
        }
        var strings: List<String>? = null
        for (g in groups) while (g.more()) when (val tag = g.number().toInt()) {
            10 -> singleNode(g.part())
            18 -> dense(g.part())
            26 -> {
                if (strings == null) {
                    val t = requireNotNull(table)
                    strings = buildList {
                        while (t.more()) {
                            val k = t.number().toInt()
                            if (k == 10) add(t.part().text()) else t.skip(k)
                        }
                    }
                }
                way(g.part(), strings)
            }
            else -> g.skip(tag)
        }
    }

    private fun node(id: Long, lat: Long, lon: Long) {
        val a = (latOrigin + lat * granularity) / 1000.0
        val b = (lonOrigin + lon * granularity) / 1000.0
        output.node(id, a.roundToInt(), b.roundToInt())
    }
    private fun dense(s: Slice) {
        var ids: Slice? = null; var lats: Slice? = null; var lons: Slice? = null
        while (s.more()) when (val tag = s.number().toInt()) {
            10 -> ids = s.part()
            66 -> lats = s.part()
            74 -> lons = s.part()
            else -> s.skip(tag)
        }
        if (ids == null) return
        require(lats != null && lons != null)
        var id = 0L; var lat = 0L; var lon = 0L
        while (ids.more()) {
            id += ids.signed(); lat += lats.signed(); lon += lons.signed()
            node(id,lat,lon)
        }
    }
    private fun singleNode(s: Slice) {
        var id = 0L; var lat = 0L; var lon = 0L
        while (s.more()) when (val tag = s.number().toInt()) {
            8 -> id = s.signed()
            64 -> lat = s.signed()
            72 -> lon = s.signed()
            else -> s.skip(tag)
        }
        node(id,lat,lon)
    }
    private fun way(s: Slice, t: List<String>) {
        var keys: Slice? = null; var vals: Slice? = null; var refs: Slice? = null
        while (s.more()) when (val tag = s.number().toInt()) {
            18 -> keys = s.part()
            26 -> vals = s.part()
            66 -> refs = s.part()
            else -> s.skip(tag)
        }
        if (keys == null || vals == null || refs == null) return
        var road: String? = null; var limit: String? = null
        var forward: String? = null; var backward: String? = null; var oneway: String? = null
        var conditional = false; var roundabout = false
        while (keys.more()) {
            val key = t[keys.number().toInt()]
            val v = t[vals.number().toInt()]
            when (key) {
                "highway" -> road = v
                "area" -> if (v == "yes") return
                "maxspeed" -> limit = v
                "maxspeed:forward" -> forward = v
                "maxspeed:backward" -> backward = v
                "oneway" -> oneway = v
                "junction" -> roundabout = v == "roundabout"
                "maxspeed:type" -> if (v == "variable") conditional = true
                "construction" -> conditional = true
                "zone:traffic" -> if (v == "school") conditional = true
                "variable_speed_limit" -> if (v == "yes") conditional = true
                else -> if (key.startsWith("maxspeed:") && ("conditional" in key ||
                    "school" in key || "variable" in key || "lanes" in key)) conditional = true
            }
        }
        if (road !in RoadTags.classes) return
        var f = if (conditional) 0 else RoadTags.speed(forward ?: limit)
        var b = if (conditional) 0 else if (forward == null && backward == null) f else RoadTags.speed(backward ?: limit)
        when (oneway) {
            "yes","true","1" -> b = 255
            "-1" -> f = 255
            null -> if (road == "motorway" || roundabout) b = 255
        }
        var id = 0L
        var last = Long.MIN_VALUE
        while (refs.more()) {
            id += refs.signed()
            val next = output.lookup(id)
            if (last != Long.MIN_VALUE && next != Long.MIN_VALUE) output.edge(last,next,f,b)
            last = next
        }
    }
}
