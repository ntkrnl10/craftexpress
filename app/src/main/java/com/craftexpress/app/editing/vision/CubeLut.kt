package com.craftexpress.app.editing.vision

import java.io.BufferedReader
import java.io.StringReader
import kotlin.math.floor

/**
 * Immutable 3D LUT stored in a single flat primitive [FloatArray] (`size^3 * 3`, zero boxed objects)
 * in standard Adobe `.cube` R-fastest, G-middle, B-slowest lattice order.
 */
class CubeLut(
    val title: String,
    val size: Int,
    val domainMinR: Float = 0f,
    val domainMinG: Float = 0f,
    val domainMinB: Float = 0f,
    val domainMaxR: Float = 1f,
    val domainMaxG: Float = 1f,
    val domainMaxB: Float = 1f,
    val data: FloatArray,
) {
    private val maxIndex = size - 1
    private val invSpanR = 1f / (domainMaxR - domainMinR).coerceAtLeast(1e-5f)
    private val invSpanG = 1f / (domainMaxG - domainMinG).coerceAtLeast(1e-5f)
    private val invSpanB = 1f / (domainMaxB - domainMinB).coerceAtLeast(1e-5f)

    init {
        require(size in MIN_LUT_SIZE..MAX_LUT_SIZE) {
            "Unsupported 3D LUT size: $size (must be in $MIN_LUT_SIZE..$MAX_LUT_SIZE)"
        }
        val expected = size * size * size * 3
        require(data.size == expected) {
            "Expected $expected floats for $size^3 LUT, got ${data.size}"
        }
    }

    /**
     * Zero-allocation trilinear LUT lookup blended by [strength] (`0f..1f`) into [outRgb].
     */
    fun sampleTrilinear(
        rIn: Float,
        gIn: Float,
        bIn: Float,
        strength: Float,
        outRgb: FloatArray,
    ) {
        val r = rIn.coerceIn(0f, 1f)
        val g = gIn.coerceIn(0f, 1f)
        val b = bIn.coerceIn(0f, 1f)
        val t = strength.coerceIn(0f, 1f)
        if (t <= 0f) {
            outRgb[0] = r
            outRgb[1] = g
            outRgb[2] = b
            return
        }

        val fx = ((r - domainMinR) * invSpanR).coerceIn(0f, 1f) * maxIndex
        val fy = ((g - domainMinG) * invSpanG).coerceIn(0f, 1f) * maxIndex
        val fz = ((b - domainMinB) * invSpanB).coerceIn(0f, 1f) * maxIndex

        val x0 = floor(fx).toInt().coerceIn(0, maxIndex)
        val y0 = floor(fy).toInt().coerceIn(0, maxIndex)
        val z0 = floor(fz).toInt().coerceIn(0, maxIndex)
        val x1 = (x0 + 1).coerceAtMost(maxIndex)
        val y1 = (y0 + 1).coerceAtMost(maxIndex)
        val z1 = (z0 + 1).coerceAtMost(maxIndex)

        val dx = fx - x0
        val dy = fy - y0
        val dz = fz - z0

        val strideZ = size * size
        val z0Offset = z0 * strideZ
        val z1Offset = z1 * strideZ
        val y0Offset = y0 * size
        val y1Offset = y1 * size

        val i000 = (z0Offset + y0Offset + x0) * 3
        val i100 = (z0Offset + y0Offset + x1) * 3
        val i010 = (z0Offset + y1Offset + x0) * 3
        val i110 = (z0Offset + y1Offset + x1) * 3
        val i001 = (z1Offset + y0Offset + x0) * 3
        val i101 = (z1Offset + y0Offset + x1) * 3
        val i011 = (z1Offset + y1Offset + x0) * 3
        val i111 = (z1Offset + y1Offset + x1) * 3

        val lutR = trilinearChannel(0, i000, i100, i010, i110, i001, i101, i011, i111, dx, dy, dz)
        val lutG = trilinearChannel(1, i000, i100, i010, i110, i001, i101, i011, i111, dx, dy, dz)
        val lutB = trilinearChannel(2, i000, i100, i010, i110, i001, i101, i011, i111, dx, dy, dz)

        outRgb[0] = (r + (lutR - r) * t).coerceIn(0f, 1f)
        outRgb[1] = (g + (lutG - g) * t).coerceIn(0f, 1f)
        outRgb[2] = (b + (lutB - b) * t).coerceIn(0f, 1f)
    }

    @Suppress("NOTHING_TO_INLINE")
    private inline fun trilinearChannel(
        ch: Int,
        i000: Int,
        i100: Int,
        i010: Int,
        i110: Int,
        i001: Int,
        i101: Int,
        i011: Int,
        i111: Int,
        dx: Float,
        dy: Float,
        dz: Float,
    ): Float {
        val c00 = data[i000 + ch] + (data[i100 + ch] - data[i000 + ch]) * dx
        val c10 = data[i010 + ch] + (data[i110 + ch] - data[i010 + ch]) * dx
        val c01 = data[i001 + ch] + (data[i101 + ch] - data[i001 + ch]) * dx
        val c11 = data[i011 + ch] + (data[i111 + ch] - data[i011 + ch]) * dx
        val c0 = c00 + (c10 - c00) * dy
        val c1 = c01 + (c11 - c01) * dy
        return c0 + (c1 - c0) * dz
    }

    companion object {
        const val MIN_LUT_SIZE = 2
        const val MAX_LUT_SIZE = 65
        const val DEFAULT_EXPORT_LUT_SIZE = 33
    }
}

/**
 * Streaming zero-regex `.cube` parser storing directly into a single flat primitive [FloatArray].
 */
object CubeLutParser {

    fun parse(
        text: String,
        fallbackTitle: String = "Custom LUT",
    ): CubeLut = BufferedReader(StringReader(text)).use { reader ->
        parse(reader, fallbackTitle)
    }

    fun parse(
        reader: BufferedReader,
        fallbackTitle: String = "Custom LUT",
    ): CubeLut {
        var title = fallbackTitle
        var lutSize = -1
        var minR = 0f
        var minG = 0f
        var minB = 0f
        var maxR = 1f
        var maxG = 1f
        var maxB = 1f

        var data: FloatArray? = null
        var expectedTriplets = 0
        var writeFloatIdx = 0
        val tripletScratch = FloatArray(3)

        while (true) {
            val rawLine = reader.readLine() ?: break
            val commentIdx = rawLine.indexOf('#')
            val line = (if (commentIdx >= 0) rawLine.substring(0, commentIdx) else rawLine).trim()
            if (line.isEmpty()) continue

            when {
                line.startsWith("TITLE", ignoreCase = true) -> {
                    val rest = line.substring(5).trim()
                    if (rest.isNotEmpty()) {
                        title = rest.trim().removeSurrounding("\"").trim().ifEmpty { fallbackTitle }
                    }
                }
                line.startsWith("LUT_3D_SIZE", ignoreCase = true) -> {
                    if (lutSize != -1) {
                        throw IllegalArgumentException("Duplicate LUT_3D_SIZE declaration")
                    }
                    val sizeToken = line.substring(11).trim()
                    val parsedSize = sizeToken.toIntOrNull()
                        ?: throw IllegalArgumentException("Invalid LUT_3D_SIZE '$sizeToken'")
                    if (parsedSize !in CubeLut.MIN_LUT_SIZE..CubeLut.MAX_LUT_SIZE) {
                        throw IllegalArgumentException("Unsupported LUT_3D_SIZE $parsedSize")
                    }
                    lutSize = parsedSize
                    expectedTriplets = parsedSize * parsedSize * parsedSize
                    data = FloatArray(expectedTriplets * 3)
                }
                line.startsWith("LUT_1D_SIZE", ignoreCase = true) -> {
                    throw IllegalArgumentException("1D LUT files are not supported")
                }
                line.startsWith("DOMAIN_MIN", ignoreCase = true) -> {
                    parseTriplet(line, startIndex = 10, out = tripletScratch)
                    minR = tripletScratch[0]
                    minG = tripletScratch[1]
                    minB = tripletScratch[2]
                }
                line.startsWith("DOMAIN_MAX", ignoreCase = true) -> {
                    parseTriplet(line, startIndex = 10, out = tripletScratch)
                    maxR = tripletScratch[0]
                    maxG = tripletScratch[1]
                    maxB = tripletScratch[2]
                }
                else -> {
                    val target = data
                        ?: throw IllegalArgumentException("LUT data appeared before LUT_3D_SIZE header")
                    if (writeFloatIdx >= target.size) {
                        throw IllegalArgumentException("Extra LUT entries exceed ${expectedTriplets} entries")
                    }
                    parseTriplet(line, startIndex = 0, out = tripletScratch)
                    target[writeFloatIdx] = tripletScratch[0]
                    target[writeFloatIdx + 1] = tripletScratch[1]
                    target[writeFloatIdx + 2] = tripletScratch[2]
                    writeFloatIdx += 3
                }
            }
        }

        val finalData = data
            ?: throw IllegalArgumentException("Missing LUT_3D_SIZE header")
        if (writeFloatIdx != finalData.size) {
            throw IllegalArgumentException(
                "Incomplete .cube LUT: expected $expectedTriplets triplets, parsed ${writeFloatIdx / 3}",
            )
        }
        return CubeLut(
            title = title,
            size = lutSize,
            domainMinR = minR,
            domainMinG = minG,
            domainMinB = minB,
            domainMaxR = maxR,
            domainMaxG = maxG,
            domainMaxB = maxB,
            data = finalData,
        )
    }

    private fun parseTriplet(
        line: String,
        startIndex: Int,
        out: FloatArray,
    ) {
        var pos = startIndex
        val len = line.length
        for (c in 0 until 3) {
            while (pos < len && line[pos].isWhitespace()) pos++
            if (pos >= len) {
                throw IllegalArgumentException("Malformed RGB triplet line: '$line'")
            }
            val tokenStart = pos
            while (pos < len && !line[pos].isWhitespace()) pos++
            val token = line.substring(tokenStart, pos)
            val parsed = token.toFloatOrNull()
                ?: throw IllegalArgumentException("Invalid float '$token' in .cube line '$line'")
            if (!parsed.isFinite()) {
                throw IllegalArgumentException("Non-finite float in .cube file")
            }
            out[c] = parsed
        }
        while (pos < len && line[pos].isWhitespace()) pos++
        if (pos < len) {
            throw IllegalArgumentException("Unexpected trailing tokens in triplet line: '$line'")
        }
    }
}
