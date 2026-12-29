package com.speeddaemon.app

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.util.Locale

private fun Int.sizeLabel(): String =
    if (this > 1023) String.format(Locale.US,"%.1f GB",this/1024.0) else "$this MB"

@Composable fun MapsPage(
    regions:List<Region>, busy:Boolean, notice:String?, progress:Transfer?,
    download:(List<StateMap>)->Unit, stop:()->Unit, choose:()->Unit, remove:(Region)->Unit, back:()->Unit
) {
    var pending by remember { mutableStateOf<List<StateMap>>(emptyList()) }
    var removing by remember { mutableStateOf<Region?>(null) }
    val installed = regions.associateBy { it.name }
    val missing = usa.filter { it.name !in installed }
    val estimates = missing.sumOf { it.mb }.sizeLabel()
    Screen("Offline maps",back) {
        if (progress != null) {
            Group {
                Row(Modifier.padding(horizontal=16.dp,vertical=8.dp),verticalAlignment=Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(progress.label,color=Accent,fontWeight=FontWeight.SemiBold)
                        FinePrint(progress.phase)
                    }
                    TextButton(stop) { Text("Stop",color=Danger) }
                }
                LinearProgressIndicator(progress={ progress.fraction.coerceIn(0f,1f) },
                    modifier=Modifier.fillMaxWidth(),color=Accent)
            }
        }
        LazyColumn(Modifier.fillMaxSize(),contentPadding=PaddingValues(top=8.dp,bottom=28.dp)) {
            item {
                if (notice != null && !busy) Text(notice,Modifier.padding(6.dp,8.dp),color=Accent)
                Group {
                    Column(Modifier.padding(16.dp)) {
                        Text("United States",fontSize=22.sp,fontWeight=FontWeight.Bold)
                        FinePrint(if (missing.isEmpty()) "50 states and Washington, D.C. installed" else
                            "${usa.size-missing.size} of 51 areas installed  ·  Unmetered Wi-Fi only",Modifier.padding(vertical=6.dp))
                        if (missing.isNotEmpty()) {
                            Button({ pending=missing },Modifier.fillMaxWidth().padding(top=6.dp),
                                enabled=!busy && regions.isNotEmpty()) { Text("Download all remaining  ·  ~$estimates") }
                        }
                        FinePrint("Keep the app open while maps download. Each finished area works offline. Download sizes are estimates.", Modifier.padding(top=8.dp))
                    }
                }
                Section("Installed")
            }
            items(regions.sortedBy { it.name },key={ "installed-"+it.name }) { region ->
                val state = usa.find { it.name == region.name }
                Row(Modifier.fillMaxWidth().padding(top=6.dp,bottom=6.dp,start=6.dp),verticalAlignment=Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(region.name,fontWeight=FontWeight.SemiBold)
                        FinePrint(region.version + if(region.builtin) "  ·  Included" else "")
                    }
                    if (state != null) TextButton({ pending=listOf(state) },enabled=!busy) { Text("Refresh") }
                    if (!region.builtin) TextButton({ removing=region },enabled=!busy) { Text("Remove",color=Danger) }
                }
                HorizontalDivider(color=Hairline)
            }
            item {
                TextButton(choose,enabled=!busy) { Text("Import a .swr road file") }
                FinePrint("© OpenStreetMap contributors • ODbL 1.0\nExtracts from Geofabrik. Speed limits can be missing or out of date. Check posted and temporary signs.",
                    Modifier.padding(6.dp))
                FinePrint("openstreetmap.org/copyright",Modifier.padding(horizontal=6.dp))
                if (missing.isNotEmpty()) Section("Available on Wi-Fi")
            }
            items(missing,key={ it.slug }) { state ->
                Row(Modifier.fillMaxWidth().padding(start=6.dp).heightIn(min=54.dp),verticalAlignment=Alignment.CenterVertically) {
                    Text(state.name,Modifier.weight(1f))
                    TextButton({ pending=listOf(state) },enabled=!busy) { Text("Get  ·  ${state.mb.sizeLabel()}") }
                }
                HorizontalDivider(color=Hairline)
            }
        }
    }
    if (pending.isNotEmpty()) {
        val all = pending.size > 1
        val size = pending.sumOf { it.mb }.sizeLabel()
        Confirm(if(all) "Download U.S. roads?" else "Download ${pending.first().name}?",
            "About $size of data over unmetered Wi-Fi. " +
                (if(all) "This may take hours. Allow 6 GB of free space and connect power. " else
                    "Allow ${(pending.first().mb*3+250).sizeLabel()} of free space for processing. ") +
                "Keep the app open. Leaving stops the current download. Finished maps stay on your phone. Geofabrik receives the requested state and your IP address. No GPS fixes are sent.",
            "Download",danger=false,cancel={ pending=emptyList() }) {
            download(pending)
            pending=emptyList()
        }
    }
    removing?.let { item ->
        Confirm("Remove ${item.name}?",if(item.name=="Utah") "The included Utah map will be restored."
            else "Speed limits from this pack will be unavailable until you download it again.",
            "Remove",cancel={ removing=null }) {
            remove(item)
            removing=null
        }
    }
}
