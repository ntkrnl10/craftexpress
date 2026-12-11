package com.craftexpress.app.editing.export

/**
 * Dynamic range target for exported images.
 */
enum class ExportDynamicRange(val label: String) {
    SDR_8BIT("8-bit SDR"),
    ULTRA_HDR("Ultra HDR"),
    HDR_10BIT("10-bit HDR"),
}

data class HdrExportCapability(
    val ultraHdrSupported: Boolean,
    val hdr10BitHeicSupported: Boolean,
)
