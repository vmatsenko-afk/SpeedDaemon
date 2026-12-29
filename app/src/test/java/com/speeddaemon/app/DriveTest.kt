package com.speeddaemon.app

import java.io.File
import java.nio.ByteBuffer
import org.junit.Assert.*
import org.junit.Test

class DriveTest {
    private fun fix(t:Long,mph:Double?=45.0) =
        Fix(40.544315,-111.88870,3.0,t,t,mph?.div(MPH_PER_MPS),90.0)

    @Test fun boundariesAndClearing() {
        val o = Options()
        assertEquals(Signal.NORMAL,o.signal(47,45))
        assertEquals(Signal.CAUTION,o.signal(48,45))
        assertEquals(Signal.CAUTION,o.signal(54,45))
        assertEquals(Signal.WARN,o.signal(55,45))
        assertEquals(Signal.NORMAL,o.signal(null,45))
        assertEquals(Signal.NORMAL,o.signal(78,null))
        assertEquals(Signal.NORMAL,o.signal(44,45))
    }
    @Test fun independentWarnings() {
        assertEquals(Signal.WARN,Options(caution=false).signal(55,45))
        assertEquals(Signal.NORMAL,Options(caution=false).signal(48,45))
        assertEquals(Signal.CAUTION,Options(warn=false).signal(55,45))
        assertEquals(Signal.NORMAL,Options(caution=false,warn=false).signal(58,45))
    }
    @Test fun orderAndRanges() {
        for (x in -3..22) for (y in -3..22) {
            val o = Options(x=x,y=y).checked()
            assertTrue(o.x in 1..5 && o.y in (o.x+1)..20)
        }
        assertEquals(6, Options(x=5,y=4).checked().y)
    }
    @Test fun velocityAndJitter() {
        val f = SpeedFilter()
        assertEquals(45,f.measure(fix(1000),true).first)
        assertEquals(0,f.measure(fix(2000,.9),true).first)
        assertNull(f.measure(fix(2500,null),true).first)
        assertEquals(71,f.measure(fix(3000,71.0),true).first)
        assertEquals(73,f.measure(fix(3500,73.0),false).first)
        f.reset()
        assertNull(f.measure(fix(4000,null),true).first)
        assertNull(f.measure(fix(5000,Double.NaN),true).first)
        assertEquals(42,f.measure(fix(10000,42.0),true).first)
    }
    @Test fun limitOfTone() {
        val gate = ToneGate()
        assertTrue(gate.enter(Signal.WARN,true,0))
        assertFalse(gate.enter(Signal.WARN,true,13000))
        assertFalse(gate.enter(Signal.NORMAL,true,14500))
        assertTrue(gate.enter(Signal.WARN,true,16000))
        gate.enter(Signal.NORMAL,true,17000)
        assertFalse(gate.enter(Signal.WARN,true,17500))
        assertFalse(ToneGate().enter(Signal.WARN,false,0))
    }
    @Test fun automaticLogDistanceAndFinish() {
        val events = mutableMapOf<Long,Trip>()
        val book = LogBook { events[it.id] = it }
        for (n in 0..60) book.sample(n*1000L,10000+n*1000L,60.0)
        val t = requireNotNull(book.active)
        assertEquals(1.0,t.miles,.000001)
        assertEquals(60.0,t.average,.000001)
        assertEquals(60,t.topMph)
        assertEquals(60000,t.duration)
        book.sample(61000,71000,0.0)
        book.tick(240999)
        assertNotNull(book.active)
        book.tick(241000)
        assertNull(book.active)
        assertEquals(1,events.size)
    }
    @Test fun ignoreSpikesAndDoNotRestoreDeletion() {
        var writes = 0
        val book = LogBook { writes++ }
        book.sample(0,1,17.0)
        book.sample(1000,1001,0.0)
        assertNull(book.active)
        for (n in 2..6) book.sample(n*1000L,n*1000L,40.0)
        assertNotNull(book.active)
        book.finish(false)
        book.finish()
        assertEquals(1,writes)
        assertNull(book.active)
    }
    @Test fun gpsGapDoesNotInventTravel() {
        val b = LogBook {}
        for (n in 0..4) b.sample(n*1000L,n*1000L,60.0)
        val distance = b.active!!.miles
        b.sample(40000,40000,60.0)
        assertEquals(distance,b.active!!.miles,0.0)
    }
    @Test fun opposingDirections() {
        fun match(heading: Double?) = Match(3.0,heading).apply {
            consider(-20.0,0.0,20.0,0.0,40,35)
        }.result()
        assertEquals(40,match(90.0))
        assertEquals(35,match(270.0))
        assertNull(match(null))
        assertNull(match(0.0))
    }
    @Test fun intersectionAndFrontageRoad() {
        val crossing = Match(4.0,0.0)
        crossing.consider(-50.0,0.0,50.0,0.0,25,25)
        crossing.consider(2.0,-50.0,2.0,50.0,70,70)
        assertEquals(70,crossing.result())
        val close = Match(8.0,0.0)
        close.consider(-3.0,-50.0,-3.0,50.0,25,25)
        close.consider(4.0,-50.0,4.0,50.0,70,70)
        assertNull(close.result())
        val unnamed = Match(4.0,90.0)
        unnamed.consider(-50.0,8.0,50.0,8.0,65,65)
        unnamed.consider(-50.0,1.0,50.0,1.0,0,0)
        assertNull(unnamed.result())
    }
    @Test fun bundledRoadAndUnknown() {
        val map = Roads.open(File("src/main/assets/Utah.swr"))
        assertEquals("Utah",map.region.name)
        assertEquals(40,map.limit(fix(100)))
        assertNull(map.limit(fix(200).copy(accuracy=44.0)))
        assertNull(map.limit(fix(300).copy(lat=0.0,lon=0.0)))
    }
    @Test(expected=IllegalArgumentException::class)
    fun corruptPackRejected() { Roads(ByteBuffer.wrap(ByteArray(512))) }
    @Test fun supportedStates() {
        assertEquals(51,usa.map { it.slug }.toSet().size)
        assertTrue(usa.all { it.url.startsWith("https://download.geofabrik.de/north-america/us/") })
        assertTrue(usa.map { it.name }.containsAll(listOf("Alaska","Hawaii","District of Columbia","Utah")))
    }
    @Test fun osmUnits() {
        assertEquals(25,RoadTags.speed("25 mph"))
        assertEquals(50,RoadTags.speed("80"))
        assertEquals(0,RoadTags.speed("signals"))
        assertEquals(0,RoadTags.speed("40;55"))
        assertEquals(0,RoadTags.speed(null))
    }
}
