package com.speeddaemon.app

import java.io.File
import java.nio.file.Files
import org.junit.Test
import org.junit.Assert.*
import org.junit.Assume.assumeTrue

class MapBuildTest {
    @Test fun convertRealExtract() {
        val source = System.getenv("TEST_PBF")?.let { File(it) }
        assumeTrue("Optional integration test requires TEST_PBF", source?.isFile == true)
        val dir = Files.createTempDirectory("state").toFile()
        try {
            val out = File(dir,"state.swr")
            val name = System.getenv("TEST_REGION") ?: "Utah"
            val writer = RoadWriter(dir)
            writer.use {
                source!!.inputStream().use { stream ->
                    val date = OsmReader(writer).read(stream) {}
                    writer.finish(out, name, date) {}
                }
            }
            val map = Roads.open(out)
            map.validateBlocks()
            assertEquals(name,map.region.name)
            assertTrue(out.length()>1000)
            if (name == "Utah") assertEquals(40, map.limit(Fix(40.544315,-111.88870,3.0,0,0,17.0,90.0)))
            System.getenv("TEST_OUTPUT")?.let { out.copyTo(File(it),overwrite=true) }
            println("Converted $name to ${out.length()} bytes.")
        } finally { dir.deleteRecursively() }
    }
}
