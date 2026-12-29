package com.speeddaemon.app

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import java.io.File
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[36],qualifiers="w412dp-h892dp-xxhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class DashboardTest {
    @get:Rule val screen = createAndroidComposeRule<MainActivity>()

    @Test fun renderBothOrientationsAndColors() {
        val paint = Gauge()
        for ((w,h) in listOf(1080 to 2340,2340 to 1080)) {
            for (mph in listOf(42,48,55,107)) {
                val bitmap = Bitmap.createBitmap(w,h,Bitmap.Config.ARGB_8888)
                val signal = Options().signal(mph,45)
                paint.draw(Canvas(bitmap),w.toFloat(),h.toFloat(),Reading(mph,45),signal)
                val expected = when(mph) { 42 -> Color.WHITE; 48 -> CAUTION_COLOR; else -> WARN_COLOR }
                var lower = 0; var upper = 0
                for (i in 0 until w step 5) for (j in 0 until h step 5) {
                    val c = bitmap.getPixel(i,j)
                    if (j<h*.55 && c==Color.WHITE) upper++
                    if (j>h*.56 && c==expected) lower++
                }
                assertTrue("Missing speed",upper > 800)
                assertTrue("Missing sign",lower > 350)
                assertEquals(Color.BLACK,bitmap.getPixel(0,h/2))
                System.getProperty("appScreens")?.let { dir ->
                    File(dir,"gauge-$w-$mph.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG,100,it) }
                }
                bitmap.recycle()
            }
        }
    }

    @Test fun settingsMapsAndTripControls() {
        screen.onNodeWithContentDescription("Settings").performClick()
        screen.onNodeWithText("Caution").assertExists()
        screen.onNodeWithContentDescription("Increase Caution").performClick()
        screen.onNodeWithText("+4").assertExists()
        screen.onNodeWithText("Switch view mode").performScrollTo().performClick()
        screen.onNodeWithText("Rotate with the phone.").assertExists()
        screen.onNodeWithText("Trip log").performScrollTo().performClick()
        screen.onNodeWithText("No trips saved").assertExists()
        screen.onNodeWithContentDescription("Back").performClick()
        screen.onNodeWithText("Offline maps").performScrollTo().performClick()
        screen.onNodeWithText("United States").assertExists()
        screen.onNodeWithText("Utah").assertExists()
        screen.onNodeWithText("Download all remaining",substring=true).performClick()
        screen.onNodeWithText("Cancel").performClick()
        screen.onNodeWithContentDescription("Back").performClick()
        screen.onNodeWithText("Done").performClick()
        screen.onNodeWithContentDescription("Settings").assertExists()
    }

    private fun capture(name: String) {
        val folder = System.getProperty("appScreens") ?: return
        screen.waitForIdle()
        screen.runOnIdle {
            val v = screen.activity.window.decorView
            if (v.width == 0 || v.height == 0) return@runOnIdle
            val b = Bitmap.createBitmap(v.width,v.height,Bitmap.Config.ARGB_8888)
            v.draw(Canvas(b))
            File(folder,"$name.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG,100,it) }
            b.recycle()
        }
    }

    @Test fun logAndDeleteStoredSummaries() {
        val app = screen.activity.application as SpeedDaemon
        app.upsert(Trip(10,1796668800000,720000,6.0,47))
        app.upsert(Trip(11,1796776800000,300000,2.0,35))
        screen.waitUntil(15000) { app.saved.value.size == 2 }
        screen.onNodeWithContentDescription("Settings").performClick()
        capture("options")
        screen.onNodeWithText("Trip log").performScrollTo().performClick()
        screen.onNodeWithText("6.00").assertExists()
        capture("history")
        screen.onAllNodesWithContentDescription("Delete trip")[0].performClick()
        screen.onNodeWithText("Cancel").performClick()
        screen.onNodeWithText("2.00").assertExists()
        screen.onAllNodesWithContentDescription("Delete trip")[0].performClick()
        screen.onNodeWithText("Delete").performClick()
        screen.waitUntil(15000) { app.saved.value.size == 1 }
        screen.onNodeWithText("2.00").assertDoesNotExist()
        screen.onNodeWithText("Clear all").performClick()
        screen.onAllNodesWithText("Clear all").onLast().performClick()
        screen.waitUntil(15000) { app.saved.value.isEmpty() }
        screen.onNodeWithText("No trips saved").assertExists()
        val db = screen.activity.openOrCreateDatabase("trip_summaries.db", 0, null)
        db.rawQuery("SELECT count(*) FROM trips",null).use {
            it.moveToFirst()
            assertEquals(0,it.getInt(0))
        }
        db.close()
    }

    @Test fun foregroundGpsAndStaleFix() {
        val app = screen.activity.application as SpeedDaemon
        org.robolectric.Shadows.shadowOf(app).grantPermissions(
            android.Manifest.permission.ACCESS_COARSE_LOCATION,
            android.Manifest.permission.ACCESS_FINE_LOCATION)
        val manager = app.getSystemService(android.location.LocationManager::class.java)!!
        org.robolectric.Shadows.shadowOf(manager).setProviderEnabled("gps",true)
        screen.activityRule.scenario.recreate()
        screen.waitUntil(10000) { app.atlas.regions.value.isNotEmpty() }
        screen.waitForIdle()
        screen.runOnIdle {
            screen.activity.onLocationChanged(android.location.Location("gps").apply {
                elapsedRealtimeNanos = android.os.SystemClock.elapsedRealtimeNanos()
                time = System.currentTimeMillis()
                latitude=40.544315
                longitude=-111.88870
                speed=(44 / MPH_PER_MPS).toFloat()
                accuracy=3f
                bearing=90f
            })
        }
        screen.waitUntil(5000) {
            screen.onAllNodesWithContentDescription("44 miles per hour. Speed limit 40. Caution.")
                .fetchSemanticsNodes().isNotEmpty()
        }
        capture("portrait")
        screen.mainClock.advanceTimeBy(5000)
        org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(5000))
        screen.onNodeWithContentDescription("Speed unavailable. Speed limit unavailable.").assertExists()
    }
}
