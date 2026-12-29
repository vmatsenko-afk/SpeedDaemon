package com.speeddaemon.app

import java.io.*
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.channels.FileChannel
import java.util.zip.Deflater
import kotlin.math.*

/**
 * A bounded-memory state converter. Points live in a temporary disk index, then road
 * segments are bucketed on disk, compressed by tile and merged into the final pack.
 * Callers must delete the private scratch directory even if conversion is interrupted.
 */
internal class RoadWriter(private val temp: File) : Closeable {
    private val nodes = File(temp,"points")
    private val sink = nodes.outputStream()
    private val page = ByteBuffer.allocate(128*1024)
    private var count = 0
    private var previousId = 0L
    private var index = LongArray(4096)
    private var pages = 0
    private val windows = ArrayList<ByteBuffer>()
    private val buckets = arrayOfNulls<DataOutputStream>(128)
    private val known = HashSet<Int>()
    private val segment = ByteBuffer.allocate(10).order(ByteOrder.LITTLE_ENDIAN)

    fun node(id: Long, lat: Int, lon: Int) {
        require(id > previousId && windows.isEmpty())
        previousId = id
        require(lat in -90_000_000..90_000_000 && lon in -180_000_000..180_000_000)
        if (count % 512 == 0) {
            if (pages == index.size) index = index.copyOf(pages*2)
            index[pages++] = id
        }
        if (page.remaining() < 16) flushPage()
        page.putLong(id).putInt(lat).putInt(lon)
        count++
    }

    private fun flushPage() {
        sink.write(page.array(),0,page.position())
        page.clear()
    }

    private fun mapNodes() {
        flushPage()
        sink.close()
        nodes.inputStream().channel.use { channel ->
            var offset = 0L
            while (offset < channel.size()) {
                val length = min(1L shl 28,channel.size()-offset)
                windows += channel.map(FileChannel.MapMode.READ_ONLY,offset,length)
                offset += length
            }
        }
    }

    fun lookup(id: Long): Long {
        if (windows.isEmpty()) mapNodes()
        val found = index.binarySearch(id,0,pages)
        val block = if (found >= 0) found else -found-2
        if (block < 0) return Long.MIN_VALUE
        val record = block * 512
        val buffer = windows[record ushr 24]
        val start = (record and 0xffffff) * 16
        var lo = 0
        var hi = min(512,count-record)-1
        while (lo <= hi) {
            val mid = (lo+hi) ushr 1
            val off = start + mid*16
            val actual = buffer.getLong(off)
            when {
                id > actual -> lo = mid+1
                id < actual -> hi = mid-1
                else -> return buffer.getLong(off+8)
            }
        }
        return Long.MIN_VALUE
    }

    fun edge(first: Long, last: Long, forward: Int, back: Int) {
        val x = (first shr 32).toInt()
        val y = first.toInt()
        val vx = (last shr 32).toInt()-x
        val vy = last.toInt()-y
        val steps = max(1,(max(abs(vx),abs(vy))+3999)/4000)
        if (steps > 1000) return
        var a = x
        var b = y
        for (step in 1..steps) {
            val c = x + (vx.toLong()*step).floorDiv(steps.toLong()).toInt()
            val d = y + (vy.toLong()*step).floorDiv(steps.toLong()).toInt()
            if (a != c || b != d) {
                val i = (a+c).floorDiv(20000)
                val j = (b+d).floorDiv(20000)
                val key = (i+9000)*36000 + j+18000
                if (forward in 1..150 || back in 1..150) known.add(key)
                val bucket = key and 127
                val out = buckets[bucket] ?: DataOutputStream(
                    File(temp,"b$bucket").outputStream().buffered(32768)
                ).also { buckets[bucket] = it }
                segment.clear()
                segment.putShort((a-i*10000).toShort()).putShort((b-j*10000).toShort())
                segment.putShort((c-i*10000).toShort()).putShort((d-j*10000).toShort())
                segment.put(forward.toByte()).put(back.toByte())
                out.writeInt(key)
                out.write(segment.array())
            }
            a = c; b = d
        }
    }

    private fun nearby(key: Int): Boolean {
        for (i in -1..1) for (j in -1..1) if (key+i*36000+j in known) return true
        return false
    }

    private data class Tile(val key: Int, val start: Long, val length: Int)
    fun finish(dest: File, name: String, stamp: Int, step: (Int) -> Unit) {
        close()
        nodes.delete()
        require(known.isNotEmpty() && stamp > 0)
        val entries = ArrayList<Tile>()
        val zip = Deflater(5)
        val buffer = ByteArray(32768)
        val blob = File(temp,"blocks")
        try {
            blob.outputStream().buffered(65536).use { store ->
                var offset = 0L
                for (i in buckets.indices) {
                    step(i)
                    val item = File(temp,"b$i")
                    if (!item.isFile) continue
                    val raw = HashMap<Int, ByteArrayOutputStream>()
                    require(item.length() % 14 == 0L)
                    DataInputStream(item.inputStream().buffered(65536)).use { input ->
                        val row = ByteArray(10)
                        repeat((item.length()/14).toInt()) {
                            val k = input.readInt()
                            input.readFully(row)
                            raw.getOrPut(k) { ByteArrayOutputStream() }.write(row)
                        }
                    }
                    item.delete()
                    for ((key, bytes) in raw) {
                        if (!nearby(key)) continue
                        require(bytes.size() in 10..2_000_000)
                        val begin = offset
                        zip.reset()
                        zip.setInput(bytes.toByteArray())
                        zip.finish()
                        while (!zip.finished()) {
                            val n = zip.deflate(buffer)
                            require(n > 0 || zip.finished())
                            store.write(buffer,0,n)
                            offset += n
                        }
                        entries.add(Tile(key,begin,(offset-begin).toInt()))
                    }
                }
            }
        } finally { zip.end() }
        entries.sortBy { it.key }
        val header = ByteBuffer.allocate(Roads.HEADER+entries.size*12).order(ByteOrder.LITTLE_ENDIAN)
        header.putInt(0x31524453).putInt(stamp).putInt(entries.size)
        val label = name.toByteArray(Charsets.US_ASCII)
        require(label.size in 1..31)
        header.put(label)
        header.position(44)
        header.put(("© OpenStreetMap contributors | https://www.openstreetmap.org/copyright | " +
            "ODbL 1.0 https://opendatacommons.org/licenses/odbl/1-0/").toByteArray())
        header.position(Roads.HEADER)
        var cursor = header.capacity()
        for (tile in entries) {
            header.putInt(tile.key).putInt(cursor).putInt(tile.length)
            cursor += tile.length
            require(cursor in 1..500_000_000)
        }
        dest.outputStream().buffered(65536).use { output ->
            output.write(header.array())
            RandomAccessFile(blob,"r").use { input ->
                for ((index, tile) in entries.withIndex()) {
                    if ((index and 1023) == 0) step(128 + index*32/entries.size)
                    input.seek(tile.start)
                    var left = tile.length
                    while (left > 0) {
                        val n = min(left,buffer.size)
                        input.readFully(buffer,0,n)
                        output.write(buffer,0,n)
                        left -= n
                    }
                }
            }
        }
        step(160)
        require(dest.length() == cursor.toLong())
    }
    override fun close() {
        sink.close()
        buckets.forEach { it?.close() }
        windows.clear()
    }
}
