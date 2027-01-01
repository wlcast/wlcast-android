package io.wlcast.android.video

import android.graphics.Bitmap
import android.media.Image
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import uniffi.wlcast_ffi.FfiLayoutSnapshot
import java.nio.ByteBuffer
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.max
import kotlin.math.min

/**
 * Hardware-accelerated H.264 Annex-B decoder backed by Android [MediaCodec].
 * Decodes incoming atlas frames into YUV_420_888 [Image]s and crops each
 * [uniffi.wlcast_ffi.FfiAtlasSlot] directly into an ARGB_8888 [Bitmap] keyed by `winId`.
 */
class MediaCodecAtlasDecoder {
    private val executor = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "wlcast-mediacodec-decoder").apply { isDaemon = true }
    }
    private val released = AtomicBoolean(false)

    private var codec: MediaCodec? = null
    private var currentSps: ByteArray? = null
    private var currentPps: ByteArray? = null
    private var configuredWidth = 1920
    private var configuredHeight = 1080
    private var frameIndex = 0L

    fun decode(
        annexB: ByteArray,
        layout: FfiLayoutSnapshot?,
        onWindows: (Map<UInt, Bitmap>) -> Unit,
        onNeedsKeyframe: () -> Unit,
    ) {
        if (released.get()) return
        executor.execute {
            if (released.get()) return@execute
            try {
                decodeOnWorker(annexB, layout, onWindows, onNeedsKeyframe)
            } catch (_: Throwable) {
                resetCodec()
                onNeedsKeyframe()
            }
        }
    }

    fun release() {
        if (!released.compareAndSet(false, true)) return
        executor.execute {
            resetCodec()
            currentSps = null
            currentPps = null
        }
        executor.shutdown()
    }

    private fun decodeOnWorker(
        annexB: ByteArray,
        layout: FfiLayoutSnapshot?,
        onWindows: (Map<UInt, Bitmap>) -> Unit,
        onNeedsKeyframe: () -> Unit,
    ) {
        val unit = AnnexBParser.parseAccessUnit(annexB)
        var paramsChanged = false

        if (unit.sps != null && !unit.sps.contentEquals(currentSps)) {
            currentSps = unit.sps
            paramsChanged = true
        }
        if (unit.pps != null && !unit.pps.contentEquals(currentPps)) {
            currentPps = unit.pps
            paramsChanged = true
        }

        val targetW = max(layout?.atlasW?.toInt() ?: configuredWidth, 64)
        val targetH = max(layout?.atlasH?.toInt() ?: configuredHeight, 64)
        if (targetW != configuredWidth || targetH != configuredHeight) {
            configuredWidth = targetW
            configuredHeight = targetH
            paramsChanged = true
        }

        if (paramsChanged || codec == null) {
            if (!rebuildCodecIfReady()) {
                onNeedsKeyframe()
                return
            }
        }

        val activeCodec = codec ?: return
        if (unit.annexBFrame.isEmpty()) return

        val inputIndex = activeCodec.dequeueInputBuffer(10_000L)
        if (inputIndex >= 0) {
            val inputBuffer = activeCodec.getInputBuffer(inputIndex)
            if (inputBuffer != null) {
                inputBuffer.clear()
                inputBuffer.put(unit.annexBFrame)
                val ptsUs = (frameIndex++) * 16_666L
                val flags = if (unit.isKeyframe) MediaCodec.BUFFER_FLAG_KEY_FRAME else 0
                activeCodec.queueInputBuffer(inputIndex, 0, unit.annexBFrame.size, ptsUs, flags)
            }
        }

        val bufferInfo = MediaCodec.BufferInfo()
        while (true) {
            val outputIndex = activeCodec.dequeueOutputBuffer(bufferInfo, 5_000L)
            if (outputIndex >= 0) {
                val image = activeCodec.getOutputImage(outputIndex)
                val cropped = if (image != null) {
                    try {
                        cropSlotsToBitmaps(image, layout)
                    } finally {
                        image.close()
                    }
                } else {
                    emptyMap()
                }
                activeCodec.releaseOutputBuffer(outputIndex, false)
                if (cropped.isNotEmpty()) {
                    onWindows(cropped)
                }
            } else if (outputIndex == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                continue
            } else {
                break
            }
        }
    }

    private fun rebuildCodecIfReady(): Boolean {
        val sps = currentSps ?: return false
        val pps = currentPps ?: return false
        resetCodec()

        val format = MediaFormat.createVideoFormat(
            MediaFormat.MIMETYPE_VIDEO_AVC,
            configuredWidth,
            configuredHeight,
        )
        format.setByteBuffer("csd-0", ByteBuffer.wrap(AnnexBParser.withStartCode(sps)))
        format.setByteBuffer("csd-1", ByteBuffer.wrap(AnnexBParser.withStartCode(pps)))
        format.setInteger(
            MediaFormat.KEY_COLOR_FORMAT,
            MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Flexible,
        )

        val newCodec = MediaCodec.createDecoderByType(MediaFormat.MIMETYPE_VIDEO_AVC)
        newCodec.configure(format, null, null, 0)
        newCodec.start()
        codec = newCodec
        return true
    }

    private fun resetCodec() {
        val existing = codec ?: return
        codec = null
        try {
            existing.stop()
        } catch (_: Throwable) {
        }
        try {
            existing.release()
        } catch (_: Throwable) {
        }
    }

    private fun cropSlotsToBitmaps(
        image: Image,
        layout: FfiLayoutSnapshot?,
    ): Map<UInt, Bitmap> {
        if (layout == null || layout.slots.isEmpty()) return emptyMap()
        val planes = image.planes
        if (planes.size < 3) return emptyMap()

        val imgW = image.width
        val imgH = image.height
        val yBuf = planes[0].buffer
        val uBuf = planes[1].buffer
        val vBuf = planes[2].buffer
        val yRowStride = planes[0].rowStride
        val yPixelStride = planes[0].pixelStride
        val uvRowStride = planes[1].rowStride
        val uvPixelStride = planes[1].pixelStride

        val result = LinkedHashMap<UInt, Bitmap>(layout.slots.size)
        for (slot in layout.slots) {
            val sx = slot.x.toInt().coerceIn(0, imgW)
            val sy = slot.y.toInt().coerceIn(0, imgH)
            val sw = min(slot.w.toInt(), imgW - sx)
            val sh = min(slot.h.toInt(), imgH - sy)
            if (sw <= 0 || sh <= 0) continue

            val pixels = IntArray(sw * sh)
            var outIdx = 0
            for (row in 0 until sh) {
                val py = sy + row
                val yRowOff = py * yRowStride
                val uvRowOff = (py shr 1) * uvRowStride
                for (col in 0 until sw) {
                    val px = sx + col
                    val yVal = (yBuf.get(yRowOff + px * yPixelStride).toInt() and 0xFF) - 16
                    val uvOff = uvRowOff + (px shr 1) * uvPixelStride
                    val uVal = (uBuf.get(uvOff).toInt() and 0xFF) - 128
                    val vVal = (vBuf.get(uvOff).toInt() and 0xFF) - 128

                    val c = max(yVal, 0) * 298
                    val r = ((c + 409 * vVal + 128) shr 8).coerceIn(0, 255)
                    val g = ((c - 100 * uVal - 208 * vVal + 128) shr 8).coerceIn(0, 255)
                    val b = ((c + 516 * uVal + 128) shr 8).coerceIn(0, 255)
                    pixels[outIdx++] = (0xFF shl 24) or (r shl 16) or (g shl 8) or b
                }
            }
            result[slot.winId] = Bitmap.createBitmap(pixels, sw, sh, Bitmap.Config.ARGB_8888)
        }
        return result
    }
}
