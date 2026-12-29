package com.speeddaemon.app

import android.graphics.Canvas as Drawing
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Typeface
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.min

internal const val CAUTION_COLOR = 0xFFFFD334.toInt()
internal const val WARN_COLOR = 0xFFFF4845.toInt()

/** Position the visible ink, including the digit 1 and the unknown-value dashes. */
internal class Gauge {
    private val speedFace = Typeface.create("sans-serif", Typeface.BOLD)
    private val condensed = Typeface.create("sans-serif-condensed", Typeface.BOLD)
    private val ink = Paint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG)
    private val bounds = Rect()
    private val sign = RectF()
    private val white = android.graphics.Color.WHITE
    private val black = android.graphics.Color.BLACK

    private fun text(canvas: Drawing, label: String, face: Typeface, color: Int,
                     x: Float, y: Float, width: Float, height: Float, tracking: Float = 0f) {
        ink.style = Paint.Style.FILL
        ink.color = color
        ink.typeface = face
        ink.letterSpacing = tracking
        ink.textSize = 256f
        ink.getTextBounds("8",0,1,bounds)
        val digitHeight = bounds.height().coerceAtLeast(1)
        ink.getTextBounds(label,0,label.length,bounds)
        ink.textSize = 256f * min(height / digitHeight, width / bounds.width().coerceAtLeast(1))
        ink.getTextBounds(label,0,label.length,bounds)
        canvas.drawText(label,x-bounds.exactCenterX(),y-bounds.exactCenterY(),ink)
    }

    fun draw(canvas: Drawing, w: Float, h: Float, reading: Reading, signal: Signal) {
        if (w <= 1 || h <= 1) return
        canvas.drawColor(black)
        val wide = w > h
        val x = w*.5f
        val speedH = if (wide) h*.40f else min(h*.322f,w*.556f)
        val speedY = if (wide) h*.251f else h*.303f
        val unitH = if (wide) h*.047f else min(h*.032f,w*.065f)
        val unitY = speedY + speedH/2 + unitH * (if (wide) 1.21f else 1.7f)
        val signH = if (wide) h*.322f else min(h*.27f,w*.558f)
        val signW = signH*.806f
        val centerY = if (wide) h*.764f else h*.736f
        val top = centerY-signH/2
        text(canvas, reading.speed?.toString() ?: "– –", speedFace,white,x,speedY,
            w*(if (wide) .73f else .895f), speedH, -.036f)
        text(canvas,"MPH",speedFace,0xFFB3BEC8.toInt(),x,unitY,w*.40f,unitH, .16f)
        ink.style = Paint.Style.FILL
        ink.color = when (signal) {
            Signal.NORMAL -> white
            Signal.CAUTION -> CAUTION_COLOR
            Signal.WARN -> WARN_COLOR
        }
        sign.set(x-signW/2,top,x+signW/2,top+signH)
        canvas.drawRoundRect(sign,signH*.055f,signH*.055f,ink)
        ink.color = black
        ink.style = Paint.Style.STROKE
        ink.strokeWidth = signH*.019f
        sign.inset(signH*.036f,signH*.036f)
        canvas.drawRoundRect(sign,signH*.029f,signH*.029f,ink)
        text(canvas,"SPEED",condensed,black,x,top+.173f*signH,signW*.77f,signH*.124f,.011f)
        text(canvas,"LIMIT",condensed,black,x,top+.330f*signH,signW*.77f,signH*.124f,.045f)
        text(canvas,reading.limit?.toString() ?: "– –",condensed,black,x,top+.674f*signH,
            signW*.80f,signH*.429f,-.015f)
    }
}

@Composable
fun Dashboard(r: Reading, options: Options, status: PositionStatus, settings: () -> Unit, resolve: () -> Unit) {
    val gauge = remember { Gauge() }
    val signal = options.signal(r.speed,r.limit)
    val description = (r.speed?.let { "$it miles per hour" } ?: "Speed unavailable") +
        (r.limit?.let { ". Speed limit $it." } ?: ". Speed limit unavailable.") +
        when (signal) { Signal.CAUTION -> " Caution."; Signal.WARN -> " Warning."; else -> "" }
    Box(Modifier.fillMaxSize().background(Color.Black).displayCutoutPadding()) {
        Canvas(Modifier.fillMaxSize().semantics { contentDescription = description }) {
            gauge.draw(drawContext.canvas.nativeCanvas,size.width,size.height,r,signal)
        }
        IconButton(settings, Modifier.align(Alignment.TopEnd).padding(8.dp).size(52.dp)) {
            Icon(Icons.Default.Settings,"Settings",Modifier.size(25.dp),tint = Color(0xFFA0AAB3))
        }
        if (status != PositionStatus.READY) {
            val message = when (status) {
                PositionStatus.WAIT -> "Waiting for GPS…"
                PositionStatus.WEAK -> "Waiting for a reliable GPS signal"
                PositionStatus.NO_PERMISSION -> "Allow precise location"
                PositionStatus.GPS_OFF -> "Turn on location"
                PositionStatus.READY -> ""
            }
            val actionable = status == PositionStatus.NO_PERMISSION || status == PositionStatus.GPS_OFF
            val wide = androidx.compose.ui.platform.LocalConfiguration.current.orientation ==
                android.content.res.Configuration.ORIENTATION_LANDSCAPE
            val mod = Modifier.align(if (wide) Alignment.BottomStart else Alignment.BottomCenter)
                .padding(horizontal = 12.dp,vertical = if (wide) 6.dp else 14.dp)
                .then(if (wide) Modifier.fillMaxWidth(.34f) else Modifier)
            if (actionable) TextButton(resolve,mod) { Text(message,fontSize=15.sp) }
            else Text(message,mod,color = Muted,fontSize = 14.sp)
        }
    }
}
