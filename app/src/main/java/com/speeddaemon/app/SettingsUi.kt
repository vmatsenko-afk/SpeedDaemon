package com.speeddaemon.app

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

internal val Accent = Color(0xFF7CE8D1)
internal val Muted = Color(0xFFACB7BF)
internal val Panel = Color(0xFF171C22)
internal val Bg = Color(0xFF090C10)
internal val Danger = Color(0xFFFF8983)
internal val Hairline = Color(0xFF2D353D)
internal val PanelShape = RoundedCornerShape(20.dp)
private val Palette = darkColorScheme(
    primary=Accent,onPrimary=Color(0xFF002E25),secondary=Accent,background=Bg,
    onBackground=Color.White,surface=Panel,onSurface=Color.White,outline=Muted,
    onSurfaceVariant=Muted, error=Danger
)

@Composable fun SpeedTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme=Palette) {
        CompositionLocalProvider(LocalContentColor provides Color.White,content=content)
    }
}

@Composable internal fun Screen(title: String, back: () -> Unit, action: @Composable () -> Unit = {},
                              body: @Composable ColumnScope.() -> Unit) {
    Box(Modifier.fillMaxSize().background(Bg).safeDrawingPadding(),contentAlignment=Alignment.TopCenter) {
        Column(Modifier.widthIn(max=720.dp).fillMaxSize().padding(horizontal=16.dp)) {
            Row(Modifier.fillMaxWidth().heightIn(min=64.dp),verticalAlignment=Alignment.CenterVertically) {
                IconButton(back) { Icon(Icons.AutoMirrored.Filled.ArrowBack,"Back",tint=Accent) }
                Text(title,Modifier.weight(1f),fontSize=25.sp,fontWeight=FontWeight.Bold,letterSpacing=(-.7).sp)
                action()
            }
            body()
        }
    }
}

@Composable internal fun Section(text: String) {
    Text(text.uppercase(),Modifier.padding(start=6.dp,top=18.dp,bottom=9.dp),
        color=Muted,fontSize=12.sp,fontWeight=FontWeight.Bold,letterSpacing=1.5.sp)
}
@Composable internal fun FinePrint(text: String, modifier: Modifier = Modifier) {
    Text(text,modifier,color=Muted,fontSize=14.sp,lineHeight=20.sp)
}
@Composable internal fun Group(content: @Composable ColumnScope.() -> Unit) {
    Column(Modifier.fillMaxWidth().clip(PanelShape).background(Panel),content=content)
}
@Composable internal fun Rule() { HorizontalDivider(Modifier.padding(horizontal=16.dp),color=Hairline) }

@Composable internal fun Toggle(label: String, checked: Boolean, detail: String = "",
                                change: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().toggleable(checked,role=Role.Checkbox,onValueChange=change)
        .heightIn(min=58.dp).padding(horizontal=17.dp,vertical=12.dp),verticalAlignment=Alignment.CenterVertically) {
        Column(Modifier.weight(1f).padding(end=12.dp)) {
            Text(label,fontSize=17.sp,fontWeight=FontWeight.Medium)
            if (detail.isNotBlank()) FinePrint(detail)
        }
        Checkbox(checked,null)
    }
}
@Composable private fun More(label:String,detail:String="",onClick:()->Unit) {
    Row(Modifier.fillMaxWidth().clickable(onClick=onClick).heightIn(min=58.dp)
        .padding(horizontal=17.dp,vertical=12.dp),verticalAlignment=Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(label,fontWeight=FontWeight.Medium,fontSize=17.sp)
            if (detail.isNotEmpty()) FinePrint(detail)
        }
        Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight,null,tint=Muted)
    }
}

@Composable private fun Threshold(label: String, color: Color, enabled: Boolean, value: Int,
                                  min: Int, max: Int, toggle: (Boolean) -> Unit, change: (Int) -> Unit) {
    Row(Modifier.fillMaxWidth().padding(horizontal=6.dp,vertical=10.dp),
        verticalAlignment=Alignment.CenterVertically) {
        Row(Modifier.weight(1f).toggleable(enabled,role=Role.Checkbox,onValueChange=toggle)
            .heightIn(min=52.dp).padding(start=11.dp),verticalAlignment=Alignment.CenterVertically) {
            Checkbox(enabled,null,colors=CheckboxDefaults.colors(checkedColor=color,checkmarkColor=Bg))
            Spacer(Modifier.width(12.dp))
            Column {
                Text(label,fontWeight=FontWeight.SemiBold,fontSize=17.sp,
                    color=if(enabled) Color.White else Muted)
                Text("$min–$max MPH",color=Muted,fontSize=12.sp)
            }
        }
        Row(Modifier.clip(RoundedCornerShape(16.dp)).background(Bg),
            verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.Center) {
            IconButton({ change(value-1) },enabled=enabled && value>min) {
                Icon(Icons.Default.KeyboardArrowDown,"Decrease $label")
            }
            Text("+$value",Modifier.widthIn(min=38.dp),fontWeight=FontWeight.Bold,fontSize=20.sp,
                color=if (enabled) color else Muted,textAlign=androidx.compose.ui.text.style.TextAlign.Center)
            IconButton({ change(value+1) },enabled=enabled && value<max) {
                Icon(Icons.Default.KeyboardArrowUp,"Increase $label")
            }
        }
        Spacer(Modifier.width(5.dp))
    }
}

@Composable fun OptionsPage(o:Options, save:(Options)->Unit, trips:()->Unit, maps:()->Unit, back:()->Unit) {
    Screen("Settings",back,action={ TextButton(back) { Text("Done") } }) {
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
            Section("MPH over the limit")
            Group {
                Threshold("Caution",Color(CAUTION_COLOR),o.caution,o.x,1,5,
                    { save(o.copy(caution=it)) },{ save(o.copy(x=it).checked()) })
                Rule()
                Threshold("Warn",Color(WARN_COLOR),o.warn,o.y,o.x+1,20,
                    { save(o.copy(warn=it)) },{ save(o.copy(y=it)) })
                Rule()
                Toggle("Audible warning",o.sound,"One beep when the sign turns red.") { save(o.copy(sound=it)) }
            }
            Section("Display")
            Group {
                Toggle("Switch view mode",o.rotate,if(o.rotate) "Rotate with the phone." else "Locked in portrait.") {
                    save(o.copy(rotate=it))
                }
                Rule()
                Toggle("Keep screen on",o.awake) { save(o.copy(awake=it)) }
                Rule()
                Toggle("Smooth GPS speed",o.smooth) { save(o.copy(smooth=it)) }
            }
            Section("Trips and maps")
            Group {
                More("Trip log", if (o.logging) "Automatic logging on" else "Logging off", trips)
                Rule()
                More("Offline maps","U.S. speed limits", maps)
            }
            FinePrint("Settings save automatically. A dash means there’s no reliable reading. Always follow posted signs.",
                Modifier.padding(start=6.dp,top=18.dp,bottom=12.dp,end=6.dp))
            Text("SpeedDaemon   /   1.0.0",color=Muted,fontSize=12.sp,modifier=Modifier.padding(start=6.dp,bottom=26.dp))
        }
    }
}

private val tripDate = DateTimeFormatter.ofPattern("MMM d, yyyy  ·  h:mm a", Locale.US)
private fun Trip.label() = tripDate.format(Instant.ofEpochMilli(started).atZone(ZoneId.systemDefault()))
private fun Double.one() = String.format(Locale.US,"%.1f",this)
private fun Long.elapsed(): String {
    val s = this / 1000
    return if (s >= 3600) String.format(Locale.US,"%d:%02d:%02d",s/3600,s/60%60,s%60)
        else String.format(Locale.US,"%d:%02d",s/60,s%60)
}
@Composable private fun Stat(label:String,value:String) {
    Column {
        Text(value, fontSize=18.sp,fontWeight=FontWeight.SemiBold)
        Text(label,color=Muted,fontSize=12.sp)
    }
}
@Composable private fun TripCard(trip: Trip, active: Boolean, discard:()->Unit, finish:()->Unit) {
    Group {
        Row(Modifier.fillMaxWidth().padding(start=16.dp,end=3.dp,top=4.dp),verticalAlignment=Alignment.CenterVertically) {
            Text(trip.label(),Modifier.weight(1f),color=if(active) Accent else Color.White,fontWeight=FontWeight.Medium,fontSize=15.sp)
            IconButton(discard) { Icon(Icons.Default.Delete,"Delete trip",tint=Muted,modifier=Modifier.size(20.dp)) }
        }
        Row(Modifier.fillMaxWidth().padding(start=16.dp,end=16.dp,top=6.dp,bottom=16.dp),
            horizontalArrangement=Arrangement.SpaceBetween) {
            Stat("Miles",String.format(Locale.US,"%.2f",trip.miles))
            Stat("Time",trip.duration.elapsed())
            Stat("Avg MPH",trip.average.one())
            Stat("Top MPH",trip.topMph.toString())
        }
        if (active) {
            Rule()
            Row(Modifier.fillMaxWidth().padding(horizontal=16.dp),verticalAlignment=Alignment.CenterVertically) {
                Text("In progress",color=Accent,fontSize=14.sp,modifier=Modifier.weight(1f))
                TextButton(finish) { Text("Finish trip") }
            }
        }
    }
}

@Composable internal fun Confirm(title:String,detail:String,action:String,danger:Boolean=true,
                                 cancel:()->Unit,confirm:()->Unit) {
    AlertDialog(onDismissRequest=cancel, title={ Text(title) }, text={ Text(detail) },
        confirmButton={ TextButton(confirm) { Text(action,color=if (danger) Danger else Accent) } },
        dismissButton={ TextButton(cancel) { Text("Cancel") } })
}

@Composable fun TripPage(saved:List<Trip>, active:Trip?, logging:Boolean, toggle:(Boolean)->Unit,
                         delete:(Long?)->Unit, finish:()->Unit, back:()->Unit) {
    var target by remember { mutableStateOf<Trip?>(null) }
    var clear by remember { mutableStateOf(false) }
    val past = remember(saved,active?.id) { saved.filterNot { it.id == active?.id } }
    val any = active != null || past.isNotEmpty()
    Screen("Trip log",back,action={
        if (any) TextButton({ clear=true }) { Text("Clear all",color=Danger) }
    }) {
        LazyColumn(Modifier.fillMaxSize(),verticalArrangement=Arrangement.spacedBy(12.dp),
            contentPadding=PaddingValues(top=8.dp,bottom=24.dp)) {
            item {
                Group {
                    Toggle("Log trips automatically",logging,
                        "Save summaries on this phone. No route history.") { toggle(it) }
                }
            }
            if (!any) item {
                Spacer(Modifier.height(42.dp))
                Text("No trips saved",fontSize=23.sp,fontWeight=FontWeight.Bold)
                FinePrint(if (logging) "Leave SpeedDaemon open while driving. A trip starts after 3 seconds at 5 MPH or more and ends after 3 minutes stopped or when you leave the app." else
                    "Turn on automatic logging to save your next trip.", Modifier.padding(top=10.dp))
            }
            if (active != null) item(key=active.id) {
                TripCard(active,true,{ target=active },finish)
            }
            items(past,key={ it.id }) { trip -> TripCard(trip,false,{ target=trip },finish) }
            if (any) item { FinePrint("Distance and speed are GPS estimates. Trips finish after 3 minutes stopped or when you leave the app.") }
        }
    }
    if (clear || target != null) {
        val stop = active != null && (clear || target?.id == active.id)
        Confirm(if (clear) "Clear all trips?" else "Delete trip?",
            (if (clear) "All saved trip summaries will be removed." else "Remove the trip from ${target?.label()}?") +
                (if (stop) " This includes the current recording. New movement can start another trip." else "") +
                " This can’t be undone.",
            if (clear) "Clear all" else "Delete",cancel={ clear=false;target=null }) {
            delete(if (clear) null else target?.id)
            clear=false; target=null
        }
    }
}
