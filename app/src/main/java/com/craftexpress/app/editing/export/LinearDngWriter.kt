package com.craftexpress.app.editing.export

import com.craftexpress.app.editing.color.WorkingColorSpace
import com.craftexpress.app.editing.pipeline.PreviewBufferPool
import java.io.BufferedOutputStream
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.pow
import kotlin.math.roundToInt

data class LinearDngMetadata(
    val make: String? = null,
    val model: String? = null,
    val dateTime: String? = null,
    val software: String = DEFAULT_SOFTWARE,
) {
    companion object {
        const val DEFAULT_SOFTWARE = "CraftExpress"
    }
}

data class LinearDngHeader(
    val width: Int,
    val height: Int,
    val samplesPerPixel: Int,
    val bitsPerSample: IntArray,
    val compression: Int,
    val photometricInterpretation: Int,
    val rowsPerStrip: Int,
    val stripOffsets: IntArray,
    val stripByteCounts: IntArray,
    val workingColorSpace: WorkingColorSpace,
    val dngVersion: IntArray?,
    val uniqueCameraModel: String? = null,
    val make: String? = null,
    val model: String? = null,
    val software: String? = null,
    val dateTime: String? = null,
    val colorMatrix1Num: IntArray? = null,
    val asShotNeutralNum: IntArray? = null,
)

data class DecodedLinearDng(
    val argbPixels: IntArray,
    val width: Int,
    val height: Int,
    val sourceWidth: Int,
    val sourceHeight: Int,
    val workingColorSpace: WorkingColorSpace,
)

/**
 * Self-contained little-endian TIFF/EP + DNG 1.4 writer and fallback decoder using strip-buffered
 * streaming I/O (`<= 256 KB` rolling strip buffer) so 12MP–16MP 16-bit Linear DNG exports stay
 * safely within 4 GB RAM budgets without full-image byte array allocations.
 */
object LinearDngWriter {

    const val MAX_STRIP_BUFFER_BYTES = 256 * 1024
    const val HEADER_ESTIMATE_BYTES = 8192L
    const val SAMPLES_PER_PIXEL = 3
    const val BYTES_PER_SAMPLE = 2
    const val BYTES_PER_PIXEL = SAMPLES_PER_PIXEL * BYTES_PER_SAMPLE

    private const val TIFF_TYPE_BYTE = 1
    private const val TIFF_TYPE_ASCII = 2
    private const val TIFF_TYPE_SHORT = 3
    private const val TIFF_TYPE_LONG = 4
    private const val TIFF_TYPE_RATIONAL = 5
    private const val TIFF_TYPE_SRATIONAL = 10

    const val TAG_NEW_SUBFILE_TYPE = 254
    const val TAG_IMAGE_WIDTH = 256
    const val TAG_IMAGE_LENGTH = 257
    const val TAG_BITS_PER_SAMPLE = 258
    const val TAG_COMPRESSION = 259
    const val TAG_PHOTOMETRIC_INTERPRETATION = 262
    const val TAG_MAKE = 271
    const val TAG_MODEL = 272
    const val TAG_STRIP_OFFSETS = 273
    const val TAG_ORIENTATION = 274
    const val TAG_SAMPLES_PER_PIXEL = 277
    const val TAG_ROWS_PER_STRIP = 278
    const val TAG_STRIP_BYTE_COUNTS = 279
    const val TAG_PLANAR_CONFIGURATION = 284
    const val TAG_SOFTWARE = 305
    const val TAG_DATE_TIME = 306
    const val TAG_DNG_VERSION = 50706
    const val TAG_DNG_BACKWARD_VERSION = 50707
    const val TAG_UNIQUE_CAMERA_MODEL = 50708
    const val TAG_BLACK_LEVEL = 50714
    const val TAG_WHITE_LEVEL = 50717
    const val TAG_COLOR_MATRIX_1 = 50721
    const val TAG_AS_SHOT_NEUTRAL = 50728
    const val TAG_CALIBRATION_ILLUMINANT_1 = 50778

    private const val PHOTOMETRIC_RGB = 2
    private const val PHOTOMETRIC_LINEAR_RAW = 34892
    private const val COMPRESSION_UNCOMPRESSED = 1
    private const val PLANAR_CHUNKED = 1
    private const val CALIBRATION_D65 = 21
    private const val MATRIX_SCALE = 10_000
    private const val SKIP_SCRATCH_BYTES = 4096

    private val scratchPool = PreviewBufferPool(maxRetainedPerBucket = 2, maxBitmapPairs = 1)

    fun trimScratchPool() {
        scratchPool.trim()
    }

    private const val UNIQUE_CAMERA_MODEL = "CraftExpress Harmonix VISION"

    // XYZ (D65) -> Linear sRGB 3x3 matrix (row-major).
    private val XYZ_TO_LINEAR_SRGB = floatArrayOf(
        3.2404542f, -1.5371385f, -0.4985314f,
        -0.9692660f, 1.8760108f, 0.0415560f,
        0.0556434f, -0.2040259f, 1.0572252f,
    )

    // XYZ (D65) -> Linear Display P3 3x3 matrix (row-major).
    private val XYZ_TO_LINEAR_DISPLAY_P3 = floatArrayOf(
        2.4934969f, -0.9313836f, -0.4027108f,
        -0.8294890f, 1.7626641f, 0.0236247f,
        0.0358458f, -0.0761724f, 0.9568845f,
    )

    private val SRGB_TO_LINEAR_LUT = FloatArray(256) { i ->
        val v = i / 255f
        if (v <= 0.04045f) v / 12.92f else ((v + 0.055f) / 1.055f).pow(2.4f)
    }

    private const val LINEAR_TO_SRGB_LUT_SIZE = 4096
    private val LINEAR_TO_SRGB_BYTE_LUT = IntArray(LINEAR_TO_SRGB_LUT_SIZE + 1) { i ->
        val linear = i.toFloat() / LINEAR_TO_SRGB_LUT_SIZE.toFloat()
        val encoded = if (linear <= 0.0031308f) {
            linear * 12.92f
        } else {
            1.055f * linear.pow(1f / 2.4f) - 0.055f
        }
        (encoded.coerceIn(0f, 1f) * 255f).roundToInt().coerceIn(0, 255)
    }

    fun estimateFileSizeBytes(width: Int, height: Int): Long =
        width.toLong().coerceAtLeast(1L) * height.toLong().coerceAtLeast(1L) * BYTES_PER_PIXEL +
            HEADER_ESTIMATE_BYTES

    fun computeRowsPerStrip(width: Int, height: Int): Int {
        val bytesPerRow = max(1, width) * BYTES_PER_PIXEL
        return (MAX_STRIP_BUFFER_BYTES / bytesPerRow).coerceIn(1, max(1, height))
    }

    fun writeFromArgbStrips(
        output: OutputStream,
        width: Int,
        height: Int,
        workingColorSpace: WorkingColorSpace,
        metadata: LinearDngMetadata = LinearDngMetadata(),
        readArgbStrip: (startY: Int, rowCount: Int, outArgb: IntArray) -> Unit,
    ) {
        require(width > 0 && height > 0) { "Dimensions must be positive ($width x $height)" }
        val rowsPerStrip = computeRowsPerStrip(width, height)
        val argbScratch = scratchPool.borrowIntArray(width * rowsPerStrip)
        try {
            writeLinearRgbFloat(
                output = output,
                width = width,
                height = height,
                workingColorSpace = workingColorSpace,
                metadata = metadata,
            ) { startY, rowCount, outLinearRgb ->
                readArgbStrip(startY, rowCount, argbScratch)
                val pixelCount = rowCount * width
                for (i in 0 until pixelCount) {
                    val c = argbScratch[i]
                    val outIdx = i * 3
                    outLinearRgb[outIdx] = SRGB_TO_LINEAR_LUT[(c ushr 16) and 0xFF]
                    outLinearRgb[outIdx + 1] = SRGB_TO_LINEAR_LUT[(c ushr 8) and 0xFF]
                    outLinearRgb[outIdx + 2] = SRGB_TO_LINEAR_LUT[c and 0xFF]
                }
            }
        } finally {
            scratchPool.returnIntArray(argbScratch)
        }
    }

    fun writeLinearRgbFloat(
        output: OutputStream,
        width: Int,
        height: Int,
        workingColorSpace: WorkingColorSpace,
        metadata: LinearDngMetadata = LinearDngMetadata(),
        readLinearRgbStrip: (startY: Int, rowCount: Int, outLinearRgb: FloatArray) -> Unit,
    ) {
        require(width > 0 && height > 0) { "Dimensions must be positive ($width x $height)" }
        val rowsPerStrip = computeRowsPerStrip(width, height)
        val stripCount = (height + rowsPerStrip - 1) / rowsPerStrip
        val stripByteCounts = IntArray(stripCount) { stripIdx ->
            val startY = stripIdx * rowsPerStrip
            val rows = minOf(rowsPerStrip, height - startY)
            rows * width * BYTES_PER_PIXEL
        }

        val makeBytes = metadata.make?.trim()?.takeIf { it.isNotEmpty() }?.toNullTerminatedAscii()
        val modelBytes = metadata.model?.trim()?.takeIf { it.isNotEmpty() }?.toNullTerminatedAscii()
        val softwareBytes = metadata.software.trim().ifEmpty { LinearDngMetadata.DEFAULT_SOFTWARE }.toNullTerminatedAscii()
        val dateBytes = metadata.dateTime?.trim()?.takeIf { it.isNotEmpty() }?.toNullTerminatedAscii()
        val uniqueModelBytes = UNIQUE_CAMERA_MODEL.toNullTerminatedAscii()

        val colorMatrix = when (workingColorSpace) {
            WorkingColorSpace.DISPLAY_P3 -> XYZ_TO_LINEAR_DISPLAY_P3
            WorkingColorSpace.SRGB -> XYZ_TO_LINEAR_SRGB
        }

        val entries = mutableListOf<IfdSpecEntry>()
        entries += IfdSpecEntry(TAG_NEW_SUBFILE_TYPE, TIFF_TYPE_LONG, 1, inlineVal = 0)
        entries += IfdSpecEntry(TAG_IMAGE_WIDTH, TIFF_TYPE_LONG, 1, inlineVal = width)
        entries += IfdSpecEntry(TAG_IMAGE_LENGTH, TIFF_TYPE_LONG, 1, inlineVal = height)
        entries += IfdSpecEntry(
            tag = TAG_BITS_PER_SAMPLE,
            type = TIFF_TYPE_SHORT,
            count = 3,
            externalBytes = shortsToLittleEndianBytes(shortArrayOf(16, 16, 16)),
        )
        entries += IfdSpecEntry(TAG_COMPRESSION, TIFF_TYPE_SHORT, 1, inlineVal = COMPRESSION_UNCOMPRESSED)
        entries += IfdSpecEntry(TAG_PHOTOMETRIC_INTERPRETATION, TIFF_TYPE_SHORT, 1, inlineVal = PHOTOMETRIC_LINEAR_RAW)
        if (makeBytes != null) {
            entries += asciiIfdEntry(TAG_MAKE, makeBytes)
        }
        if (modelBytes != null) {
            entries += asciiIfdEntry(TAG_MODEL, modelBytes)
        }
        // Placeholders for StripOffsets and StripByteCounts, updated once external block size is known.
        val stripOffsetsEntry = if (stripCount == 1) {
            IfdSpecEntry(TAG_STRIP_OFFSETS, TIFF_TYPE_LONG, 1, inlineVal = 0)
        } else {
            IfdSpecEntry(TAG_STRIP_OFFSETS, TIFF_TYPE_LONG, stripCount, externalBytes = ByteArray(stripCount * 4))
        }
        entries += stripOffsetsEntry
        entries += IfdSpecEntry(TAG_ORIENTATION, TIFF_TYPE_SHORT, 1, inlineVal = 1)
        entries += IfdSpecEntry(TAG_SAMPLES_PER_PIXEL, TIFF_TYPE_SHORT, 1, inlineVal = SAMPLES_PER_PIXEL)
        entries += IfdSpecEntry(TAG_ROWS_PER_STRIP, TIFF_TYPE_LONG, 1, inlineVal = rowsPerStrip)
        val stripCountsEntry = if (stripCount == 1) {
            IfdSpecEntry(TAG_STRIP_BYTE_COUNTS, TIFF_TYPE_LONG, 1, inlineVal = stripByteCounts[0])
        } else {
            IfdSpecEntry(
                tag = TAG_STRIP_BYTE_COUNTS,
                type = TIFF_TYPE_LONG,
                count = stripCount,
                externalBytes = intsToLittleEndianBytes(stripByteCounts),
            )
        }
        entries += stripCountsEntry
        entries += IfdSpecEntry(TAG_PLANAR_CONFIGURATION, TIFF_TYPE_SHORT, 1, inlineVal = PLANAR_CHUNKED)
        entries += asciiIfdEntry(TAG_SOFTWARE, softwareBytes)
        if (dateBytes != null) {
            entries += asciiIfdEntry(TAG_DATE_TIME, dateBytes)
        }
        entries += IfdSpecEntry(
            tag = TAG_DNG_VERSION,
            type = TIFF_TYPE_BYTE,
            count = 4,
            inlineVal = packFourBytes(1, 4, 0, 0),
        )
        entries += IfdSpecEntry(
            tag = TAG_DNG_BACKWARD_VERSION,
            type = TIFF_TYPE_BYTE,
            count = 4,
            inlineVal = packFourBytes(1, 1, 0, 0),
        )
        entries += asciiIfdEntry(TAG_UNIQUE_CAMERA_MODEL, uniqueModelBytes)
        entries += IfdSpecEntry(
            tag = TAG_BLACK_LEVEL,
            type = TIFF_TYPE_LONG,
            count = 3,
            externalBytes = intsToLittleEndianBytes(intArrayOf(0, 0, 0)),
        )
        entries += IfdSpecEntry(
            tag = TAG_WHITE_LEVEL,
            type = TIFF_TYPE_LONG,
            count = 3,
            externalBytes = intsToLittleEndianBytes(intArrayOf(65535, 65535, 65535)),
        )
        entries += IfdSpecEntry(
            tag = TAG_COLOR_MATRIX_1,
            type = TIFF_TYPE_SRATIONAL,
            count = 9,
            externalBytes = matrixToSrationalBytes(colorMatrix),
        )
        entries += IfdSpecEntry(
            tag = TAG_AS_SHOT_NEUTRAL,
            type = TIFF_TYPE_RATIONAL,
            count = 3,
            externalBytes = intsToLittleEndianBytes(intArrayOf(1, 1, 1, 1, 1, 1)),
        )
        entries += IfdSpecEntry(TAG_CALIBRATION_ILLUMINANT_1, TIFF_TYPE_SHORT, 1, inlineVal = CALIBRATION_D65)

        entries.sortBy { it.tag }

        val ifdStartOffset = 8
        val ifdSize = 2 + entries.size * 12 + 4
        var currentExternalOffset = ifdStartOffset + ifdSize
        for (entry in entries) {
            val ext = entry.externalBytes
            if (ext != null) {
                entry.resolvedValueOrOffset = currentExternalOffset
                currentExternalOffset += ext.size + (ext.size and 1) // TIFF word alignment
            } else {
                entry.resolvedValueOrOffset = entry.inlineVal
            }
        }

        // Pixel strips start right after the word-aligned external metadata block.
        val pixelDataStartOffset = currentExternalOffset
        val stripOffsets = IntArray(stripCount)
        var runningOffset = pixelDataStartOffset
        for (s in 0 until stripCount) {
            stripOffsets[s] = runningOffset
            runningOffset += stripByteCounts[s]
        }
        if (stripCount == 1) {
            stripOffsetsEntry.resolvedValueOrOffset = stripOffsets[0]
        } else {
            stripOffsetsEntry.externalBytes = intsToLittleEndianBytes(stripOffsets)
        }

        val headerBuf = ByteBuffer.allocate(pixelDataStartOffset).order(ByteOrder.LITTLE_ENDIAN)
        // TIFF header
        headerBuf.put('I'.code.toByte())
        headerBuf.put('I'.code.toByte())
        headerBuf.putShort(42.toShort())
        headerBuf.putInt(ifdStartOffset)

        // IFD0
        headerBuf.putShort(entries.size.toShort())
        for (entry in entries) {
            headerBuf.putShort(entry.tag.toShort())
            headerBuf.putShort(entry.type.toShort())
            headerBuf.putInt(entry.count)
            headerBuf.putInt(entry.resolvedValueOrOffset)
        }
        headerBuf.putInt(0) // next IFD offset = 0

        for (entry in entries) {
            val ext = entry.externalBytes ?: continue
            headerBuf.put(ext)
            if ((ext.size and 1) != 0) {
                headerBuf.put(0.toByte())
            }
        }

        val buffered = BufferedOutputStream(output, 64 * 1024)
        buffered.write(headerBuf.array(), 0, pixelDataStartOffset)

        // Reusable strip buffers (bounded <= 256 KB raw byte output + float strip input).
        val stripFloatScratch = scratchPool.borrowFloatArray(rowsPerStrip * width * SAMPLES_PER_PIXEL)
        val stripBytes = scratchPool.borrowByteArray(rowsPerStrip * width * BYTES_PER_PIXEL)
        val stripByteBuffer = ByteBuffer.wrap(stripBytes).order(ByteOrder.LITTLE_ENDIAN)
        try {
            for (stripIdx in 0 until stripCount) {
                val startY = stripIdx * rowsPerStrip
                val rows = minOf(rowsPerStrip, height - startY)
                readLinearRgbStrip(startY, rows, stripFloatScratch)

                stripByteBuffer.clear()
                val sampleCount = rows * width * SAMPLES_PER_PIXEL
                for (s in 0 until sampleCount) {
                    val u16 = (stripFloatScratch[s].coerceIn(0f, 1f) * 65535f).roundToInt().coerceIn(0, 65535)
                    stripByteBuffer.putShort(u16.toShort())
                }
                buffered.write(stripBytes, 0, rows * width * BYTES_PER_PIXEL)
            }
            buffered.flush()
        } finally {
            scratchPool.returnFloatArray(stripFloatScratch)
            scratchPool.returnByteArray(stripBytes)
        }
    }

    /**
     * Parses a little-endian TIFF / Linear DNG header from bounded bytes (`<= 512 KB`).
     * Returns null when the stream is not a valid uncompressed 16-bit RGB/LinearRaw little-endian TIFF/DNG.
     */
    fun readHeader(input: InputStream): LinearDngHeader? {
        val headerBytes = readBoundedPrefix(input, 512 * 1024) ?: return null
        return parseHeaderBytes(headerBytes)
    }

    /**
     * Streaming round-trip decoder for uncompressed 16-bit Linear DNG / RGB TIFF files,
     * downsampling directly strip-by-strip into [maxEdgePx] bounds without allocating the full file.
     */
    fun decodeToArgb(
        openStream: () -> InputStream?,
        maxEdgePx: Int,
    ): DecodedLinearDng? {
        val header = openStream()?.use { readHeader(it) } ?: return null
        if (header.width <= 0 || header.height <= 0 || header.samplesPerPixel < 3) return null
        if (header.bitsPerSample.isEmpty() || header.bitsPerSample[0] != 16) return null
        if (header.compression != COMPRESSION_UNCOMPRESSED) return null
        if (header.photometricInterpretation != PHOTOMETRIC_LINEAR_RAW &&
            header.photometricInterpretation != PHOTOMETRIC_RGB
        ) {
            return null
        }

        val srcW = header.width
        val srcH = header.height
        val (dstW, dstH) = computeBoundedSize(srcW, srcH, maxEdgePx.coerceAtLeast(1))
        val outArgb = IntArray(dstW * dstH)

        // Precompute source X -> dst or dst X -> source X lookup for inner row sampling
        val srcXForDstX = IntArray(dstW) { dx ->
            ((dx.toLong() * srcW) / dstW).toInt().coerceIn(0, srcW - 1)
        }

        val bpp = header.samplesPerPixel * 2
        val rowByteLen = srcW * bpp
        val rowBuf = scratchPool.borrowByteArray(rowByteLen)
        val skipScratch = scratchPool.borrowByteArray(SKIP_SCRATCH_BYTES)
        try {
            openStream()?.use { stream ->
                var currentPos = 0L
                val isLinearLight = header.photometricInterpretation == PHOTOMETRIC_LINEAR_RAW

                var nextDstY = 0
                for (stripIdx in header.stripOffsets.indices) {
                    if (nextDstY >= dstH) break
                    val stripStartY = stripIdx * header.rowsPerStrip
                    val stripRows = minOf(header.rowsPerStrip, srcH - stripStartY)
                    if (stripRows <= 0) break

                    val stripOffset = header.stripOffsets[stripIdx].toLong() and 0xFFFFFFFFL
                    val stripEndY = stripStartY + stripRows - 1

                    val targetSyFirst = ((nextDstY.toLong() * srcH) / dstH).toInt().coerceIn(0, srcH - 1)
                    if (targetSyFirst > stripEndY) {
                        continue
                    }

                    if (stripOffset > currentPos) {
                        val skipped = skipFully(stream, stripOffset - currentPos, skipScratch)
                        if (!skipped) return null
                        currentPos = stripOffset
                    }

                    var rowInStrip = 0
                    while (rowInStrip < stripRows && nextDstY < dstH) {
                        val absY = stripStartY + rowInStrip
                        val targetSy = ((nextDstY.toLong() * srcH) / dstH).toInt().coerceIn(0, srcH - 1)
                        if (absY < targetSy) {
                            val rowsToSkip = minOf(targetSy - absY, stripRows - rowInStrip)
                            val bytesToSkip = rowsToSkip.toLong() * rowByteLen
                            if (!skipFully(stream, bytesToSkip, skipScratch)) return null
                            currentPos += bytesToSkip
                            rowInStrip += rowsToSkip
                            continue
                        }

                        if (!readFully(stream, rowBuf, rowByteLen)) return null
                        currentPos += rowByteLen
                        rowInStrip++

                        while (nextDstY < dstH &&
                            ((nextDstY.toLong() * srcH) / dstH).toInt().coerceIn(0, srcH - 1) == absY
                        ) {
                            val dstRowOffset = nextDstY * dstW
                            for (dx in 0 until dstW) {
                                val sx = srcXForDstX[dx]
                                val byteIdx = sx * bpp
                                val r16 = (rowBuf[byteIdx].toInt() and 0xFF) or
                                    ((rowBuf[byteIdx + 1].toInt() and 0xFF) shl 8)
                                val g16 = (rowBuf[byteIdx + 2].toInt() and 0xFF) or
                                    ((rowBuf[byteIdx + 3].toInt() and 0xFF) shl 8)
                                val b16 = (rowBuf[byteIdx + 4].toInt() and 0xFF) or
                                    ((rowBuf[byteIdx + 5].toInt() and 0xFF) shl 8)

                                val r8: Int
                                val g8: Int
                                val b8: Int
                                if (isLinearLight) {
                                    val rIdx = (r16 * LINEAR_TO_SRGB_LUT_SIZE) / 65535
                                    val gIdx = (g16 * LINEAR_TO_SRGB_LUT_SIZE) / 65535
                                    val bIdx = (b16 * LINEAR_TO_SRGB_LUT_SIZE) / 65535
                                    r8 = LINEAR_TO_SRGB_BYTE_LUT[rIdx.coerceIn(0, LINEAR_TO_SRGB_LUT_SIZE)]
                                    g8 = LINEAR_TO_SRGB_BYTE_LUT[gIdx.coerceIn(0, LINEAR_TO_SRGB_LUT_SIZE)]
                                    b8 = LINEAR_TO_SRGB_BYTE_LUT[bIdx.coerceIn(0, LINEAR_TO_SRGB_LUT_SIZE)]
                                } else {
                                    r8 = (r16 ushr 8).coerceIn(0, 255)
                                    g8 = (g16 ushr 8).coerceIn(0, 255)
                                    b8 = (b16 ushr 8).coerceIn(0, 255)
                                }
                                outArgb[dstRowOffset + dx] = (0xFF shl 24) or (r8 shl 16) or (g8 shl 8) or b8
                            }
                            nextDstY++
                        }
                    }
                }
            } ?: return null
        } finally {
            scratchPool.returnByteArray(rowBuf)
            scratchPool.returnByteArray(skipScratch)
        }

        return DecodedLinearDng(
            argbPixels = outArgb,
            width = dstW,
            height = dstH,
            sourceWidth = srcW,
            sourceHeight = srcH,
            workingColorSpace = header.workingColorSpace,
        )
    }

    private fun parseHeaderBytes(bytes: ByteArray): LinearDngHeader? {
        if (bytes.size < 16) return null
        if (bytes[0] != 'I'.code.toByte() || bytes[1] != 'I'.code.toByte()) return null
        val buf = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        if (buf.getShort(2).toInt() and 0xFFFF != 42) return null
        val ifdOffset = buf.getInt(4)
        if (ifdOffset < 8 || ifdOffset + 2 > bytes.size) return null

        val entryCount = buf.getShort(ifdOffset).toInt() and 0xFFFF
        if (entryCount <= 0 || ifdOffset + 2 + entryCount * 12 > bytes.size) return null

        var width = 0
        var height = 0
        var samplesPerPixel = 3
        var bitsPerSample = intArrayOf(16, 16, 16)
        var compression = COMPRESSION_UNCOMPRESSED
        var photometric = PHOTOMETRIC_LINEAR_RAW
        var rowsPerStrip = 0
        var stripOffsets = IntArray(0)
        var stripByteCounts = IntArray(0)
        var dngVersion: IntArray? = null
        var uniqueModel: String? = null
        var make: String? = null
        var model: String? = null
        var software: String? = null
        var dateTime: String? = null
        var colorMatrixNum: IntArray? = null
        var asShotNeutralNum: IntArray? = null
        var workingSpace = WorkingColorSpace.SRGB

        for (i in 0 until entryCount) {
            val base = ifdOffset + 2 + i * 12
            val tag = buf.getShort(base).toInt() and 0xFFFF
            val type = buf.getShort(base + 2).toInt() and 0xFFFF
            val count = buf.getInt(base + 4)
            val valOrOff = buf.getInt(base + 8)

            when (tag) {
                TAG_IMAGE_WIDTH -> width = readScalarInt(type, valOrOff)
                TAG_IMAGE_LENGTH -> height = readScalarInt(type, valOrOff)
                TAG_SAMPLES_PER_PIXEL -> samplesPerPixel = readScalarInt(type, valOrOff)
                TAG_COMPRESSION -> compression = readScalarInt(type, valOrOff)
                TAG_PHOTOMETRIC_INTERPRETATION -> photometric = readScalarInt(type, valOrOff)
                TAG_ROWS_PER_STRIP -> rowsPerStrip = readScalarInt(type, valOrOff)
                TAG_BITS_PER_SAMPLE -> bitsPerSample = readShortArray(buf, bytes.size, type, count, valOrOff)
                TAG_STRIP_OFFSETS -> stripOffsets = readIntArray(buf, bytes.size, type, count, valOrOff)
                TAG_STRIP_BYTE_COUNTS -> stripByteCounts = readIntArray(buf, bytes.size, type, count, valOrOff)
                TAG_MAKE -> make = readAscii(bytes, count, valOrOff)
                TAG_MODEL -> model = readAscii(bytes, count, valOrOff)
                TAG_SOFTWARE -> software = readAscii(bytes, count, valOrOff)
                TAG_DATE_TIME -> dateTime = readAscii(bytes, count, valOrOff)
                TAG_UNIQUE_CAMERA_MODEL -> uniqueModel = readAscii(bytes, count, valOrOff)
                TAG_DNG_VERSION -> if (count == 4) {
                    dngVersion = intArrayOf(
                        valOrOff and 0xFF,
                        (valOrOff ushr 8) and 0xFF,
                        (valOrOff ushr 16) and 0xFF,
                        (valOrOff ushr 24) and 0xFF,
                    )
                }
                TAG_COLOR_MATRIX_1 -> {
                    if (type == TIFF_TYPE_SRATIONAL && count == 9 &&
                        valOrOff > 0 && valOrOff + 9 * 8 <= bytes.size
                    ) {
                        val nums = IntArray(9)
                        for (k in 0 until 9) {
                            val num = buf.getInt(valOrOff + k * 8)
                            val den = buf.getInt(valOrOff + k * 8 + 4).takeIf { it != 0 } ?: 1
                            nums[k] = ((num.toDouble() / den.toDouble()) * MATRIX_SCALE).roundToInt()
                        }
                        colorMatrixNum = nums
                        val m0 = nums[0].toFloat() / MATRIX_SCALE.toFloat()
                        if (abs(m0 - XYZ_TO_LINEAR_DISPLAY_P3[0]) < 0.25f) {
                            workingSpace = WorkingColorSpace.DISPLAY_P3
                        }
                    }
                }
                TAG_AS_SHOT_NEUTRAL -> {
                    if ((type == TIFF_TYPE_RATIONAL || type == TIFF_TYPE_SRATIONAL) && count == 3 &&
                        valOrOff > 0 && valOrOff + 3 * 8 <= bytes.size
                    ) {
                        asShotNeutralNum = IntArray(3) { k ->
                            val num = buf.getInt(valOrOff + k * 8)
                            val den = buf.getInt(valOrOff + k * 8 + 4).takeIf { it != 0 } ?: 1
                            ((num.toDouble() / den.toDouble()) * MATRIX_SCALE).roundToInt()
                        }
                    }
                }
            }
        }

        if (width <= 0 || height <= 0) return null
        if (rowsPerStrip <= 0) rowsPerStrip = height
        return LinearDngHeader(
            width = width,
            height = height,
            samplesPerPixel = samplesPerPixel,
            bitsPerSample = bitsPerSample,
            compression = compression,
            photometricInterpretation = photometric,
            rowsPerStrip = rowsPerStrip,
            stripOffsets = stripOffsets,
            stripByteCounts = stripByteCounts,
            workingColorSpace = workingSpace,
            dngVersion = dngVersion,
            uniqueCameraModel = uniqueModel,
            make = make,
            model = model,
            software = software,
            dateTime = dateTime,
            colorMatrix1Num = colorMatrixNum,
            asShotNeutralNum = asShotNeutralNum,
        )
    }

    private fun readScalarInt(type: Int, raw: Int): Int =
        if (type == TIFF_TYPE_SHORT) raw and 0xFFFF else raw

    private fun readShortArray(buf: ByteBuffer, totalSize: Int, type: Int, count: Int, valOrOff: Int): IntArray {
        if (count <= 0) return IntArray(0)
        if (type == TIFF_TYPE_SHORT && count <= 2) {
            return IntArray(count) { i -> (valOrOff ushr (i * 16)) and 0xFFFF }
        }
        if (valOrOff <= 0 || valOrOff + count * 2 > totalSize) return IntArray(0)
        return IntArray(count) { i -> buf.getShort(valOrOff + i * 2).toInt() and 0xFFFF }
    }

    private fun readIntArray(buf: ByteBuffer, totalSize: Int, type: Int, count: Int, valOrOff: Int): IntArray {
        if (count <= 0) return IntArray(0)
        if (count == 1) return intArrayOf(readScalarInt(type, valOrOff))
        val elemBytes = if (type == TIFF_TYPE_SHORT) 2 else 4
        if (valOrOff <= 0 || valOrOff + count * elemBytes > totalSize) return IntArray(0)
        return IntArray(count) { i ->
            if (elemBytes == 2) buf.getShort(valOrOff + i * 2).toInt() and 0xFFFF else buf.getInt(valOrOff + i * 4)
        }
    }

    private fun readAscii(bytes: ByteArray, count: Int, valOrOff: Int): String? {
        if (count <= 0) return null
        if (count <= 4) {
            val inline = ByteArray(count) { i -> ((valOrOff ushr (i * 8)) and 0xFF).toByte() }
            return inline.toString(Charsets.US_ASCII).trimEnd('\u0000')
        }
        if (valOrOff <= 0 || valOrOff + count > bytes.size) return null
        return String(bytes, valOrOff, count, Charsets.US_ASCII).trimEnd('\u0000')
    }

    private fun computeBoundedSize(srcW: Int, srcH: Int, maxEdgePx: Int): Pair<Int, Int> {
        val longEdge = max(srcW, srcH)
        if (longEdge <= maxEdgePx) return srcW to srcH
        val scale = maxEdgePx.toDouble() / longEdge.toDouble()
        val dstW = (srcW * scale).roundToInt().coerceAtLeast(1)
        val dstH = (srcH * scale).roundToInt().coerceAtLeast(1)
        return dstW to dstH
    }

    private fun readBoundedPrefix(input: InputStream, maxBytes: Int): ByteArray? {
        val out = ByteArrayOutputStream(minOf(16 * 1024, maxBytes))
        val chunk = ByteArray(8192)
        var total = 0
        while (total < maxBytes) {
            val read = input.read(chunk, 0, minOf(chunk.size, maxBytes - total))
            if (read <= 0) break
            out.write(chunk, 0, read)
            total += read
        }
        return out.toByteArray().takeIf { it.isNotEmpty() }
    }

    private fun readFully(input: InputStream, dst: ByteArray, length: Int): Boolean {
        var readTotal = 0
        while (readTotal < length) {
            val n = input.read(dst, readTotal, length - readTotal)
            if (n <= 0) return false
            readTotal += n
        }
        return true
    }

    private fun skipFully(
        input: InputStream,
        bytesToSkip: Long,
        skipScratch: ByteArray,
    ): Boolean {
        var remaining = bytesToSkip
        while (remaining > 0L) {
            val skipped = input.skip(remaining)
            if (skipped > 0L) {
                remaining -= skipped
            } else {
                val n = input.read(skipScratch, 0, minOf(skipScratch.size.toLong(), remaining).toInt())
                if (n <= 0) return false
                remaining -= n
            }
        }
        return true
    }

    private class IfdSpecEntry(
        val tag: Int,
        val type: Int,
        val count: Int,
        val inlineVal: Int = 0,
        var externalBytes: ByteArray? = null,
        var resolvedValueOrOffset: Int = 0,
    )

    private fun asciiIfdEntry(tag: Int, asciiWithNull: ByteArray): IfdSpecEntry {
        return if (asciiWithNull.size <= 4) {
            var packed = 0
            for (i in asciiWithNull.indices) {
                packed = packed or ((asciiWithNull[i].toInt() and 0xFF) shl (i * 8))
            }
            IfdSpecEntry(tag = tag, type = TIFF_TYPE_ASCII, count = asciiWithNull.size, inlineVal = packed)
        } else {
            IfdSpecEntry(tag = tag, type = TIFF_TYPE_ASCII, count = asciiWithNull.size, externalBytes = asciiWithNull)
        }
    }

    private fun String.toNullTerminatedAscii(): ByteArray {
        val raw = toByteArray(Charsets.US_ASCII)
        return ByteArray(raw.size + 1).also {
            System.arraycopy(raw, 0, it, 0, raw.size)
        }
    }

    private fun packFourBytes(b0: Int, b1: Int, b2: Int, b3: Int): Int =
        (b0 and 0xFF) or ((b1 and 0xFF) shl 8) or ((b2 and 0xFF) shl 16) or ((b3 and 0xFF) shl 24)

    private fun shortsToLittleEndianBytes(values: ShortArray): ByteArray {
        val buf = ByteBuffer.allocate(values.size * 2).order(ByteOrder.LITTLE_ENDIAN)
        values.forEach { buf.putShort(it) }
        return buf.array()
    }

    private fun intsToLittleEndianBytes(values: IntArray): ByteArray {
        val buf = ByteBuffer.allocate(values.size * 4).order(ByteOrder.LITTLE_ENDIAN)
        values.forEach { buf.putInt(it) }
        return buf.array()
    }

    private fun matrixToSrationalBytes(matrix: FloatArray): ByteArray {
        val buf = ByteBuffer.allocate(matrix.size * 8).order(ByteOrder.LITTLE_ENDIAN)
        for (v in matrix) {
            buf.putInt((v * MATRIX_SCALE).roundToInt())
            buf.putInt(MATRIX_SCALE)
        }
        return buf.array()
    }
}
