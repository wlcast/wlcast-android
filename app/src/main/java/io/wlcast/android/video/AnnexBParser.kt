package io.wlcast.android.video

import java.io.ByteArrayOutputStream

/**
 * Parsed H.264 Annex-B Access Unit suitable for feeding Android [android.media.MediaCodec].
 */
data class ParsedAccessUnit(
    val sps: ByteArray?,
    val pps: ByteArray?,
    val annexBFrame: ByteArray,
    val isKeyframe: Boolean,
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is ParsedAccessUnit) return false
        return sps.contentEquals(other.sps) &&
            pps.contentEquals(other.pps) &&
            annexBFrame.contentEquals(other.annexBFrame) &&
            isKeyframe == other.isKeyframe
    }

    override fun hashCode(): Int {
        var result = sps?.contentHashCode() ?: 0
        result = 31 * result + (pps?.contentHashCode() ?: 0)
        result = 31 * result + annexBFrame.contentHashCode()
        result = 31 * result + isKeyframe.hashCode()
        return result
    }
}

/**
 * Lightweight H.264 Annex-B byte-stream parser.
 * Splits 3-byte (`00 00 01`) and 4-byte (`00 00 00 01`) NAL units,
 * extracts SPS (type 7) and PPS (type 8), and detects IDR keyframes (type 5).
 */
object AnnexBParser {
    private val START_CODE_4 = byteArrayOf(0x00, 0x00, 0x00, 0x01)

    fun splitNalus(annexB: ByteArray): List<ByteArray> {
        val result = mutableListOf<ByteArray>()
        val n = annexB.size
        var i = 0
        var naluStart = -1

        while (i < n) {
            val scLen = startCodeLength(annexB, i)
            if (scLen > 0) {
                if (naluStart >= 0 && i > naluStart) {
                    result.add(annexB.copyOfRange(naluStart, i))
                }
                i += scLen
                naluStart = i
            } else {
                i++
            }
        }

        if (naluStart >= 0 && naluStart < n) {
            result.add(annexB.copyOfRange(naluStart, n))
        }
        return result
    }

    fun parseAccessUnit(annexB: ByteArray): ParsedAccessUnit {
        var sps: ByteArray? = null
        var pps: ByteArray? = null
        var isKeyframe = false
        val frameOut = ByteArrayOutputStream(annexB.size)

        for (nalu in splitNalus(annexB)) {
            if (nalu.isEmpty()) continue
            val naluType = nalu[0].toInt() and 0x1F
            when (naluType) {
                7 -> sps = nalu
                8 -> pps = nalu
                9 -> continue // AUD
                else -> {
                    if (naluType == 5) {
                        isKeyframe = true
                    }
                    frameOut.write(START_CODE_4)
                    frameOut.write(nalu)
                }
            }
        }

        return ParsedAccessUnit(
            sps = sps,
            pps = pps,
            annexBFrame = frameOut.toByteArray(),
            isKeyframe = isKeyframe,
        )
    }

    fun withStartCode(nalu: ByteArray): ByteArray {
        val out = ByteArray(START_CODE_4.size + nalu.size)
        START_CODE_4.copyInto(out, 0)
        nalu.copyInto(out, START_CODE_4.size)
        return out
    }

    private fun startCodeLength(data: ByteArray, index: Int): Int {
        val remaining = data.size - index
        if (remaining >= 4 &&
            data[index] == 0.toByte() &&
            data[index + 1] == 0.toByte() &&
            data[index + 2] == 0.toByte() &&
            data[index + 3] == 1.toByte()
        ) {
            return 4
        }
        if (remaining >= 3 &&
            data[index] == 0.toByte() &&
            data[index + 1] == 0.toByte() &&
            data[index + 2] == 1.toByte()
        ) {
            return 3
        }
        return 0
    }
}
