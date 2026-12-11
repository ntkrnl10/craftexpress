package com.craftexpress.app.editing.color

import java.util.Locale

/**
 * Format and header helpers for RAW (.dng) and HDR/Ultra HDR identification without allocations.
 */
object MediaFormatDetector {

    private val RAW_MIME_TYPES = setOf(
        "image/x-adobe-dng",
        "image/dng",
        "image/x-dcraw",
        "image/tiff",
    )

    private val HDR_XMP_MARKERS = arrayOf(
        "hdrgm:Version",
        "hdrgm:",
        "GainMap",
        "http://ns.adobe.com/hdr-gain-map/1.0/",
        "urn:iso:std:iso:ts:21496:-1",
    )

    fun isDngSource(
        mimeType: String? = null,
        displayName: String? = null,
        uriString: String? = null,
    ): Boolean {
        val normalizedMime = mimeType?.trim()?.lowercase(Locale.ROOT)
        if (normalizedMime == "image/x-adobe-dng" || normalizedMime == "image/dng") {
            return true
        }
        val nameLower = displayName?.trim()?.lowercase(Locale.ROOT)
        if (nameLower != null && nameLower.endsWith(".dng")) {
            return true
        }
        val uriPathLower = uriString
            ?.substringBefore('?')
            ?.substringBefore('#')
            ?.trim()
            ?.lowercase(Locale.ROOT)
        return uriPathLower != null && uriPathLower.endsWith(".dng")
    }

    fun isSupportedImageSource(
        mimeType: String? = null,
        displayName: String? = null,
        uriString: String? = null,
    ): Boolean {
        if (isDngSource(mimeType = mimeType, displayName = displayName, uriString = uriString)) {
            return true
        }
        val normalizedMime = mimeType?.trim()?.lowercase(Locale.ROOT) ?: return false
        return normalizedMime.startsWith("image/") || normalizedMime in RAW_MIME_TYPES
    }

    fun normalizeMimeType(
        mimeType: String?,
        displayName: String? = null,
        uriString: String? = null,
    ): String? {
        if (isDngSource(mimeType = mimeType, displayName = displayName, uriString = uriString)) {
            return "image/x-adobe-dng"
        }
        return mimeType
    }

    /**
     * Scans a bounded header/XMP byte buffer (e.g., first 64 KB of a JPEG/HEIC stream)
     * for Ultra HDR Gainmap markers so library scanning stays fast on 4 GB RAM devices.
     */
    fun containsGainmapXmpHeader(headerBytes: ByteArray, length: Int = headerBytes.size): Boolean {
        if (length <= 0) return false
        val safeLength = length.coerceAtMost(headerBytes.size)
        val ascii = String(headerBytes, 0, safeLength, Charsets.ISO_8859_1)
        for (marker in HDR_XMP_MARKERS) {
            if (ascii.contains(marker, ignoreCase = false)) {
                return true
            }
        }
        return false
    }
}
