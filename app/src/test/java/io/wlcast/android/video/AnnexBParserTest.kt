package io.wlcast.android.video

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AnnexBParserTest {
    @Test
    fun splitsThreeAndFourByteStartCodes() {
        val stream = byteArrayOf(
            0x00, 0x00, 0x00, 0x01, 0x67, 0x42, 0x00, 0x1E, // SPS (type 7)
            0x00, 0x00, 0x01, 0x68, 0xCE.toByte(), 0x3C, // PPS (type 8)
            0x00, 0x00, 0x00, 0x01, 0x65, 0x88.toByte(), 0x84.toByte(), // IDR (type 5)
        )

        val nalus = AnnexBParser.splitNalus(stream)
        assertEquals(3, nalus.size)
        assertArrayEquals(byteArrayOf(0x67, 0x42, 0x00, 0x1E), nalus[0])
        assertArrayEquals(byteArrayOf(0x68, 0xCE.toByte(), 0x3C), nalus[1])
        assertArrayEquals(byteArrayOf(0x65, 0x88.toByte(), 0x84.toByte()), nalus[2])
    }

    @Test
    fun parsesKeyframeAndExtractsSpsPps() {
        val stream = byteArrayOf(
            0x00, 0x00, 0x00, 0x01, 0x67, 0x64, 0x00, 0x28,
            0x00, 0x00, 0x00, 0x01, 0x68, 0xEE.toByte(), 0x3C, 0x80.toByte(),
            0x00, 0x00, 0x01, 0x09, 0x10, // AUD (skipped)
            0x00, 0x00, 0x01, 0x65, 0xAA.toByte(), 0xBB.toByte(),
        )

        val unit = AnnexBParser.parseAccessUnit(stream)
        assertNotNull(unit.sps)
        assertNotNull(unit.pps)
        assertTrue(unit.isKeyframe)
        assertArrayEquals(
            byteArrayOf(0x00, 0x00, 0x00, 0x01, 0x65, 0xAA.toByte(), 0xBB.toByte()),
            unit.annexBFrame,
        )
    }

    @Test
    fun parsesNonKeyframeWithoutParameterSets() {
        val stream = byteArrayOf(
            0x00, 0x00, 0x00, 0x01, 0x41, 0x9A.toByte(), 0x22, // non-IDR slice (type 1)
        )

        val unit = AnnexBParser.parseAccessUnit(stream)
        assertNull(unit.sps)
        assertNull(unit.pps)
        assertFalse(unit.isKeyframe)
        assertArrayEquals(stream, unit.annexBFrame)
    }

    @Test
    fun handlesEmptyInputSafely() {
        val unit = AnnexBParser.parseAccessUnit(byteArrayOf())
        assertNull(unit.sps)
        assertNull(unit.pps)
        assertFalse(unit.isKeyframe)
        assertEquals(0, unit.annexBFrame.size)
    }
}
