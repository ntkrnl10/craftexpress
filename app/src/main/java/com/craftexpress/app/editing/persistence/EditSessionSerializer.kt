package com.craftexpress.app.editing.persistence

import com.craftexpress.app.editing.curve.CurvePoint
import com.craftexpress.app.editing.curve.ToneCurveAdjustments
import com.craftexpress.app.editing.curve.ToneCurveChannel
import com.craftexpress.app.editing.depth.BokehApertureShape
import com.craftexpress.app.editing.depth.LensBlurAdjustments
import com.craftexpress.app.editing.detail.DetailAdjustments
import com.craftexpress.app.editing.effects.EffectsAdjustments
import com.craftexpress.app.editing.face.FaceReshapeAdjustments
import com.craftexpress.app.editing.frame.PhotoFrameAdjustments
import com.craftexpress.app.editing.frame.PhotoFrameStyle
import com.craftexpress.app.editing.geometry.AspectRatioPreset
import com.craftexpress.app.editing.geometry.CropRect
import com.craftexpress.app.editing.geometry.GeometryAdjustments
import com.craftexpress.app.editing.grading.ColorGradingAdjustments
import com.craftexpress.app.editing.grading.ColorGradingZone
import com.craftexpress.app.editing.grading.ColorWheelAdjustment
import com.craftexpress.app.editing.hsl.HslAdjustments
import com.craftexpress.app.editing.hsl.HslBandAdjustment
import com.craftexpress.app.editing.hsl.HslColorBand
import com.craftexpress.app.editing.masking.LocalMaskAdjustments
import com.craftexpress.app.editing.masking.LuminanceRangeMask
import com.craftexpress.app.editing.masking.MaskPromptPoint
import com.craftexpress.app.editing.masking.MaskRefinementStroke
import com.craftexpress.app.editing.masking.MaskSourceMode
import com.craftexpress.app.editing.masking.MaskTarget
import com.craftexpress.app.editing.masking.MaskingAdjustments
import com.craftexpress.app.editing.model.AdjustmentParameter
import com.craftexpress.app.editing.model.EditAdjustments
import com.craftexpress.app.editing.model.EditingSession
import com.craftexpress.app.editing.optics.OpticsAdjustments
import com.craftexpress.app.editing.retouch.BlemishHealSpot
import com.craftexpress.app.editing.retouch.NormalizedPoint
import com.craftexpress.app.editing.retouch.RedEyeSpot
import com.craftexpress.app.editing.retouch.RetouchAdjustments
import com.craftexpress.app.editing.retouch.SkinSmoothStroke
import com.craftexpress.app.editing.vision.HarmonixVisionAdjustments
import com.craftexpress.app.editing.vision.ReferenceColorStats
import com.craftexpress.app.editing.vision.VisionLookProfile
import com.craftexpress.app.editing.vision.VisionToneMapper
import com.craftexpress.app.editing.watermark.WatermarkAdjustments
import com.craftexpress.app.editing.watermark.WatermarkAnchor
import com.craftexpress.app.editing.watermark.WatermarkColorPreset
import com.craftexpress.app.editing.watermark.WatermarkMode
import com.craftexpress.app.editing.watermark.WatermarkTextStyle

/**
 * Pure Kotlin JSON serializer for [EditingSession] so persistence logic is
 * deterministic and unit-testable on the JVM without Android `org.json` stubs.
 */
object EditSessionSerializer {

    fun serialize(session: EditingSession): String {
        val validated = session.adjustments.validated()
        return buildString {
            append('{')
            append("\"schemaVersion\":").append(session.schemaVersion).append(',')
            append("\"photoId\":\"").append(escapeJson(session.photoId)).append("\",")
            append("\"updatedAtEpochMs\":").append(session.updatedAtEpochMs).append(',')
            appendAdjustmentsFields(this, validated, includeGeometry = true)
            append('}')
        }
    }

    internal fun appendAdjustmentsFields(
        sb: StringBuilder,
        validated: EditAdjustments,
        includeGeometry: Boolean,
        includeRetouch: Boolean = includeGeometry,
        includeMasking: Boolean = includeGeometry,
        includeFaceReshape: Boolean = includeGeometry,
        includeLensBlur: Boolean = includeGeometry,
    ) {
        with(sb) {
            append("\"adjustments\":{")
            AdjustmentParameter.entries.forEachIndexed { index, param ->
                if (index > 0) append(',')
                append('"').append(param.key).append("\":").append(validated[param])
            }
            append('}')
            if (includeGeometry && !validated.geometry.isIdentity) {
                val geo = validated.geometry
                append(",\"geometry\":{")
                append("\"rotationQuarterTurns\":").append(geo.normalizedQuarterTurns).append(',')
                append("\"straightenDegrees\":").append(geo.straightenDegrees).append(',')
                append("\"flipHorizontal\":").append(geo.flipHorizontal).append(',')
                append("\"flipVertical\":").append(geo.flipVertical).append(',')
                append("\"cropLeft\":").append(geo.cropRect.left).append(',')
                append("\"cropTop\":").append(geo.cropRect.top).append(',')
                append("\"cropRight\":").append(geo.cropRect.right).append(',')
                append("\"cropBottom\":").append(geo.cropRect.bottom).append(',')
                append("\"aspectRatioPreset\":\"").append(escapeJson(geo.aspectRatioPreset.key)).append("\",")
                append("\"aspectRatioInverted\":").append(geo.aspectRatioInverted).append(',')
                append("\"verticalPerspective\":").append(geo.verticalPerspective).append(',')
                append("\"horizontalPerspective\":").append(geo.horizontalPerspective)
                append('}')
            }
            if (!validated.toneCurves.isIdentity) {
                val curves = validated.toneCurves
                append(",\"toneCurves\":{")
                var firstChannel = true
                for (channel in ToneCurveChannel.entries) {
                    if (curves.isChannelIdentity(channel)) continue
                    if (!firstChannel) append(',')
                    firstChannel = false
                    append('"').append(channel.key).append("\":[")
                    curves[channel].forEachIndexed { ptIdx, pt ->
                        if (ptIdx > 0) append(',')
                        append('[').append(pt.x).append(',').append(pt.y).append(']')
                    }
                    append(']')
                }
                append('}')
            }
            if (!validated.hsl.isIdentity) {
                val hsl = validated.hsl
                append(",\"hsl\":{")
                var firstBand = true
                for (band in HslColorBand.entries) {
                    val bAdj = hsl[band]
                    if (bAdj.isDefault) continue
                    if (!firstBand) append(',')
                    firstBand = false
                    append('"').append(band.key).append("\":{")
                    append("\"h\":").append(bAdj.hue).append(',')
                    append("\"s\":").append(bAdj.saturation).append(',')
                    append("\"l\":").append(bAdj.luminance)
                    append('}')
                }
                append('}')
            }
            if (!validated.colorGrading.isIdentity) {
                val grading = validated.colorGrading
                append(",\"colorGrading\":{")
                for (zone in ColorGradingZone.entries) {
                    val wheel = grading[zone]
                    if (wheel.isIdentity) continue
                    append('"').append(zone.key).append("\":{")
                    append("\"h\":").append(wheel.hue).append(',')
                    append("\"s\":").append(wheel.saturation).append(',')
                    append("\"l\":").append(wheel.luminance)
                    append("},")
                }
                append("\"blending\":").append(grading.blending).append(',')
                append("\"balance\":").append(grading.balance)
                append('}')
            }
            if (!validated.detail.isIdentity) {
                val det = validated.detail
                append(",\"detail\":{")
                append("\"sharpening\":").append(det.sharpening).append(',')
                append("\"sharpeningRadius\":").append(det.sharpeningRadius).append(',')
                append("\"sharpeningMasking\":").append(det.sharpeningMasking).append(',')
                append("\"luminanceNoiseReduction\":").append(det.luminanceNoiseReduction).append(',')
                append("\"colorNoiseReduction\":").append(det.colorNoiseReduction)
                append('}')
            }
            if (!validated.effects.isIdentity) {
                val fx = validated.effects
                append(",\"effects\":{")
                append("\"texture\":").append(fx.texture).append(',')
                append("\"clarity\":").append(fx.clarity).append(',')
                append("\"dehaze\":").append(fx.dehaze).append(',')
                append("\"vignetteAmount\":").append(fx.vignetteAmount).append(',')
                append("\"vignetteMidpoint\":").append(fx.vignetteMidpoint).append(',')
                append("\"vignetteFeather\":").append(fx.vignetteFeather).append(',')
                append("\"grainAmount\":").append(fx.grainAmount).append(',')
                append("\"grainSize\":").append(fx.grainSize).append(',')
                append("\"glowAmount\":").append(fx.glowAmount).append(',')
                append("\"glowRadius\":").append(fx.glowRadius)
                append('}')
            }
            if (!validated.optics.isIdentity) {
                val op = validated.optics
                append(",\"optics\":{")
                append("\"removeChromaticAberration\":").append(op.removeChromaticAberration).append(',')
                append("\"defringeAmount\":").append(op.defringeAmount).append(',')
                append("\"enableLensCorrection\":").append(op.enableLensCorrection).append(',')
                append("\"distortion\":").append(op.distortion).append(',')
                append("\"lensVignette\":").append(op.lensVignette)
                append('}')
            }
            if (includeRetouch && !validated.retouch.isDefault) {
                val ret = validated.retouch
                append(",\"retouch\":{")
                append("\"healSpots\":[")
                ret.healSpots.forEachIndexed { index, spot ->
                    if (index > 0) append(',')
                    append("{\"id\":\"").append(escapeJson(spot.id)).append("\",")
                    append("\"targetX\":").append(spot.target.x).append(',')
                    append("\"targetY\":").append(spot.target.y).append(',')
                    append("\"sourceX\":").append(spot.source.x).append(',')
                    append("\"sourceY\":").append(spot.source.y).append(',')
                    append("\"radius\":").append(spot.radius).append(',')
                    append("\"feather\":").append(spot.feather).append(',')
                    append("\"opacity\":").append(spot.opacity).append('}')
                }
                append("],\"redEyeSpots\":[")
                ret.redEyeSpots.forEachIndexed { index, spot ->
                    if (index > 0) append(',')
                    append("{\"id\":\"").append(escapeJson(spot.id)).append("\",")
                    append("\"centerX\":").append(spot.center.x).append(',')
                    append("\"centerY\":").append(spot.center.y).append(',')
                    append("\"radius\":").append(spot.radius).append(',')
                    append("\"darken\":").append(spot.darken).append('}')
                }
                append("],\"smoothStrokes\":[")
                ret.smoothStrokes.forEachIndexed { index, stroke ->
                    if (index > 0) append(',')
                    append("{\"id\":\"").append(escapeJson(stroke.id)).append("\",")
                    append("\"radius\":").append(stroke.radius).append(',')
                    append("\"amount\":").append(stroke.amount).append(',')
                    append("\"feather\":").append(stroke.feather).append(',')
                    append("\"points\":[")
                    stroke.points.forEachIndexed { ptIndex, pt ->
                        if (ptIndex > 0) append(',')
                        append("{\"x\":").append(pt.x).append(",\"y\":").append(pt.y).append('}')
                    }
                    append("]}")
                }
                append("]}")
            }
            if (includeFaceReshape && !validated.faceReshape.isDefault) {
                val face = validated.faceReshape
                append(",\"faceReshape\":{")
                append("\"eyeSize\":").append(face.eyeSize).append(',')
                append("\"noseSlim\":").append(face.noseSlim).append(',')
                append("\"jawSlim\":").append(face.jawSlim).append(',')
                append("\"lipFullness\":").append(face.lipFullness).append(',')
                append("\"faceIndex\":").append(face.faceIndex)
                append('}')
            }
            if (includeMasking && !validated.masking.isDefault) {
                val mask = validated.masking
                val luma = mask.luminanceRange
                val adj = mask.adjustments
                append(",\"masking\":{")
                append("\"enabled\":").append(mask.enabled).append(',')
                append("\"target\":\"").append(escapeJson(mask.target.key)).append("\",")
                append("\"sourceMode\":\"").append(escapeJson(mask.sourceMode.key)).append("\",")
                append("\"promptPoints\":[")
                mask.promptPoints.forEachIndexed { idx, pt ->
                    if (idx > 0) append(',')
                    append("{\"x\":").append(pt.x).append(",\"y\":").append(pt.y)
                    append(",\"positive\":").append(pt.positive).append('}')
                }
                append("],\"refinementStrokes\":[")
                mask.refinementStrokes.forEachIndexed { idx, stroke ->
                    if (idx > 0) append(',')
                    append("{\"id\":\"").append(escapeJson(stroke.id)).append("\",")
                    append("\"radius\":").append(stroke.radius).append(',')
                    append("\"feather\":").append(stroke.feather).append(',')
                    append("\"erase\":").append(stroke.erase).append(',')
                    append("\"points\":[")
                    stroke.points.forEachIndexed { ptIdx, pt ->
                        if (ptIdx > 0) append(',')
                        append("{\"x\":").append(pt.x).append(",\"y\":").append(pt.y).append('}')
                    }
                    append("]}")
                }
                append("],")
                append("\"feather\":").append(mask.feather).append(',')
                append("\"luminanceRange\":{")
                append("\"enabled\":").append(luma.enabled).append(',')
                append("\"minLuma\":").append(luma.minLuma).append(',')
                append("\"maxLuma\":").append(luma.maxLuma).append(',')
                append("\"feather\":").append(luma.feather).append("},")
                append("\"adjustments\":{")
                append("\"exposure\":").append(adj.exposure).append(',')
                append("\"contrast\":").append(adj.contrast).append(',')
                append("\"highlights\":").append(adj.highlights).append(',')
                append("\"shadows\":").append(adj.shadows).append(',')
                append("\"temperature\":").append(adj.temperature).append(',')
                append("\"saturation\":").append(adj.saturation).append(',')
                append("\"blurAmount\":").append(adj.blurAmount).append('}')
                append('}')
            }
            if (!validated.vision.isDefault) {
                val vis = validated.vision
                append(",\"vision\":{")
                append("\"toneMapper\":\"").append(escapeJson(vis.toneMapper.key)).append("\",")
                append("\"lookProfile\":\"").append(escapeJson(vis.lookProfile.key)).append("\",")
                append("\"lookStrength\":").append(vis.lookStrength).append(',')
                append("\"highlightRollOff\":").append(vis.highlightRollOff).append(',')
                append("\"halationIntensity\":").append(vis.halationIntensity).append(',')
                append("\"halationThreshold\":").append(vis.halationThreshold).append(',')
                append("\"halationRadius\":").append(vis.halationRadius).append(',')
                append("\"referenceMatchStrength\":").append(vis.referenceMatchStrength)
                vis.referenceMatch?.let { ref ->
                    append(",\"referenceMatch\":{")
                    append("\"meanL\":").append(ref.meanL).append(',')
                    append("\"stdL\":").append(ref.stdL).append(',')
                    append("\"meanA\":").append(ref.meanA).append(',')
                    append("\"stdA\":").append(ref.stdA).append(',')
                    append("\"meanB\":").append(ref.meanB).append(',')
                    append("\"stdB\":").append(ref.stdB).append(',')
                    append("\"label\":\"").append(escapeJson(ref.label)).append("\"")
                    append('}')
                }
                if (vis.customLutId != null) {
                    append(",\"customLutId\":\"").append(escapeJson(vis.customLutId)).append("\",")
                    append("\"customLutStrength\":").append(vis.customLutStrength)
                    if (vis.customLutName != null) {
                        append(",\"customLutName\":\"").append(escapeJson(vis.customLutName)).append("\"")
                    }
                }
                append('}')
            }
            if (includeLensBlur && !validated.lensBlur.isDefault) {
                val lb = validated.lensBlur
                append(",\"lensBlur\":{")
                append("\"blurAmount\":").append(lb.blurAmount).append(',')
                append("\"focalDepth\":").append(lb.focalDepth).append(',')
                if (lb.focusPointX != null && lb.focusPointY != null) {
                    append("\"focusPointX\":").append(lb.focusPointX).append(',')
                    append("\"focusPointY\":").append(lb.focusPointY).append(',')
                }
                append("\"focusRange\":").append(lb.focusRange).append(',')
                append("\"bokehBoost\":").append(lb.bokehBoost).append(',')
                append("\"apertureShape\":\"").append(escapeJson(lb.apertureShape.key)).append('"')
                append('}')
            }
            if (validated.frame != PhotoFrameAdjustments.Default) {
                val fr = validated.frame
                append(",\"frame\":{")
                append("\"style\":\"").append(escapeJson(fr.style.key)).append("\",")
                append("\"showMetadata\":").append(fr.showMetadata)
                append('}')
            }
            if (validated.watermark != WatermarkAdjustments.Default) {
                val wm = validated.watermark
                append(",\"watermark\":{")
                append("\"mode\":\"").append(escapeJson(wm.mode.key)).append("\",")
                append("\"text\":\"").append(escapeJson(wm.text)).append("\",")
                append("\"textStyle\":\"").append(escapeJson(wm.textStyle.key)).append("\",")
                append("\"colorPreset\":\"").append(escapeJson(wm.colorPreset.key)).append("\",")
                if (wm.logoPath != null) {
                    append("\"logoPath\":\"").append(escapeJson(wm.logoPath)).append("\",")
                }
                if (wm.logoName != null) {
                    append("\"logoName\":\"").append(escapeJson(wm.logoName)).append("\",")
                }
                append("\"anchor\":\"").append(escapeJson(wm.anchor.key)).append("\",")
                append("\"sizePercent\":").append(wm.sizePercent).append(',')
                append("\"opacityPercent\":").append(wm.opacityPercent).append(',')
                append("\"marginPercent\":").append(wm.marginPercent)
                append('}')
            }
        }
    }

    fun deserialize(json: String): EditingSession {
        val root = readJsonObject(json)
        val photoId = (root["photoId"] as? String)?.takeIf { it.isNotBlank() }
            ?: throw IllegalArgumentException("Missing or blank photoId")

        val schemaVersion = (root["schemaVersion"] as? Number)?.toInt()
            ?: EditingSession.CURRENT_SCHEMA_VERSION
        val updatedAtEpochMs = (root["updatedAtEpochMs"] as? Number)?.toLong() ?: 0L

        return EditingSession(
            photoId = photoId,
            adjustments = parseAdjustmentsFields(root, includeGeometry = true),
            updatedAtEpochMs = updatedAtEpochMs,
            schemaVersion = schemaVersion,
        )
    }

    internal fun readJsonObject(json: String): Map<String, Any?> {
        val reader = JsonReader(json)
        return reader.readObject()
    }

    internal fun parseAdjustmentsFields(
        root: Map<String, Any?>,
        includeGeometry: Boolean,
        includeRetouch: Boolean = includeGeometry,
        includeMasking: Boolean = includeGeometry,
        includeFaceReshape: Boolean = includeGeometry,
        includeLensBlur: Boolean = includeGeometry,
    ): EditAdjustments {
        @Suppress("UNCHECKED_CAST")
        val adjustmentsMap = root["adjustments"] as? Map<String, Any?>
            ?: throw IllegalArgumentException("Missing adjustments object")

        var adjustments = EditAdjustments.Default
        for ((key, rawValue) in adjustmentsMap) {
            val parameter = AdjustmentParameter.fromKey(key) ?: continue
            val numeric = (rawValue as? Number)?.toFloat()
                ?: throw IllegalArgumentException("Invalid numeric value for adjustment '$key'")
            adjustments = adjustments.withValue(parameter, numeric)
        }

        val geometry = if (includeGeometry) {
            @Suppress("UNCHECKED_CAST")
            val geometryMap = root["geometry"] as? Map<String, Any?>
            if (geometryMap != null) parseGeometry(geometryMap) else GeometryAdjustments.Default
        } else {
            GeometryAdjustments.Default
        }

        @Suppress("UNCHECKED_CAST")
        val curvesMap = root["toneCurves"] as? Map<String, Any?>
        val toneCurves = if (curvesMap != null) {
            parseToneCurves(curvesMap)
        } else {
            ToneCurveAdjustments.Default
        }

        @Suppress("UNCHECKED_CAST")
        val hslMap = root["hsl"] as? Map<String, Any?>
        val hsl = if (hslMap != null) {
            parseHsl(hslMap)
        } else {
            HslAdjustments.Default
        }

        @Suppress("UNCHECKED_CAST")
        val gradingMap = root["colorGrading"] as? Map<String, Any?>
        val colorGrading = if (gradingMap != null) {
            parseColorGrading(gradingMap)
        } else {
            ColorGradingAdjustments.Default
        }

        @Suppress("UNCHECKED_CAST")
        val detailMap = root["detail"] as? Map<String, Any?>
        val detail = if (detailMap != null) {
            parseDetail(detailMap)
        } else {
            DetailAdjustments.Default
        }

        @Suppress("UNCHECKED_CAST")
        val effectsMap = root["effects"] as? Map<String, Any?>
        val effects = if (effectsMap != null) {
            parseEffects(effectsMap)
        } else {
            EffectsAdjustments.Default
        }

        @Suppress("UNCHECKED_CAST")
        val opticsMap = root["optics"] as? Map<String, Any?>
        val optics = if (opticsMap != null) {
            parseOptics(opticsMap)
        } else {
            OpticsAdjustments.Default
        }

        val retouch = if (includeRetouch) {
            @Suppress("UNCHECKED_CAST")
            val retouchMap = root["retouch"] as? Map<String, Any?>
            if (retouchMap != null) parseRetouch(retouchMap) else RetouchAdjustments.Default
        } else {
            RetouchAdjustments.Default
        }

        val faceReshape = if (includeFaceReshape) {
            @Suppress("UNCHECKED_CAST")
            val faceMap = root["faceReshape"] as? Map<String, Any?>
            if (faceMap != null) parseFaceReshape(faceMap) else FaceReshapeAdjustments.Default
        } else {
            FaceReshapeAdjustments.Default
        }

        val masking = if (includeMasking) {
            @Suppress("UNCHECKED_CAST")
            val maskingMap = root["masking"] as? Map<String, Any?>
            if (maskingMap != null) parseMasking(maskingMap) else MaskingAdjustments.Default
        } else {
            MaskingAdjustments.Default
        }

        @Suppress("UNCHECKED_CAST")
        val visionMap = root["vision"] as? Map<String, Any?>
        val vision = if (visionMap != null) {
            parseVision(visionMap)
        } else {
            HarmonixVisionAdjustments.Default
        }

        val lensBlur = if (includeLensBlur) {
            @Suppress("UNCHECKED_CAST")
            val lensBlurMap = root["lensBlur"] as? Map<String, Any?>
            if (lensBlurMap != null) parseLensBlur(lensBlurMap) else LensBlurAdjustments.Default
        } else {
            LensBlurAdjustments.Default
        }

        @Suppress("UNCHECKED_CAST")
        val frameMap = root["frame"] as? Map<String, Any?>
        val frame = if (frameMap != null) parseFrame(frameMap) else PhotoFrameAdjustments.Default

        @Suppress("UNCHECKED_CAST")
        val watermarkMap = root["watermark"] as? Map<String, Any?>
        val watermark = if (watermarkMap != null) parseWatermark(watermarkMap) else WatermarkAdjustments.Default

        return adjustments
            .withGeometry(geometry)
            .withToneCurves(toneCurves)
            .withHsl(hsl)
            .withColorGrading(colorGrading)
            .withDetail(detail)
            .withEffects(effects)
            .withOptics(optics)
            .withRetouch(retouch)
            .withFaceReshape(faceReshape)
            .withMasking(masking)
            .withVision(vision)
            .withLensBlur(lensBlur)
            .withFrame(frame)
            .withWatermark(watermark)
    }

    private fun parseFrame(map: Map<String, Any?>): PhotoFrameAdjustments =
        PhotoFrameAdjustments(
            style = PhotoFrameStyle.fromKey(map["style"] as? String),
            showMetadata = (map["showMetadata"] as? Boolean) ?: true,
        ).validated()

    private fun parseWatermark(map: Map<String, Any?>): WatermarkAdjustments =
        WatermarkAdjustments(
            mode = WatermarkMode.fromKey(map["mode"] as? String),
            text = (map["text"] as? String) ?: WatermarkAdjustments.DEFAULT_TEXT,
            textStyle = WatermarkTextStyle.fromKey(map["textStyle"] as? String),
            colorPreset = WatermarkColorPreset.fromKey(map["colorPreset"] as? String),
            logoPath = map["logoPath"] as? String,
            logoName = map["logoName"] as? String,
            anchor = WatermarkAnchor.fromKey(map["anchor"] as? String),
            sizePercent = (map["sizePercent"] as? Number)?.toFloat() ?: WatermarkAdjustments.DEFAULT_SIZE_PERCENT,
            opacityPercent = (map["opacityPercent"] as? Number)?.toFloat() ?: WatermarkAdjustments.DEFAULT_OPACITY_PERCENT,
            marginPercent = (map["marginPercent"] as? Number)?.toFloat() ?: WatermarkAdjustments.DEFAULT_MARGIN_PERCENT,
        ).validated()

    private fun parseLensBlur(map: Map<String, Any?>): LensBlurAdjustments =
        LensBlurAdjustments(
            blurAmount = (map["blurAmount"] as? Number)?.toFloat()
                ?: LensBlurAdjustments.DEFAULT_BLUR_AMOUNT,
            focalDepth = (map["focalDepth"] as? Number)?.toFloat()
                ?: LensBlurAdjustments.DEFAULT_FOCAL_DEPTH,
            focusPointX = (map["focusPointX"] as? Number)?.toFloat(),
            focusPointY = (map["focusPointY"] as? Number)?.toFloat(),
            focusRange = (map["focusRange"] as? Number)?.toFloat()
                ?: LensBlurAdjustments.DEFAULT_FOCUS_RANGE,
            bokehBoost = (map["bokehBoost"] as? Number)?.toFloat()
                ?: LensBlurAdjustments.DEFAULT_BOKEH_BOOST,
            apertureShape = BokehApertureShape.fromKey(map["apertureShape"] as? String),
        ).validated()

    @Suppress("UNCHECKED_CAST")
    private fun parseVision(map: Map<String, Any?>): HarmonixVisionAdjustments {
        val toneMapper = VisionToneMapper.fromKey(map["toneMapper"] as? String)
        val lookProfile = VisionLookProfile.fromKey(map["lookProfile"] as? String)
        val lookStrength = (map["lookStrength"] as? Number)?.toFloat()
            ?: HarmonixVisionAdjustments.DEFAULT_LOOK_STRENGTH
        val highlightRollOff = (map["highlightRollOff"] as? Number)?.toFloat()
            ?: HarmonixVisionAdjustments.DEFAULT_HIGHLIGHT_ROLL_OFF
        val halationIntensity = (map["halationIntensity"] as? Number)?.toFloat()
            ?: HarmonixVisionAdjustments.DEFAULT_HALATION_INTENSITY
        val halationThreshold = (map["halationThreshold"] as? Number)?.toFloat()
            ?: HarmonixVisionAdjustments.DEFAULT_HALATION_THRESHOLD
        val halationRadius = (map["halationRadius"] as? Number)?.toFloat()
            ?: HarmonixVisionAdjustments.DEFAULT_HALATION_RADIUS
        val referenceMatchStrength = (map["referenceMatchStrength"] as? Number)?.toFloat()
            ?: HarmonixVisionAdjustments.DEFAULT_REFERENCE_MATCH_STRENGTH

        val refMap = map["referenceMatch"] as? Map<String, Any?>
        val referenceMatch = if (refMap != null) {
            ReferenceColorStats(
                meanL = (refMap["meanL"] as? Number)?.toFloat() ?: 0.5f,
                stdL = (refMap["stdL"] as? Number)?.toFloat() ?: 0.15f,
                meanA = (refMap["meanA"] as? Number)?.toFloat() ?: 0f,
                stdA = (refMap["stdA"] as? Number)?.toFloat() ?: 0.05f,
                meanB = (refMap["meanB"] as? Number)?.toFloat() ?: 0f,
                stdB = (refMap["stdB"] as? Number)?.toFloat() ?: 0.05f,
                label = (refMap["label"] as? String).orEmpty(),
            )
        } else {
            null
        }
        val customLutId = map["customLutId"] as? String
        val customLutName = map["customLutName"] as? String
        val customLutStrength = (map["customLutStrength"] as? Number)?.toFloat()
            ?: HarmonixVisionAdjustments.DEFAULT_LUT_STRENGTH

        return HarmonixVisionAdjustments(
            toneMapper = toneMapper,
            lookProfile = lookProfile,
            lookStrength = lookStrength,
            highlightRollOff = highlightRollOff,
            halationIntensity = halationIntensity,
            halationThreshold = halationThreshold,
            halationRadius = halationRadius,
            referenceMatch = referenceMatch,
            referenceMatchStrength = referenceMatchStrength,
            customLutId = customLutId,
            customLutName = customLutName,
            customLutStrength = customLutStrength,
        ).validated()
    }

    private fun parseFaceReshape(map: Map<String, Any?>): FaceReshapeAdjustments =
        FaceReshapeAdjustments(
            eyeSize = (map["eyeSize"] as? Number)?.toFloat() ?: 0f,
            noseSlim = (map["noseSlim"] as? Number)?.toFloat() ?: 0f,
            jawSlim = (map["jawSlim"] as? Number)?.toFloat() ?: 0f,
            lipFullness = (map["lipFullness"] as? Number)?.toFloat() ?: 0f,
            faceIndex = (map["faceIndex"] as? Number)?.toInt() ?: 0,
        ).validated()

    @Suppress("UNCHECKED_CAST")
    private fun parseMasking(map: Map<String, Any?>): MaskingAdjustments {
        val enabled = (map["enabled"] as? Boolean) ?: false
        val target = MaskTarget.fromKey(map["target"] as? String)
        val sourceMode = MaskSourceMode.fromKey(map["sourceMode"] as? String)
        val promptPoints = (map["promptPoints"] as? List<Any?>).orEmpty().mapNotNull { entry ->
            val item = entry as? Map<String, Any?> ?: return@mapNotNull null
            val x = (item["x"] as? Number)?.toFloat() ?: return@mapNotNull null
            val y = (item["y"] as? Number)?.toFloat() ?: return@mapNotNull null
            MaskPromptPoint(
                x = x,
                y = y,
                positive = (item["positive"] as? Boolean) ?: true,
            )
        }
        val refinementStrokes = (map["refinementStrokes"] as? List<Any?>).orEmpty().mapNotNull { entry ->
            val item = entry as? Map<String, Any?> ?: return@mapNotNull null
            val rawPoints = (item["points"] as? List<Any?>).orEmpty()
            val points = rawPoints.mapNotNull { ptEntry ->
                val ptMap = ptEntry as? Map<String, Any?> ?: return@mapNotNull null
                NormalizedPoint(
                    x = (ptMap["x"] as? Number)?.toFloat() ?: return@mapNotNull null,
                    y = (ptMap["y"] as? Number)?.toFloat() ?: return@mapNotNull null,
                )
            }
            if (points.isEmpty()) return@mapNotNull null
            MaskRefinementStroke(
                id = (item["id"] as? String).orEmpty(),
                points = points,
                radius = (item["radius"] as? Number)?.toFloat() ?: MaskRefinementStroke.DEFAULT_RADIUS,
                feather = (item["feather"] as? Number)?.toFloat() ?: MaskRefinementStroke.DEFAULT_FEATHER,
                erase = (item["erase"] as? Boolean) ?: false,
            )
        }
        val feather = (map["feather"] as? Number)?.toFloat() ?: MaskingAdjustments.DEFAULT_FEATHER

        val lumaMap = map["luminanceRange"] as? Map<String, Any?>
        val luminanceRange = if (lumaMap != null) {
            LuminanceRangeMask(
                enabled = (lumaMap["enabled"] as? Boolean) ?: false,
                minLuma = (lumaMap["minLuma"] as? Number)?.toFloat() ?: 0f,
                maxLuma = (lumaMap["maxLuma"] as? Number)?.toFloat() ?: 1f,
                feather = (lumaMap["feather"] as? Number)?.toFloat() ?: LuminanceRangeMask.DEFAULT_FEATHER,
            )
        } else {
            LuminanceRangeMask.Default
        }

        val adjMap = map["adjustments"] as? Map<String, Any?>
        val localAdjustments = if (adjMap != null) {
            LocalMaskAdjustments(
                exposure = (adjMap["exposure"] as? Number)?.toFloat() ?: 0f,
                contrast = (adjMap["contrast"] as? Number)?.toFloat() ?: 0f,
                highlights = (adjMap["highlights"] as? Number)?.toFloat() ?: 0f,
                shadows = (adjMap["shadows"] as? Number)?.toFloat() ?: 0f,
                temperature = (adjMap["temperature"] as? Number)?.toFloat() ?: 0f,
                saturation = (adjMap["saturation"] as? Number)?.toFloat() ?: 0f,
                blurAmount = (adjMap["blurAmount"] as? Number)?.toFloat() ?: 0f,
            )
        } else {
            LocalMaskAdjustments.Default
        }

        return MaskingAdjustments(
            enabled = enabled,
            target = target,
            sourceMode = sourceMode,
            promptPoints = promptPoints,
            refinementStrokes = refinementStrokes,
            feather = feather,
            luminanceRange = luminanceRange,
            adjustments = localAdjustments,
        ).validated()
    }

    @Suppress("UNCHECKED_CAST")
    private fun parseRetouch(map: Map<String, Any?>): RetouchAdjustments {
        val rawHealSpots = (map["healSpots"] as? List<Any?>).orEmpty()
        val healSpots = rawHealSpots.mapNotNull { entry ->
            val item = entry as? Map<String, Any?> ?: return@mapNotNull null
            BlemishHealSpot(
                id = (item["id"] as? String).orEmpty(),
                target = NormalizedPoint(
                    x = (item["targetX"] as? Number)?.toFloat() ?: 0.5f,
                    y = (item["targetY"] as? Number)?.toFloat() ?: 0.5f,
                ),
                source = NormalizedPoint(
                    x = (item["sourceX"] as? Number)?.toFloat() ?: 0.5f,
                    y = (item["sourceY"] as? Number)?.toFloat() ?: 0.5f,
                ),
                radius = (item["radius"] as? Number)?.toFloat() ?: BlemishHealSpot.DEFAULT_RADIUS,
                feather = (item["feather"] as? Number)?.toFloat() ?: BlemishHealSpot.DEFAULT_FEATHER,
                opacity = (item["opacity"] as? Number)?.toFloat() ?: BlemishHealSpot.DEFAULT_OPACITY,
            )
        }

        val rawRedEyeSpots = (map["redEyeSpots"] as? List<Any?>).orEmpty()
        val redEyeSpots = rawRedEyeSpots.mapNotNull { entry ->
            val item = entry as? Map<String, Any?> ?: return@mapNotNull null
            RedEyeSpot(
                id = (item["id"] as? String).orEmpty(),
                center = NormalizedPoint(
                    x = (item["centerX"] as? Number)?.toFloat() ?: 0.5f,
                    y = (item["centerY"] as? Number)?.toFloat() ?: 0.5f,
                ),
                radius = (item["radius"] as? Number)?.toFloat() ?: RedEyeSpot.DEFAULT_RADIUS,
                darken = (item["darken"] as? Number)?.toFloat() ?: RedEyeSpot.DEFAULT_DARKEN,
            )
        }

        val rawSmoothStrokes = (map["smoothStrokes"] as? List<Any?>).orEmpty()
        val smoothStrokes = rawSmoothStrokes.mapNotNull { entry ->
            val item = entry as? Map<String, Any?> ?: return@mapNotNull null
            val rawPoints = (item["points"] as? List<Any?>).orEmpty()
            val points = rawPoints.mapNotNull { ptEntry ->
                val ptMap = ptEntry as? Map<String, Any?> ?: return@mapNotNull null
                NormalizedPoint(
                    x = (ptMap["x"] as? Number)?.toFloat() ?: return@mapNotNull null,
                    y = (ptMap["y"] as? Number)?.toFloat() ?: return@mapNotNull null,
                )
            }
            if (points.isEmpty()) return@mapNotNull null
            SkinSmoothStroke(
                id = (item["id"] as? String).orEmpty(),
                points = points,
                radius = (item["radius"] as? Number)?.toFloat() ?: SkinSmoothStroke.DEFAULT_RADIUS,
                amount = (item["amount"] as? Number)?.toFloat() ?: SkinSmoothStroke.DEFAULT_AMOUNT,
                feather = (item["feather"] as? Number)?.toFloat() ?: SkinSmoothStroke.DEFAULT_FEATHER,
            )
        }

        return RetouchAdjustments(
            healSpots = healSpots,
            redEyeSpots = redEyeSpots,
            smoothStrokes = smoothStrokes,
        ).validated()
    }

    private fun parseToneCurves(map: Map<String, Any?>): ToneCurveAdjustments {
        var result = ToneCurveAdjustments.Default
        for (channel in ToneCurveChannel.entries) {
            val rawList = map[channel.key] as? List<*> ?: continue
            val points = rawList.mapNotNull { entry ->
                val pair = entry as? List<*> ?: return@mapNotNull null
                if (pair.size < 2) return@mapNotNull null
                val x = (pair[0] as? Number)?.toFloat() ?: return@mapNotNull null
                val y = (pair[1] as? Number)?.toFloat() ?: return@mapNotNull null
                CurvePoint(x, y)
            }
            if (points.isNotEmpty()) {
                result = result.withChannel(channel, points)
            }
        }
        return result.validated()
    }

    private fun parseHsl(map: Map<String, Any?>): HslAdjustments {
        var result = HslAdjustments.Default
        for (band in HslColorBand.entries) {
            @Suppress("UNCHECKED_CAST")
            val bandMap = map[band.key] as? Map<String, Any?> ?: continue
            val hue = (bandMap["h"] as? Number)?.toFloat() ?: 0f
            val sat = (bandMap["s"] as? Number)?.toFloat() ?: 0f
            val lum = (bandMap["l"] as? Number)?.toFloat() ?: 0f
            result = result.withBand(
                band,
                HslBandAdjustment(hue = hue, saturation = sat, luminance = lum),
            )
        }
        return result.validated()
    }

    private fun parseColorGrading(map: Map<String, Any?>): ColorGradingAdjustments {
        var result = ColorGradingAdjustments.Default
        for (zone in ColorGradingZone.entries) {
            @Suppress("UNCHECKED_CAST")
            val zoneMap = map[zone.key] as? Map<String, Any?> ?: continue
            val hue = (zoneMap["h"] as? Number)?.toFloat() ?: 0f
            val sat = (zoneMap["s"] as? Number)?.toFloat() ?: 0f
            val lum = (zoneMap["l"] as? Number)?.toFloat() ?: 0f
            result = result.withZone(
                zone,
                ColorWheelAdjustment(hue = hue, saturation = sat, luminance = lum),
            )
        }
        val blending = (map["blending"] as? Number)?.toFloat()
            ?: ColorGradingAdjustments.DEFAULT_BLENDING
        val balance = (map["balance"] as? Number)?.toFloat()
            ?: ColorGradingAdjustments.DEFAULT_BALANCE
        return result
            .withBlending(blending)
            .withBalance(balance)
            .validated()
    }

    private fun parseDetail(map: Map<String, Any?>): DetailAdjustments {
        val sharpening = (map["sharpening"] as? Number)?.toFloat()
            ?: DetailAdjustments.DEFAULT_SHARPENING
        val radius = (map["sharpeningRadius"] as? Number)?.toFloat()
            ?: DetailAdjustments.DEFAULT_SHARPENING_RADIUS
        val masking = (map["sharpeningMasking"] as? Number)?.toFloat()
            ?: DetailAdjustments.DEFAULT_SHARPENING_MASKING
        val lumNr = (map["luminanceNoiseReduction"] as? Number)?.toFloat()
            ?: DetailAdjustments.DEFAULT_LUMINANCE_NR
        val colorNr = (map["colorNoiseReduction"] as? Number)?.toFloat()
            ?: DetailAdjustments.DEFAULT_COLOR_NR
        return DetailAdjustments(
            sharpening = sharpening,
            sharpeningRadius = radius,
            sharpeningMasking = masking,
            luminanceNoiseReduction = lumNr,
            colorNoiseReduction = colorNr,
        ).validated()
    }

    private fun parseEffects(map: Map<String, Any?>): EffectsAdjustments = EffectsAdjustments(
        texture = (map["texture"] as? Number)?.toFloat() ?: EffectsAdjustments.DEFAULT_PRESENCE,
        clarity = (map["clarity"] as? Number)?.toFloat() ?: EffectsAdjustments.DEFAULT_PRESENCE,
        dehaze = (map["dehaze"] as? Number)?.toFloat() ?: EffectsAdjustments.DEFAULT_PRESENCE,
        vignetteAmount = (map["vignetteAmount"] as? Number)?.toFloat()
            ?: EffectsAdjustments.DEFAULT_VIGNETTE_AMOUNT,
        vignetteMidpoint = (map["vignetteMidpoint"] as? Number)?.toFloat()
            ?: EffectsAdjustments.DEFAULT_VIGNETTE_MIDPOINT,
        vignetteFeather = (map["vignetteFeather"] as? Number)?.toFloat()
            ?: EffectsAdjustments.DEFAULT_VIGNETTE_FEATHER,
        grainAmount = (map["grainAmount"] as? Number)?.toFloat()
            ?: EffectsAdjustments.DEFAULT_GRAIN_AMOUNT,
        grainSize = (map["grainSize"] as? Number)?.toFloat()
            ?: EffectsAdjustments.DEFAULT_GRAIN_SIZE,
        glowAmount = (map["glowAmount"] as? Number)?.toFloat()
            ?: EffectsAdjustments.DEFAULT_GLOW_AMOUNT,
        glowRadius = (map["glowRadius"] as? Number)?.toFloat()
            ?: EffectsAdjustments.DEFAULT_GLOW_RADIUS,
    ).validated()

    private fun parseOptics(map: Map<String, Any?>): OpticsAdjustments = OpticsAdjustments(
        removeChromaticAberration = (map["removeChromaticAberration"] as? Boolean) ?: false,
        defringeAmount = (map["defringeAmount"] as? Number)?.toFloat()
            ?: OpticsAdjustments.DEFAULT_DEFRINGE_AMOUNT,
        enableLensCorrection = (map["enableLensCorrection"] as? Boolean) ?: false,
        distortion = (map["distortion"] as? Number)?.toFloat()
            ?: OpticsAdjustments.DEFAULT_DISTORTION,
        lensVignette = (map["lensVignette"] as? Number)?.toFloat()
            ?: OpticsAdjustments.DEFAULT_LENS_VIGNETTE,
    ).validated()

    private fun parseGeometry(map: Map<String, Any?>): GeometryAdjustments {
        val quarterTurns = (map["rotationQuarterTurns"] as? Number)?.toInt() ?: 0
        val straighten = (map["straightenDegrees"] as? Number)?.toFloat() ?: 0f
        val flipH = (map["flipHorizontal"] as? Boolean) ?: false
        val flipV = (map["flipVertical"] as? Boolean) ?: false
        val cropLeft = (map["cropLeft"] as? Number)?.toFloat() ?: 0f
        val cropTop = (map["cropTop"] as? Number)?.toFloat() ?: 0f
        val cropRight = (map["cropRight"] as? Number)?.toFloat() ?: 1f
        val cropBottom = (map["cropBottom"] as? Number)?.toFloat() ?: 1f
        val preset = AspectRatioPreset.fromKey(map["aspectRatioPreset"] as? String)
        val inverted = (map["aspectRatioInverted"] as? Boolean) ?: false
        val vertPersp = (map["verticalPerspective"] as? Number)?.toFloat() ?: 0f
        val horizPersp = (map["horizontalPerspective"] as? Number)?.toFloat() ?: 0f

        return GeometryAdjustments(
            rotationQuarterTurns = quarterTurns,
            straightenDegrees = straighten,
            flipHorizontal = flipH,
            flipVertical = flipV,
            cropRect = CropRect(
                left = cropLeft,
                top = cropTop,
                right = cropRight,
                bottom = cropBottom,
            ),
            aspectRatioPreset = preset,
            aspectRatioInverted = inverted,
            verticalPerspective = vertPersp,
            horizontalPerspective = horizPersp,
        ).validated()
    }

    internal fun escapeJson(value: String): String = buildString(value.length) {
        for (ch in value) {
            when (ch) {
                '\\' -> append("\\\\")
                '"' -> append("\\\"")
                '\b' -> append("\\b")
                '\u000C' -> append("\\f")
                '\n' -> append("\\n")
                '\r' -> append("\\r")
                '\t' -> append("\\t")
                else -> if (ch < ' ') {
                    append(String.format("\\u%04x", ch.code))
                } else {
                    append(ch)
                }
            }
        }
    }

    private class JsonReader(private val input: String) {
        private var index = 0

        fun readObject(): Map<String, Any?> {
            skipWhitespace()
            expect('{')
            val map = LinkedHashMap<String, Any?>()
            skipWhitespace()
            if (peek() == '}') {
                index++
                return map
            }
            while (true) {
                skipWhitespace()
                val key = readString()
                skipWhitespace()
                expect(':')
                skipWhitespace()
                val value = readValue()
                map[key] = value
                skipWhitespace()
                when (peek()) {
                    ',' -> index++
                    '}' -> {
                        index++
                        return map
                    }
                    else -> throw IllegalArgumentException("Expected ',' or '}' at position $index")
                }
            }
        }

        private fun readValue(): Any? {
            skipWhitespace()
            return when (val ch = peek()) {
                '{' -> readObject()
                '[' -> readArray()
                '"' -> readString()
                't' -> readLiteral("true", true)
                'f' -> readLiteral("false", false)
                'n' -> readLiteral("null", null)
                '-', in '0'..'9' -> readNumber()
                else -> throw IllegalArgumentException("Unexpected character '$ch' at position $index")
            }
        }

        private fun readArray(): List<Any?> {
            expect('[')
            val list = ArrayList<Any?>()
            skipWhitespace()
            if (peek() == ']') {
                index++
                return list
            }
            while (true) {
                list += readValue()
                skipWhitespace()
                when (peek()) {
                    ',' -> index++
                    ']' -> {
                        index++
                        return list
                    }
                    else -> throw IllegalArgumentException("Expected ',' or ']' at position $index")
                }
            }
        }

        private fun readString(): String {
            expect('"')
            val sb = StringBuilder()
            while (index < input.length) {
                val ch = input[index++]
                if (ch == '"') return sb.toString()
                if (ch == '\\') {
                    if (index >= input.length) {
                        throw IllegalArgumentException("Unterminated escape sequence")
                    }
                    when (val esc = input[index++]) {
                        '"' -> sb.append('"')
                        '\\' -> sb.append('\\')
                        '/' -> sb.append('/')
                        'b' -> sb.append('\b')
                        'f' -> sb.append('\u000C')
                        'n' -> sb.append('\n')
                        'r' -> sb.append('\r')
                        't' -> sb.append('\t')
                        'u' -> {
                            if (index + 4 > input.length) {
                                throw IllegalArgumentException("Invalid unicode escape")
                            }
                            val hex = input.substring(index, index + 4)
                            index += 4
                            sb.append(hex.toInt(16).toChar())
                        }
                        else -> throw IllegalArgumentException("Invalid escape '\\$esc'")
                    }
                } else {
                    sb.append(ch)
                }
            }
            throw IllegalArgumentException("Unterminated JSON string")
        }

        private fun readNumber(): Number {
            val start = index
            if (input[index] == '-') index++
            while (index < input.length && input[index] in '0'..'9') index++
            var isFloating = false
            if (index < input.length && input[index] == '.') {
                isFloating = true
                index++
                while (index < input.length && input[index] in '0'..'9') index++
            }
            if (index < input.length && (input[index] == 'e' || input[index] == 'E')) {
                isFloating = true
                index++
                if (index < input.length && (input[index] == '+' || input[index] == '-')) index++
                while (index < input.length && input[index] in '0'..'9') index++
            }
            val token = input.substring(start, index)
            return if (isFloating) {
                token.toDoubleOrNull()
                    ?: throw IllegalArgumentException("Invalid number '$token'")
            } else {
                token.toLongOrNull()
                    ?: throw IllegalArgumentException("Invalid integer '$token'")
            }
        }

        private fun <T> readLiteral(literal: String, result: T): T {
            if (!input.startsWith(literal, index)) {
                throw IllegalArgumentException("Expected '$literal' at position $index")
            }
            index += literal.length
            return result
        }

        private fun expect(expected: Char) {
            if (index >= input.length || input[index] != expected) {
                throw IllegalArgumentException("Expected '$expected' at position $index")
            }
            index++
        }

        private fun peek(): Char {
            if (index >= input.length) {
                throw IllegalArgumentException("Unexpected end of JSON input")
            }
            return input[index]
        }

        private fun skipWhitespace() {
            while (index < input.length && input[index].isWhitespace()) {
                index++
            }
        }
    }
}
