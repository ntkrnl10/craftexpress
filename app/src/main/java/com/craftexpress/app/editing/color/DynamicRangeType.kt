package com.craftexpress.app.editing.color

/**
 * Dynamic range classification of an imported or exported photograph.
 */
enum class DynamicRangeType(val label: String) {
    SDR_8BIT("8-bit SDR"),
    ULTRA_HDR_GAINMAP("Ultra HDR • Gainmap"),
    HDR_10BIT("10-bit HDR"),
    ;

    val isHdr: Boolean
        get() = this != SDR_8BIT

    companion object {
        fun fromStorageName(value: String?): DynamicRangeType {
            if (value.isNullOrBlank()) return SDR_8BIT
            return entries.firstOrNull { it.name == value } ?: SDR_8BIT
        }
    }
}
