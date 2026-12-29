package com.speeddaemon.app

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import java.io.File
import java.io.IOException
import java.net.URL
import javax.net.ssl.HttpsURLConnection
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow

data class Transfer(val label: String, val phase: String, val fraction: Float)

class Downloads(private val app: SpeedDaemon, private val scope: CoroutineScope) {
    val status = MutableStateFlow<Transfer?>(null)
    private var job: Job? = null
    private val root get() = File(app.noBackupFilesDir,"preparing")
    private val atlas get() = app.atlas

    private fun wifi(): Network {
        val cm = app.getSystemService(ConnectivityManager::class.java)!!
        val network = cm.activeNetwork
        val capabilities = cm.getNetworkCapabilities(network)
        if (network == null || capabilities == null ||
            !capabilities.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ||
            !capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED))
            throw IOException("Connect to unmetered Wi-Fi, then retry.")
        return network
    }

    fun stop() { job?.cancel() }

    fun start(states: List<StateMap>) {
        if (states.isEmpty() || !atlas.working.compareAndSet(false,true)) return
        atlas.notice.value = null
        job = scope.launch {
            var completed = 0
            var current = states.first()
            try {
                for ((i,s) in states.withIndex()) {
                    ensureActive()
                    current = s
                    val label = if (states.size == 1) s.name else "${i+1} of ${states.size} · ${s.name}"
                    status.value = Transfer(label, "Connecting", 0f)
                    val network = wifi()
                    val dir = root
                    dir.deleteRecursively()
                    require(dir.mkdirs())
                    if (dir.usableSpace < s.mb * 3L * 1_048_576 + 250_000_000L)
                        throw IOException("Not enough free space to prepare ${s.name}.")
                    val out = File(dir, "new.swr")
                    // Pin to this Wi-Fi connection. If it drops, never fall back to cellular.
                    val connection = network.openConnection(URL(s.url)) as HttpsURLConnection
                    connection.connectTimeout = 15_000
                    connection.readTimeout = 25_000
                    connection.setRequestProperty("User-Agent", "SpeedDaemon/1.0 (Android; offline state roads)")
                    connection.setRequestProperty("Accept-Encoding","identity")
                    connection.instanceFollowRedirects = true
                    try {
                        if (connection.responseCode != 200) throw IOException("Map server returned ${connection.responseCode}.")
                        val expected = connection.contentLengthLong
                        require(expected in 100_000L..3_000_000_000L)
                        var bytes = 0L
                        var nextReport = 0L
                        RoadWriter(dir).use { writer ->
                            val date = connection.inputStream.use { input ->
                                OsmReader(writer).read(input) { n ->
                                    ensureActive()
                                    bytes = n
                                    if (n >= nextReport) {
                                        nextReport = n + 1_048_576L
                                        status.value = Transfer(label,"Reading ${n/1_048_576} of ${expected/1_048_576} MB",.78f*n/expected)
                                    }
                                }
                            }
                            require(bytes == expected)
                            writer.finish(out,s.name,date) { part ->
                                ensureActive()
                                status.value = Transfer(label, "Preparing offline roads", .78f + part*.22f/160)
                            }
                        }
                        ensureActive()
                        atlas.commit(out,s.name)
                        completed++
                    } finally { connection.disconnect() }
                    dir.deleteRecursively()
                }
                atlas.notice.value = if (states.size == 1) "${current.name} is ready offline."
                    else "All 50 states and D.C. are ready offline."
            } catch (_: CancellationException) {
                atlas.notice.value = "Download stopped. Finished maps are saved."
            } catch (e: Exception) {
                val why = when {
                    e is IOException && e.message?.startsWith("Connect to") == true -> e.message
                    e is IOException && e.message?.startsWith("Not enough") == true -> e.message
                    else -> "Check Wi-Fi and storage, then retry."
                }
                atlas.notice.value = "${current.name} wasn’t installed. $why" +
                    if (completed > 0) " Finished maps are saved." else ""
            } finally {
                root.deleteRecursively()
                status.value = null
                atlas.working.value = false
            }
        }
    }
}
