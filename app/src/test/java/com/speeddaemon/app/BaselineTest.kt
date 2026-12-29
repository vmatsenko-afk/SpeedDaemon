package com.speeddaemon.app
import org.junit.Test
import org.junit.Assert.*
class BaselineTest {
    @Test fun warnings() {
        assertEquals(Signal.WARN, Options().signal(55,45))
    }
}
