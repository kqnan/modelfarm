package com.example.modelfarm.monitor

import com.example.modelfarm.network.models.Device
import org.junit.Assert.*
import org.junit.Test

class MonitorTest {
    private fun device(push:String?, url:String?)=
        Device(1,1,"A",push,1,"",1,1,url,null,"","",null)

    @Test fun preferConvertedPushAndKeepQuery(){
        val urls=candidates(device("rtmp://example.org:1935/live/cam?vhost=test","https://example.org/live/cam.flv"))
        assertEquals(listOf("http://example.org:8080/live/cam.flv?vhost=test","https://example.org/live/cam.flv"),urls)
    }

    @Test fun skipCredentialsAndMissingPaths(){
        assertTrue(candidates(device(null,null)).isEmpty())
        assertTrue(candidates(device("rtmp://user:pass@example.org/a","not a url")).isEmpty())
    }

    @Test fun avoidDuplicateCandidates(){
        assertEquals(1,candidates(device("rtmp://example.org/live/test.flv","http://example.org:8080/live/test")).size)
    }

    @Test fun timestampAcrossFragmentedReads(){
        val clock=FlvClock()
        val metadata=byteArrayOf(18,0,0,6)+ByteArray(17)
        val firstKey=byteArrayOf(9,0,0,6,0,3,-24,0,0,0,0,23,1,0,0,32)
        val source=ByteArray(13)+metadata+firstKey
        source.indices.forEach{clock.feed(source,it,1)}
        assertEquals(1032L,clock.origin)
        clock.reset()
        assertEquals(-1L,clock.origin)
    }

    @Test fun skipAvcConfigAndHandleNegativeCompositionOffset(){
        val config=byteArrayOf(9,0,0,5,0,0,0,0,0,0,0,23,0)+ByteArray(7)
        val packet=byteArrayOf(9,0,0,5,0,0,64,1,0,0,0,23,1,-1,-1,-16)
        val source=ByteArray(13)+config+packet
        val clock=FlvClock()
        clock.feed(source,0,source.size)
        assertEquals(16777264L,clock.origin)
    }

    @Test fun rejectStaleAndPrematureBoxes(){
        assertTrue(validOffset(-300))
        assertTrue(validOffset(95))
        assertFalse(validOffset(96))
        assertFalse(validOffset(-301))
    }

    @Test fun ceilingAndWallDefaultsMatchWeb(){
        val cams=(1..5).map{device(null,null).copy(id=it)}
        assertEquals(listOf(95f,147.5f,200f,252.5f,305f),layoutPins(cams,22).map{it.x})
        assertEquals(330f,layoutPins(cams,21)[1].x)
        val custom=cams.first().copy(properties=mapOf("mapMount" to "ceiling","mapX" to 165,"mapY" to 135))
        assertEquals(Pin(165f,135f,true,0),layoutPins(listOf(custom),21).first())
    }

    @Test fun cameraAvailability(){
        assertNull(unavailable(1))
        assertTrue(unavailable(2)!!.contains("离线"))
        assertTrue(unavailable(3)!!.contains("故障"))
    }

    @Test fun layoutUsesStreamAndRejectsAmbiguousOrInvalidGrid(){
        val a=device(null,null).copy(siteId=21,streamId="chicken138")
        val b=a.copy(id=2,streamId="chicken142")
        val rows=listOf(listOf("138",".","."),listOf(".","37","."),listOf(".","142","."))
        fun marked(data:List<List<String>>)=b.copy(properties=mapOf("cameraGrid" to
            mapOf("siteId" to 21.0,"door" to "right","prefix" to "chicken","rows" to data)))
        val list=listOf(marked(rows),a)
        val g=resolveGrid(list,21)!!
        assertEquals("right",g.door)
        assertEquals(listOf("2","37","1"),g.points.map{it.number})
        assertNull(g.points[1].device)
        assertEquals(2,g.points.last().pin.edge)
        assertNull(resolveGrid(list,22))
        assertNull(resolveGrid(listOf(a,b),21))
        assertNull(resolveGrid(listOf(marked(rows+rows)),21))
        assertNull(resolveGrid(listOf(marked(rows+listOf(listOf(".")))),21))
        assertNull(resolveGrid(list+list,21))
    }
}
