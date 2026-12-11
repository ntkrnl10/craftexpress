package com.craftexpress.app.editing.export

enum class ExportFormat(
    val displayName: String,
    val mimeType: String,
    val extension: String,
    val supportsQuality: Boolean,
    val supportsAlpha: Boolean,
) {
    JPEG(
        displayName = "JPEG",
        mimeType = "image/jpeg",
        extension = "jpg",
        supportsQuality = true,
        supportsAlpha = false,
    ),
    PNG(
        displayName = "PNG",
        mimeType = "image/png",
        extension = "png",
        supportsQuality = false,
        supportsAlpha = true,
    ),
    WEBP(
        displayName = "WEBP",
        mimeType = "image/webp",
        extension = "webp",
        supportsQuality = true,
        supportsAlpha = true,
    ),
    DNG(
        displayName = "RAW (DNG)",
        mimeType = "image/x-adobe-dng",
        extension = "dng",
        supportsQuality = false,
        supportsAlpha = false,
    ),
}
