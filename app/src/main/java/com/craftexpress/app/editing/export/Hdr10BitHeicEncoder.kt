package com.craftexpress.app.editing.export

import android.graphics.Bitmap
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaCodecList
import android.media.MediaFormat
import android.media.MediaMuxer
import android.os.Build
import androidx.annotation.RequiresApi
import com.craftexpress.app.editing.color.AndroidColorSpaceBridge
import java.io.File
import java.nio.ByteBuffer
import kotlin.math.pow
import kotlin.math.roundToInt

/**
 * Hardware-backed 10-bit HEVC (BT.2020 HLG) still HEIC encoder using [MediaCodec] + [MediaMuxer].
 * Probes device capabilities strictly so unsupported mid-range/older chipsets never expose or fail on 10-bit HDR.
 */
object Hdr10BitHeicEncoder {

    private const val MIME_HEVC = MediaFormat.MIMETYPE_VIDEO_HEVC
    private const val CODEC_TIMEOUT_US = 25_000L

    fun is10BitHeicSupported(apiLevel: Int = Build.VERSION.SDK_INT): Boolean {
        if (apiLevel < Build.VERSION_CODES.UPSIDE_DOWN_CAKE) return false
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.UPSIDE_DOWN_CAKE) return false
        return find10BitHevcEncoderName() != null
    }

    @RequiresApi(Build.VERSION_CODES.UPSIDE_DOWN_CAKE)
    private fun find10BitHevcEncoderName(): String? {
        return runCatching {
            val codecList = MediaCodecList(MediaCodecList.REGULAR_CODECS)
            codecList.codecInfos.firstOrNull { info ->
                if (!info.isEncoder) return@firstOrNull false
                if (!info.supportedTypes.any { it.equals(MIME_HEVC, ignoreCase = true) }) {
                    return@firstOrNull false
                }
                val caps = info.getCapabilitiesForType(MIME_HEVC)
                val supportsMain10 = caps.profileLevels.any { pl ->
                    pl.profile == MediaCodecInfo.CodecProfileLevel.HEVCProfileMain10 ||
                        pl.profile == MediaCodecInfo.CodecProfileLevel.HEVCProfileMain10HDR10 ||
                        pl.profile == MediaCodecInfo.CodecProfileLevel.HEVCProfileMain10HDR10Plus
                }
                val supportsP010 = caps.colorFormats.any {
                    it == MediaCodecInfo.CodecCapabilities.COLOR_FormatYUVP010 ||
                        it == MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Flexible
                }
                supportsMain10 && supportsP010
            }?.name
        }.getOrNull()
    }

    @RequiresApi(Build.VERSION_CODES.UPSIDE_DOWN_CAKE)
    fun encodeTo10BitHeicFile(
        bitmap: Bitmap,
        destinationFile: File,
        qualityPercent: Int,
    ): Boolean {
        val codecName = find10BitHevcEncoderName() ?: return false
        // Even dimensions required by hardware HEVC encoders
        val width = (bitmap.width and 0x7FFFFFFE).coerceAtLeast(2)
        val height = (bitmap.height and 0x7FFFFFFE).coerceAtLeast(2)

        val capsColorFormats = runCatching {
            MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos
                .firstOrNull { it.name == codecName }
                ?.getCapabilitiesForType(MIME_HEVC)
                ?.colorFormats
                ?.toSet()
        }.getOrNull().orEmpty()

        val useP010 = MediaCodecInfo.CodecCapabilities.COLOR_FormatYUVP010 in capsColorFormats
        if (!useP010) {
            // Require true 10-bit P010 input surface/buffer; otherwise let caller fall back cleanly.
            return false
        }

        val format = MediaFormat.createVideoFormat(MIME_HEVC, width, height).apply {
            setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatYUVP010)
            setInteger(MediaFormat.KEY_PROFILE, MediaCodecInfo.CodecProfileLevel.HEVCProfileMain10)
            setInteger(MediaFormat.KEY_COLOR_STANDARD, MediaFormat.COLOR_STANDARD_BT2020)
            setInteger(MediaFormat.KEY_COLOR_TRANSFER, MediaFormat.COLOR_TRANSFER_HLG)
            setInteger(MediaFormat.KEY_COLOR_RANGE, MediaFormat.COLOR_RANGE_FULL)
            setInteger(MediaFormat.KEY_FRAME_RATE, 1)
            setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 0)
            setInteger(
                MediaFormat.KEY_BIT_RATE,
                computeBitrate(width, height, qualityPercent),
            )
        }

        var codec: MediaCodec? = null
        var muxer: MediaMuxer? = null
        var muxerStarted = false
        return try {
            codec = MediaCodec.createByCodecName(codecName)
            codec.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            codec.start()

            muxer = MediaMuxer(
                destinationFile.absolutePath,
                MediaMuxer.OutputFormat.MUXER_OUTPUT_HEIF,
            )

            val p010Size = width * height * 3
            val p010Bytes = ByteArray(p010Size)
            convertArgbToBt2020HlgP010(bitmap, width, height, p010Bytes)

            var inputSubmitted = false
            var outputDone = false
            var trackIndex = -1
            val bufferInfo = MediaCodec.BufferInfo()
            val deadlineNs = System.nanoTime() + 10_000_000_000L

            while (!outputDone && System.nanoTime() < deadlineNs) {
                if (!inputSubmitted) {
                    val inIdx = codec.dequeueInputBuffer(CODEC_TIMEOUT_US)
                    if (inIdx >= 0) {
                        val inBuf: ByteBuffer = codec.getInputBuffer(inIdx)!!
                        inBuf.clear()
                        inBuf.put(p010Bytes, 0, minOf(inBuf.remaining(), p010Bytes.size))
                        codec.queueInputBuffer(
                            inIdx,
                            0,
                            p010Bytes.size,
                            0L,
                            MediaCodec.BUFFER_FLAG_END_OF_STREAM,
                        )
                        inputSubmitted = true
                    }
                }

                val outIdx = codec.dequeueOutputBuffer(bufferInfo, CODEC_TIMEOUT_US)
                when {
                    outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                        if (!muxerStarted) {
                            trackIndex = muxer.addTrack(codec.outputFormat)
                            muxer.start()
                            muxerStarted = true
                        }
                    }
                    outIdx >= 0 -> {
                        val outBuf = codec.getOutputBuffer(outIdx)
                        if (outBuf != null && bufferInfo.size > 0 &&
                            (bufferInfo.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) == 0 &&
                            muxerStarted
                        ) {
                            outBuf.position(bufferInfo.offset)
                            outBuf.limit(bufferInfo.offset + bufferInfo.size)
                            muxer.writeSampleData(trackIndex, outBuf, bufferInfo)
                        }
                        val isEos = (bufferInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0
                        codec.releaseOutputBuffer(outIdx, false)
                        if (isEos) {
                            outputDone = true
                        }
                    }
                }
            }
            outputDone && destinationFile.exists() && destinationFile.length() > 0L
        } catch (_: Throwable) {
            false
        } finally {
            runCatching { codec?.stop() }
            runCatching { codec?.release() }
            if (muxerStarted) {
                runCatching { muxer?.stop() }
            }
            runCatching { muxer?.release() }
        }
    }

    private fun computeBitrate(width: Int, height: Int, qualityPercent: Int): Int {
        val pixels = width.toLong() * height.toLong()
        val qualityFactor = 0.5f + (qualityPercent.coerceIn(50, 100) - 50) / 50f
        return (pixels * 1.4f * qualityFactor).toLong().coerceIn(4_000_000L, 48_000_000L).toInt()
    }

    /**
     * Converts row-by-row ARGB_8888 pixels to 10-bit P010 (BT.2020 HLG) with bounded row scratch.
     */
    private fun convertArgbToBt2020HlgP010(
        bitmap: Bitmap,
        width: Int,
        height: Int,
        outP010: ByteArray,
    ) {
        val srcW = bitmap.width
        val rowPixels = IntArray(srcW)
        val yPlaneBytes = width * height * 2

        val isDisplayP3 = AndroidColorSpaceBridge.classify(bitmap.colorSpace) ==
            com.craftexpress.app.editing.color.SourceColorSpace.DISPLAY_P3

        for (y in 0 until height) {
            bitmap.getPixels(rowPixels, 0, srcW, 0, y, width, 1)
            val yRowOffset = y * width * 2
            val uvRowOffset = yPlaneBytes + (y ushr 1) * width * 2

            for (x in 0 until width) {
                val c = rowPixels[x]
                val lr = srgbToLinear((c ushr 16) and 0xFF)
                val lg = srgbToLinear((c ushr 8) and 0xFF)
                val lb = srgbToLinear(c and 0xFF)

                // Convert linear sRGB or P3 into linear BT.2020
                val r2020: Float
                val g2020: Float
                val b2020: Float
                if (isDisplayP3) {
                    r2020 = 0.753833f * lr + 0.198597f * lg + 0.047570f * lb
                    g2020 = 0.045744f * lr + 0.941777f * lg + 0.012479f * lb
                    b2020 = -0.001210f * lr + 0.017602f * lg + 0.983609f * lb
                } else {
                    r2020 = 0.627404f * lr + 0.329283f * lg + 0.043313f * lb
                    g2020 = 0.069097f * lr + 0.919540f * lg + 0.011362f * lb
                    b2020 = 0.016391f * lr + 0.088013f * lg + 0.895595f * lb
                }

                // HLG OETF (scene-referred peak normalized to 1.0)
                val er = hlgOetf(r2020.coerceAtLeast(0f))
                val eg = hlgOetf(g2020.coerceAtLeast(0f))
                val eb = hlgOetf(b2020.coerceAtLeast(0f))

                // BT.2020 NCL full-range Y'CbCr
                val yf = (0.2627f * er + 0.6780f * eg + 0.0593f * eb).coerceIn(0f, 1f)
                val y10 = (yf * 1023f).roundToInt().coerceIn(0, 1023)
                val yShifted = y10 shl 6
                val yIdx = yRowOffset + x * 2
                outP010[yIdx] = (yShifted and 0xFF).toByte()
                outP010[yIdx + 1] = ((yShifted ushr 8) and 0xFF).toByte()

                if ((y and 1) == 0 && (x and 1) == 0) {
                    val cb = ((eb - yf) / 1.8814f + 0.5f).coerceIn(0f, 1f)
                    val cr = ((er - yf) / 1.4746f + 0.5f).coerceIn(0f, 1f)
                    val u10 = (cb * 1023f).roundToInt().coerceIn(0, 1023) shl 6
                    val v10 = (cr * 1023f).roundToInt().coerceIn(0, 1023) shl 6
                    val uvIdx = uvRowOffset + (x ushr 1) * 4
                    outP010[uvIdx] = (u10 and 0xFF).toByte()
                    outP010[uvIdx + 1] = ((u10 ushr 8) and 0xFF).toByte()
                    outP010[uvIdx + 2] = (v10 and 0xFF).toByte()
                    outP010[uvIdx + 3] = ((v10 ushr 8) and 0xFF).toByte()
                }
            }
        }
    }

    private fun srgbToLinear(byteVal: Int): Float {
        val v = (byteVal and 0xFF) / 255f
        return if (v <= 0.04045f) v / 12.92f else ((v + 0.055f) / 1.055f).pow(2.4f)
    }

    private fun hlgOetf(e: Float): Float {
        if (e <= 1f / 12f) {
            return kotlin.math.sqrt(3f * e)
        }
        val a = 0.17883277f
        val b = 0.28466892f
        val c = 0.55991073f
        return (a * kotlin.math.ln(12f * e - b) + c).coerceIn(0f, 1f)
    }
}
