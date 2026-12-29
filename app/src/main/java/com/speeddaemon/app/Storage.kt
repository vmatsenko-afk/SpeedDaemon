package com.speeddaemon.app

import android.app.Application
import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import android.net.Uri
import androidx.datastore.preferences.core.*
import androidx.datastore.preferences.preferencesDataStore
import java.io.File
import android.os.ParcelFileDescriptor
import java.io.IOException
import java.nio.channels.FileChannel
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.*

private val Context.prefs by preferencesDataStore(name = "options")

/** Single writer, also across activity recreation. A deletion cannot race an older checkpoint. */
class SpeedDaemon : Application() {
    private val io = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val updates = Channel<suspend () -> Unit>(Channel.UNLIMITED)
    private val db by lazy { History(this) }
    val options = CompletableDeferred<Options>()
    val saved = MutableStateFlow<List<Trip>>(emptyList())
    val error = MutableStateFlow<String?>(null)
    val atlas by lazy { Atlas(this) }
    val downloads by lazy { Downloads(this, io) }

    override fun onCreate() {
        super.onCreate()
        io.launch {
            for (work in updates) {
                try { work() } catch (e: Exception) {
                    if (e is CancellationException) throw e
                    error.value = "Storage unavailable. Check free space and try again."
                }
            }
        }
        updates.trySend {
            try {
                val p = prefs.data.first()
                options.complete(Options(
                    caution = p[booleanPreferencesKey("caution")] ?: true,
                    x = p[intPreferencesKey("x")] ?: 3,
                    warn = p[booleanPreferencesKey("warn")] ?: true,
                    y = p[intPreferencesKey("y")] ?: 10,
                    rotate = p[booleanPreferencesKey("rotate")] ?: false,
                    awake = p[booleanPreferencesKey("awake")] ?: true,
                    sound = p[booleanPreferencesKey("sound")] ?: false,
                    smooth = p[booleanPreferencesKey("smooth")] ?: true,
                    logging = p[booleanPreferencesKey("logging")] ?: true
                ).checked())
            } catch (_: IOException) {
                error.value = "Couldn’t read settings. Logging is off for this session."
                options.complete(Options(logging = false))
            }
            saved.value = db.all()
        }
        io.launch {
            File(noBackupFilesDir,"preparing").deleteRecursively()
            atlas.reload()
        }
    }

    // Current in-process options take precedence if the activity is recreated before disk sync.
    var latest: Options? = null
        private set

    fun store(o: Options) {
        latest = o
        updates.trySend {
            prefs.edit { p ->
                p[booleanPreferencesKey("caution")] = o.caution
                p[intPreferencesKey("x")] = o.x
                p[booleanPreferencesKey("warn")] = o.warn
                p[intPreferencesKey("y")] = o.y
                p[booleanPreferencesKey("rotate")] = o.rotate
                p[booleanPreferencesKey("awake")] = o.awake
                p[booleanPreferencesKey("sound")] = o.sound
                p[booleanPreferencesKey("smooth")] = o.smooth
                p[booleanPreferencesKey("logging")] = o.logging
            }
        }
    }

    fun upsert(t: Trip) {
        updates.trySend {
            db.save(t)
            saved.value = listOf(t) + saved.value.filterNot { it.id == t.id }
        }
    }

    fun delete(id: Long?) {
        updates.trySend {
            db.remove(id)
            saved.value = if (id == null) emptyList() else saved.value.filterNot { it.id == id }
        }
    }

    fun installFile(uri: Uri) {
        if (!atlas.working.compareAndSet(false, true)) return
        io.launch {
            try {
                val name = atlas.install(uri)
                atlas.notice.value = "Installed $name."
            } catch (_: Exception) {
                atlas.notice.value = "Couldn’t read this road pack. Choose a valid .swr file up to 500 MB."
            } finally { atlas.working.value = false }
        }
    }

    fun removeFile(region: Region) {
        if (!atlas.working.compareAndSet(false, true)) return
        io.launch {
            try { atlas.remove(region); atlas.notice.value = "Removed ${region.name}." }
            catch (_: Exception) { atlas.notice.value = "Couldn’t remove the road pack." }
            finally { atlas.working.value = false }
        }
    }
}

private class History(context: Context) : SQLiteOpenHelper(context, "trip_summaries.db", null, 1) {
    override fun onConfigure(db: SQLiteDatabase) {
        db.rawQuery("PRAGMA secure_delete=ON", null).use { it.moveToFirst() }
    }
    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE trips (id INTEGER PRIMARY KEY, started INTEGER NOT NULL, " +
            "duration INTEGER NOT NULL, miles REAL NOT NULL, top INTEGER NOT NULL)")
    }
    override fun onUpgrade(db: SQLiteDatabase, old: Int, new: Int) = Unit
    fun save(t: Trip) {
        val row = ContentValues().apply {
            put("id",t.id); put("started",t.started); put("duration",t.duration)
            put("miles",t.miles); put("top",t.topMph)
        }
        writableDatabase.replaceOrThrow("trips", null, row)
    }
    fun remove(id: Long?) {
        if (id == null) writableDatabase.delete("trips", null, null)
        else writableDatabase.delete("trips", "id=?", arrayOf(id.toString()))
    }
    fun all() = readableDatabase.rawQuery(
        "SELECT id,started,duration,miles,top FROM trips ORDER BY started DESC", null
    ).use { c ->
        buildList {
            while (c.moveToNext()) add(Trip(c.getLong(0), c.getLong(1), c.getLong(2), c.getDouble(3), c.getInt(4)))
        }
    }
}

class Atlas(private val context: Context) {
    private val dir = File(context.noBackupFilesDir, "maps").apply { mkdirs() }
    val regions = MutableStateFlow<List<Region>>(emptyList())
    val notice = MutableStateFlow<String?>(null)
    val working = MutableStateFlow(false)
    @Volatile private var maps = emptyList<Roads>()
    private val base by lazy {
        // Duplicate the descriptor to map the original APK using the absolute slice offset.
        context.assets.openFd("Utah.swr").use { fd ->
            ParcelFileDescriptor.AutoCloseInputStream(ParcelFileDescriptor.dup(fd.fileDescriptor)).use { stream ->
                Roads(stream.channel.map(FileChannel.MapMode.READ_ONLY, fd.startOffset, fd.length), true)
            }
        }
    }
    @Synchronized fun reload() {
        val all = mutableListOf<Roads>()
        dir.listFiles()?.filter { it.extension == "swr" }?.forEach {
            try { all += Roads.open(it) } catch (_: Exception) { notice.value = "A road pack could not be loaded." }
        }
        try { all += base } catch (_: Exception) { notice.value = "Built-in roads unavailable." }
        maps = all.sortedByDescending { it.region.date }.distinctBy { it.region.name.lowercase() }
        regions.value = maps.map { it.region }
    }
    fun limit(fix: Fix): Int? {
        if (fix.accuracy !in 0.0..25.0 || !fix.lat.isFinite() || !fix.lon.isFinite()) return null
        for (roads in maps) {
            val match = Match(fix.accuracy, fix.heading)
            // Ambiguity in a newer pack takes precedence over a limit from an older one.
            if (roads.visit(fix, match)) return match.result()
        }
        return null
    }
    private fun path(name: String) = File(dir, "map-" + name.lowercase() + ".swr")
    fun commit(temp: File, label: String) {
        val built = Roads.open(temp).region
        require(built.name == label && maps.none { it.region.name.equals(label,true) && it.region.date > built.date })
        Files.move(temp.toPath(), path(label).toPath(), StandardCopyOption.REPLACE_EXISTING,
            StandardCopyOption.ATOMIC_MOVE)
        reload()
    }
    fun install(uri: Uri): String {
        val temp = File.createTempFile("region-", ".partial", dir)
        try {
            val stream = requireNotNull(context.contentResolver.openInputStream(uri))
            stream.use { input ->
                temp.outputStream().buffered().use { out ->
                    val buffer = ByteArray(65536)
                    var length = 0L
                    while (true) {
                        val n = input.read(buffer)
                        if (n < 0) break
                        length += n
                        require(length <= 500_000_000)
                        out.write(buffer,0,n)
                    }
                }
            }
            val roads = Roads.open(temp)
            val label = roads.region.name
            require(maps.none { it.region.name.equals(label,true) && it.region.date > roads.region.date })
            roads.validateBlocks()
            commit(temp,label)
            return label
        } finally { temp.delete() }
    }
    fun remove(region: Region) {
        require(!region.builtin && path(region.name).delete())
        reload()
    }
}
