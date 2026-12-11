package com.craftexpress.app.editing.pipeline

import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.RenderEffect
import android.graphics.RuntimeShader
import android.graphics.Shader
import android.os.Build
import androidx.annotation.RequiresApi
import androidx.core.graphics.createBitmap
import com.craftexpress.app.editing.color.WorkingColorSpace
import com.craftexpress.app.editing.curve.ToneCurveMath
import com.craftexpress.app.editing.detail.DetailAdjustments
import com.craftexpress.app.editing.effects.EffectsAdjustments
import com.craftexpress.app.editing.effects.EffectsMath
import com.craftexpress.app.editing.grading.ColorGradingMath
import com.craftexpress.app.editing.model.EditAdjustments
import com.craftexpress.app.editing.optics.OpticsAdjustments
import com.craftexpress.app.editing.optics.OpticsMath

object AgslAdjustmentShader {

    const val INPUT_SHADER_NAME = "content"
    private const val LUT_RING_SLOTS = 4
    private const val FALLBACK_RENDER_WIDTH_PX = 1600
    private const val FALLBACK_RENDER_HEIGHT_PX = 1200

    const val AGSL_SOURCE = """
        uniform shader content;
        uniform shader uCurveLut;
        uniform float uExposure;
        uniform float uBrightness;
        uniform float uContrast;
        uniform float uHighlights;
        uniform float uShadows;
        uniform float uWhites;
        uniform float uBlacks;
        uniform float uTemperature;
        uniform float uTint;
        uniform float uSaturation;
        uniform float uVibrance;
        uniform float3 uLumaWeights;
        uniform float uAllowExtendedRange;
        uniform float uHasCurves;
        uniform float uHasHsl;
        uniform float4 uHslHue0;
        uniform float4 uHslHue1;
        uniform float4 uHslSat0;
        uniform float4 uHslSat1;
        uniform float4 uHslLum0;
        uniform float4 uHslLum1;
        uniform float uHasColorGrading;
        uniform float3 uGradeShadowTint;
        uniform float3 uGradeMidtoneTint;
        uniform float3 uGradeHighlightTint;
        uniform float3 uGradeLum;
        uniform float2 uGradeBlendBalance;

        const float INV_2_4 = 1.0 / 2.4;
        const float PI_VAL = 3.14159265;

        float srgbToLinear(float c) {
            float absC = abs(c);
            if (absC == 0.0) return 0.0;
            float linearAbs = (absC <= 0.04045) ? (absC / 12.92) : pow((absC + 0.055) / 1.055, 2.4);
            return sign(c) * linearAbs;
        }

        float linearToSrgbExtended(float c) {
            float absC = abs(c);
            if (absC == 0.0) return 0.0;
            float encodedAbs = (absC <= 0.0031308) ? (absC * 12.92) : (1.055 * pow(absC, INV_2_4) - 0.055);
            return sign(c) * encodedAbs;
        }

        float3 computeHslOffsets(float h) {
            float3 adj0 = float3(0.0);
            float3 adj1 = float3(0.0);
            float t = 0.0;

            if (h < 30.0) {
                t = h / 30.0;
                adj0 = float3(uHslHue0.x, uHslSat0.x, uHslLum0.x);
                adj1 = float3(uHslHue0.y, uHslSat0.y, uHslLum0.y);
            } else if (h < 60.0) {
                t = (h - 30.0) / 30.0;
                adj0 = float3(uHslHue0.y, uHslSat0.y, uHslLum0.y);
                adj1 = float3(uHslHue0.z, uHslSat0.z, uHslLum0.z);
            } else if (h < 120.0) {
                t = (h - 60.0) / 60.0;
                adj0 = float3(uHslHue0.z, uHslSat0.z, uHslLum0.z);
                adj1 = float3(uHslHue0.w, uHslSat0.w, uHslLum0.w);
            } else if (h < 180.0) {
                t = (h - 120.0) / 60.0;
                adj0 = float3(uHslHue0.w, uHslSat0.w, uHslLum0.w);
                adj1 = float3(uHslHue1.x, uHslSat1.x, uHslLum1.x);
            } else if (h < 240.0) {
                t = (h - 180.0) / 60.0;
                adj0 = float3(uHslHue1.x, uHslSat1.x, uHslLum1.x);
                adj1 = float3(uHslHue1.y, uHslSat1.y, uHslLum1.y);
            } else if (h < 280.0) {
                t = (h - 240.0) / 40.0;
                adj0 = float3(uHslHue1.y, uHslSat1.y, uHslLum1.y);
                adj1 = float3(uHslHue1.z, uHslSat1.z, uHslLum1.z);
            } else if (h < 320.0) {
                t = (h - 280.0) / 40.0;
                adj0 = float3(uHslHue1.z, uHslSat1.z, uHslLum1.z);
                adj1 = float3(uHslHue1.w, uHslSat1.w, uHslLum1.w);
            } else {
                t = (h - 320.0) / 40.0;
                adj0 = float3(uHslHue1.w, uHslSat1.w, uHslLum1.w);
                adj1 = float3(uHslHue0.x, uHslSat0.x, uHslLum0.x);
            }

            float w1 = 0.5 - 0.5 * cos(PI_VAL * clamp(t, 0.0, 1.0));
            return (adj0 * (1.0 - w1) + adj1 * w1) / 100.0;
        }

        float3 hslToRgb(float hue, float sat, float lum) {
            if (sat <= 1e-6) return float3(lum);
            float c = (1.0 - abs(2.0 * lum - 1.0)) * sat;
            float hp = mod(mod(hue, 360.0) + 360.0, 360.0) / 60.0;
            float x = c * (1.0 - abs(mod(hp, 2.0) - 1.0));
            float m = lum - c * 0.5;
            float3 rgb1 = float3(0.0);
            if (hp < 1.0) {
                rgb1 = float3(c, x, 0.0);
            } else if (hp < 2.0) {
                rgb1 = float3(x, c, 0.0);
            } else if (hp < 3.0) {
                rgb1 = float3(0.0, c, x);
            } else if (hp < 4.0) {
                rgb1 = float3(0.0, x, c);
            } else if (hp < 5.0) {
                rgb1 = float3(x, 0.0, c);
            } else {
                rgb1 = float3(c, 0.0, x);
            }
            return rgb1 + m;
        }

        float3 applyHslMixer(float3 rgbIn) {
            float3 base = clamp(rgbIn, 0.0, 1.0);
            float3 ext = rgbIn - base;
            float maxC = max(base.r, max(base.g, base.b));
            float minC = min(base.r, min(base.g, base.b));
            float delta = maxC - minC;
            float chromaMask = smoothstep(0.015, 0.08, delta);
            if (chromaMask <= 1e-5) return rgbIn;

            float lum = (maxC + minC) * 0.5;
            float denom = max(1.0 - abs(2.0 * lum - 1.0), 1e-5);
            float sat = clamp(delta / denom, 0.0, 1.0);

            float hue = 0.0;
            if (maxC == base.r) {
                hue = 60.0 * mod((base.g - base.b) / delta, 6.0);
            } else if (maxC == base.g) {
                hue = 60.0 * (((base.b - base.r) / delta) + 2.0);
            } else {
                hue = 60.0 * (((base.r - base.g) / delta) + 4.0);
            }
            hue = mod(mod(hue, 360.0) + 360.0, 360.0);

            float3 offsets = computeHslOffsets(hue);
            float newHue = mod(mod(hue + offsets.x * 30.0 * chromaMask, 360.0) + 360.0, 360.0);
            float newSat = clamp(sat * (1.0 + offsets.y * chromaMask), 0.0, 1.0);
            float lumBell = clamp(4.0 * lum * (1.0 - lum), 0.0, 1.0) * chromaMask;
            float newLum = clamp(lum + offsets.z * 0.30 * lumBell, 0.0, 1.0);

            return hslToRgb(newHue, newSat, newLum) + ext;
        }

        float3 computeGradingWeights(float luma) {
            float y = clamp(luma, 0.0, 1.0);
            float balanceNorm = clamp(uGradeBlendBalance.y / 100.0, -1.0, 1.0);
            float yb = (y <= 0.0) ? 0.0 : ((y >= 1.0) ? 1.0 : pow(max(y, 1e-6), exp2(-balanceNorm)));

            float blendNorm = clamp(uGradeBlendBalance.x / 100.0, 0.0, 1.0);
            float shadowCore = 0.15 * (1.0 - blendNorm);
            float shadowEnd = 0.25 + 0.35 * blendNorm;
            float highlightStart = 0.75 - 0.35 * blendNorm;
            float highlightCore = 1.0 - 0.15 * (1.0 - blendNorm);

            float wS = 1.0 - smoothstep(shadowCore, shadowEnd, yb);
            float wH = smoothstep(highlightStart, highlightCore, yb);
            float midBase = clamp(4.0 * yb * (1.0 - yb), 0.0, 1.0);
            float midPower = 1.6 - 0.9 * blendNorm;
            float wM = (midBase <= 0.0) ? 0.0 : pow(max(midBase, 1e-6), midPower);

            float wSum = max(wS + wM + wH, 1e-5);
            return float3(wS, wM, wH) / wSum;
        }

        float3 applyColorGradingStage(float3 rgbIn) {
            float3 base = clamp(rgbIn, 0.0, 1.0);
            float3 ext = rgbIn - base;
            float y = dot(base, uLumaWeights);
            float3 w = computeGradingWeights(y);

            float3 tint = w.x * uGradeShadowTint + w.y * uGradeMidtoneTint + w.z * uGradeHighlightTint;
            float lumDelta = dot(w, uGradeLum);
            float lumBell = smoothstep(0.0, 0.04, y) * (1.0 - smoothstep(0.96, 1.0, y));
            float tintEnv = 0.25 + 0.75 * clamp(4.0 * y * (1.0 - y), 0.0, 1.0);

            float3 graded = base + lumDelta * lumBell + tint * tintEnv;
            if (uAllowExtendedRange <= 0.5) {
                graded = clamp(graded, 0.0, 1.0);
            }
            return graded + ext;
        }

        half4 main(float2 coord) {
            half4 sampled = content.eval(coord);
            float alpha = float(sampled.a);
            float safeAlpha = max(alpha, 1e-4);
            float3 rawRgb = (alpha > 0.0) ? (float3(sampled.rgb) / safeAlpha) : float3(0.0);
            float3 rgb = (uAllowExtendedRange > 0.5) ? rawRgb : clamp(rawRgb, 0.0, 1.0);

            float tempNorm = uTemperature / 100.0;
            float tintNorm = uTint / 100.0;

            if (tempNorm != 0.0 || tintNorm != 0.0 || uExposure != 0.0) {
                rgb = float3(
                    srgbToLinear(rgb.r),
                    srgbToLinear(rgb.g),
                    srgbToLinear(rgb.b)
                );

                if (tempNorm != 0.0 || tintNorm != 0.0) {
                    float rRaw = exp(0.28 * tempNorm + 0.12 * tintNorm);
                    float gRaw = exp(-0.18 * tintNorm);
                    float bRaw = exp(-0.28 * tempNorm + 0.12 * tintNorm);
                    float3 wb = float3(rRaw, gRaw, bRaw);
                    float lumaGain = max(dot(wb, uLumaWeights), 1e-4);
                    rgb *= wb / lumaGain;
                }

                if (uExposure != 0.0) {
                    rgb *= exp2(uExposure);
                }

                rgb = float3(
                    linearToSrgbExtended(rgb.r),
                    linearToSrgbExtended(rgb.g),
                    linearToSrgbExtended(rgb.b)
                );
            }

            float brightnessNorm = uBrightness / 100.0;
            float contrastNorm = uContrast / 100.0;
            float highlightsNorm = uHighlights / 100.0;
            float shadowsNorm = uShadows / 100.0;
            float whitesNorm = uWhites / 100.0;
            float blacksNorm = uBlacks / 100.0;

            if (brightnessNorm != 0.0 || contrastNorm != 0.0 || highlightsNorm != 0.0 ||
                shadowsNorm != 0.0 || whitesNorm != 0.0 || blacksNorm != 0.0) {
                float y = dot(rgb, uLumaWeights);
                float newY = y;

                if (brightnessNorm != 0.0 && newY > 0.0 && newY <= 1.0) {
                    float gamma = exp2(-brightnessNorm * 0.65);
                    newY = pow(max(newY, 1e-6), gamma);
                }

                if (highlightsNorm != 0.0) {
                    float wHi = smoothstep(0.45, 0.95, clamp(newY, 0.0, 1.0));
                    newY += highlightsNorm * 0.35 * wHi;
                }

                if (shadowsNorm != 0.0) {
                    float yc = clamp(newY, 0.0, 1.0);
                    float wSh = (1.0 - smoothstep(0.05, 0.55, yc)) * smoothstep(0.0, 0.04, newY + 0.01);
                    newY += shadowsNorm * 0.32 * wSh;
                }

                if (whitesNorm != 0.0) {
                    float wWh = smoothstep(0.65, 1.0, clamp(newY, 0.0, 1.0));
                    newY += whitesNorm * 0.28 * wWh;
                }

                if (blacksNorm != 0.0) {
                    float wBl = 1.0 - smoothstep(0.0, 0.35, clamp(newY, 0.0, 1.0));
                    newY += blacksNorm * 0.22 * wBl;
                }

                if (contrastNorm != 0.0) {
                    float yc = clamp(newY, 0.0, 1.0);
                    float sCurve = yc * yc * (3.0 - 2.0 * yc);
                    if (contrastNorm >= 0.0) {
                        newY = yc + (sCurve - yc) * (contrastNorm * 0.90) +
                            (yc - 0.5) * (contrastNorm * 0.20);
                    } else {
                        newY = yc + (0.5 - yc) * (-contrastNorm * 0.65);
                    }
                }

                newY = clamp(newY, 0.0, 1.0);

                if (y > 1e-4) {
                    rgb *= (newY / y);
                    if (uAllowExtendedRange <= 0.5) {
                        float peak = max(rgb.r, max(rgb.g, rgb.b));
                        if (peak > 1.0) {
                            float ratio = max(1.0 - newY, 0.0) / max(peak - newY, 1e-5);
                            rgb = newY + (rgb - newY) * ratio;
                        }
                    }
                } else {
                    rgb += (newY - y);
                }
            }

            if (uHasCurves > 0.5) {
                float3 clamped = clamp(rgb, 0.0, 1.0);
                float3 ext = rgb - clamped;
                float rC = float(uCurveLut.eval(float2(clamped.r * 255.0 + 0.5, 0.5)).r);
                float gC = float(uCurveLut.eval(float2(clamped.g * 255.0 + 0.5, 0.5)).g);
                float bC = float(uCurveLut.eval(float2(clamped.b * 255.0 + 0.5, 0.5)).b);
                rgb = float3(rC, gC, bC) + ext;
            }

            if (uHasHsl > 0.5) {
                rgb = applyHslMixer(rgb);
            }

            if (uHasColorGrading > 0.5) {
                rgb = applyColorGradingStage(rgb);
            }

            float vibranceNorm = uVibrance / 100.0;
            if (vibranceNorm != 0.0) {
                float luma = dot(rgb, uLumaWeights);
                float maxC = max(rgb.r, max(rgb.g, rgb.b));
                float minC = min(rgb.r, min(rgb.g, rgb.b));
                float chroma = clamp(maxC - minC, 0.0, 1.0);
                float skinWeight = smoothstep(0.0, 0.25, rgb.r - rgb.g) *
                    smoothstep(0.0, 0.25, rgb.g - rgb.b);
                float skinFactor = (vibranceNorm > 0.0) ? (1.0 - 0.40 * skinWeight) : 1.0;
                float vibScale = max(1.0 + vibranceNorm * (1.0 - chroma) * skinFactor, 0.0);
                rgb = luma + (rgb - luma) * vibScale;
            }

            if (uSaturation != 0.0) {
                float luma = dot(rgb, uLumaWeights);
                float satScale = max(1.0 + uSaturation / 100.0, 0.0);
                rgb = luma + (rgb - luma) * satScale;
            }

            rgb = (uAllowExtendedRange > 0.5) ? clamp(rgb, -0.75, 1.35) : clamp(rgb, 0.0, 1.0);
            return half4(half3(rgb * alpha), sampled.a);
        }
    """

    const val AGSL_NR_SOURCE = """
        uniform shader content;
        uniform float3 uLumaWeights;
        uniform float uLuminanceNr;
        uniform float uColorNr;
        uniform float uStepPx;
        uniform float uAllowExtendedRange;

        float3 sampleUnpremul(float2 coord) {
            half4 s = content.eval(coord);
            float a = float(s.a);
            float safeA = max(a, 1e-4);
            float3 raw = (a > 0.0) ? (float3(s.rgb) / safeA) : float3(0.0);
            return (uAllowExtendedRange > 0.5) ? raw : clamp(raw, 0.0, 1.0);
        }

        void accumTap(
            float2 coord,
            float spatialW,
            float yC,
            float inv2SigmaL2,
            float inv2SigmaEdge2,
            float hasLuma,
            float hasChroma,
            inout float sumY,
            inout float sumWL,
            inout float3 sumChroma,
            inout float sumWC
        ) {
            float3 rgbK = sampleUnpremul(coord);
            float yK = dot(rgbK, uLumaWeights);
            float dY = yK - yC;
            float dY2 = dY * dY;
            if (hasLuma > 0.5) {
                float wL = spatialW * exp(-dY2 * inv2SigmaL2);
                sumY += wL * yK;
                sumWL += wL;
            }
            if (hasChroma > 0.5) {
                float wC = spatialW * exp(-dY2 * inv2SigmaEdge2);
                sumChroma += wC * (rgbK - yK);
                sumWC += wC;
            }
        }

        half4 main(float2 coord) {
            half4 centerSample = content.eval(coord);
            float alpha = float(centerSample.a);
            if (alpha <= 0.0) return half4(0.0);

            float3 rgbC = float3(centerSample.rgb) / max(alpha, 1e-4);
            if (uAllowExtendedRange <= 0.5) {
                rgbC = clamp(rgbC, 0.0, 1.0);
            }
            float yC = dot(rgbC, uLumaWeights);

            float lumaNorm = uLuminanceNr / 100.0;
            float chromaNorm = uColorNr / 100.0;
            float hasLuma = (lumaNorm > 0.0) ? 1.0 : 0.0;
            float hasChroma = (chromaNorm > 0.0) ? 1.0 : 0.0;

            float sigmaL = 0.015 + 0.145 * lumaNorm;
            float inv2SigmaL2 = 0.5 / (sigmaL * sigmaL);
            float sigmaEdge = 0.12 + 0.18 * chromaNorm;
            float inv2SigmaEdge2 = 0.5 / (sigmaEdge * sigmaEdge);

            float sumY = (hasLuma > 0.5) ? (4.0 * yC) : 0.0;
            float sumWL = (hasLuma > 0.5) ? 4.0 : 0.0;
            float3 chromaC = rgbC - yC;
            float3 sumChroma = (hasChroma > 0.5) ? (4.0 * chromaC) : float3(0.0);
            float sumWC = (hasChroma > 0.5) ? 4.0 : 0.0;

            float s1 = uStepPx;
            float s2 = 2.0 * uStepPx;

            accumTap(coord + float2(s1, 0.0), 2.0, yC, inv2SigmaL2, inv2SigmaEdge2, hasLuma, hasChroma, sumY, sumWL, sumChroma, sumWC);
            accumTap(coord + float2(-s1, 0.0), 2.0, yC, inv2SigmaL2, inv2SigmaEdge2, hasLuma, hasChroma, sumY, sumWL, sumChroma, sumWC);
            accumTap(coord + float2(0.0, s1), 2.0, yC, inv2SigmaL2, inv2SigmaEdge2, hasLuma, hasChroma, sumY, sumWL, sumChroma, sumWC);
            accumTap(coord + float2(0.0, -s1), 2.0, yC, inv2SigmaL2, inv2SigmaEdge2, hasLuma, hasChroma, sumY, sumWL, sumChroma, sumWC);

            accumTap(coord + float2(s1, s1), 1.5, yC, inv2SigmaL2, inv2SigmaEdge2, hasLuma, hasChroma, sumY, sumWL, sumChroma, sumWC);
            accumTap(coord + float2(-s1, s1), 1.5, yC, inv2SigmaL2, inv2SigmaEdge2, hasLuma, hasChroma, sumY, sumWL, sumChroma, sumWC);
            accumTap(coord + float2(s1, -s1), 1.5, yC, inv2SigmaL2, inv2SigmaEdge2, hasLuma, hasChroma, sumY, sumWL, sumChroma, sumWC);
            accumTap(coord + float2(-s1, -s1), 1.5, yC, inv2SigmaL2, inv2SigmaEdge2, hasLuma, hasChroma, sumY, sumWL, sumChroma, sumWC);

            accumTap(coord + float2(s2, 0.0), 1.0, yC, inv2SigmaL2, inv2SigmaEdge2, hasLuma, hasChroma, sumY, sumWL, sumChroma, sumWC);
            accumTap(coord + float2(-s2, 0.0), 1.0, yC, inv2SigmaL2, inv2SigmaEdge2, hasLuma, hasChroma, sumY, sumWL, sumChroma, sumWC);
            accumTap(coord + float2(0.0, s2), 1.0, yC, inv2SigmaL2, inv2SigmaEdge2, hasLuma, hasChroma, sumY, sumWL, sumChroma, sumWC);
            accumTap(coord + float2(0.0, -s2), 1.0, yC, inv2SigmaL2, inv2SigmaEdge2, hasLuma, hasChroma, sumY, sumWL, sumChroma, sumWC);

            float outY = (hasLuma > 0.5 && sumWL > 1e-6) ? (yC + ((sumY / sumWL) - yC) * (lumaNorm * 0.88)) : yC;
            float3 outChroma = (hasChroma > 0.5 && sumWC > 1e-6) ? (chromaC + ((sumChroma / sumWC) - chromaC) * (chromaNorm * 0.95)) : chromaC;
            float3 outRgb = outY + outChroma;
            outRgb = (uAllowExtendedRange > 0.5) ? clamp(outRgb, -0.75, 1.35) : clamp(outRgb, 0.0, 1.0);
            return half4(half3(outRgb * alpha), centerSample.a);
        }
    """

    const val AGSL_SHARPEN_SOURCE = """
        uniform shader content;
        uniform float3 uLumaWeights;
        uniform float uSharpening;
        uniform float uStepPx;
        uniform float uMasking;
        uniform float uAllowExtendedRange;

        float sampleLuma(float2 coord) {
            half4 s = content.eval(coord);
            float a = float(s.a);
            float safeA = max(a, 1e-4);
            float3 raw = (a > 0.0) ? (float3(s.rgb) / safeA) : float3(0.0);
            float3 rgb = (uAllowExtendedRange > 0.5) ? raw : clamp(raw, 0.0, 1.0);
            return dot(rgb, uLumaWeights);
        }

        half4 main(float2 coord) {
            half4 s11 = content.eval(coord);
            float alpha = float(s11.a);
            if (alpha <= 0.0) return half4(0.0);

            float3 rgbC = float3(s11.rgb) / max(alpha, 1e-4);
            if (uAllowExtendedRange <= 0.5) {
                rgbC = clamp(rgbC, 0.0, 1.0);
            }
            float y11 = dot(rgbC, uLumaWeights);

            float s = uStepPx;
            float y00 = sampleLuma(coord + float2(-s, -s));
            float y10 = sampleLuma(coord + float2(0.0, -s));
            float y20 = sampleLuma(coord + float2(s, -s));
            float y01 = sampleLuma(coord + float2(-s, 0.0));
            float y21 = sampleLuma(coord + float2(s, 0.0));
            float y02 = sampleLuma(coord + float2(-s, s));
            float y12 = sampleLuma(coord + float2(0.0, s));
            float y22 = sampleLuma(coord + float2(s, s));

            float yBlur = (4.0 * y11 + 2.0 * (y01 + y21 + y10 + y12) + (y00 + y20 + y02 + y22)) / 16.0;
            float highPass = y11 - yBlur;

            float maskingNorm = uMasking / 100.0;
            float edgeMask = 1.0;
            if (maskingNorm > 0.0) {
                float gx = ((y20 + 2.0 * y21 + y22) - (y00 + 2.0 * y01 + y02)) * 0.25;
                float gy = ((y02 + 2.0 * y12 + y22) - (y00 + 2.0 * y10 + y20)) * 0.25;
                float edgeMag = sqrt(gx * gx + gy * gy);
                float threshold = maskingNorm * 0.22;
                float softWidth = max(threshold * 0.5, 0.02);
                edgeMask = smoothstep(threshold - softWidth, threshold + softWidth, edgeMag);
            }

            float amount = (uSharpening / 100.0) * 1.85;
            float deltaY = clamp(highPass * amount * edgeMask, -0.35, 0.35);
            float3 outRgb = rgbC + deltaY;
            outRgb = (uAllowExtendedRange > 0.5) ? clamp(outRgb, -0.75, 1.35) : clamp(outRgb, 0.0, 1.0);
            return half4(half3(outRgb * alpha), s11.a);
        }
    """

    const val AGSL_DEHAZE_SOURCE = """
        uniform shader content;
        uniform float3 uLumaWeights;
        uniform float uDehaze;
        uniform float uStepPx;
        uniform float uAllowExtendedRange;

        float sampleDark(float2 coord) {
            half4 s = content.eval(coord);
            float a = float(s.a);
            float safeA = max(a, 1e-4);
            float3 raw = (a > 0.0) ? (float3(s.rgb) / safeA) : float3(0.0);
            float3 base = clamp(raw, 0.0, 1.0);
            return min(base.r, min(base.g, base.b));
        }

        half4 main(float2 coord) {
            half4 center = content.eval(coord);
            float alpha = float(center.a);
            if (alpha <= 0.0) return half4(0.0);

            float3 rawC = float3(center.rgb) / max(alpha, 1e-4);
            float3 base = clamp(rawC, 0.0, 1.0);
            float3 ext = rawC - base;

            float s = uStepPx;
            float d00 = sampleDark(coord + float2(-s, -s));
            float d10 = sampleDark(coord + float2(0.0, -s));
            float d20 = sampleDark(coord + float2(s, -s));
            float d01 = sampleDark(coord + float2(-s, 0.0));
            float d11 = min(base.r, min(base.g, base.b));
            float d21 = sampleDark(coord + float2(s, 0.0));
            float d02 = sampleDark(coord + float2(-s, s));
            float d12 = sampleDark(coord + float2(0.0, s));
            float d22 = sampleDark(coord + float2(s, s));

            float avgDark = (4.0 * d11 + 2.0 * (d01 + d21 + d10 + d12) + (d00 + d20 + d02 + d22)) / 16.0;
            float minDark = min(min(min(d00, d10), min(d20, d01)), min(min(d11, d21), min(d02, min(d12, d22))));
            float localDark = 0.55 * avgDark + 0.45 * minDark;

            float dehazeNorm = uDehaze / 100.0;
            float3 outBase = base;
            if (dehazeNorm > 0.0) {
                float airlight = 0.96;
                float t = clamp(1.0 - dehazeNorm * 0.68 * (localDark / airlight), 0.25, 1.0);
                float3 restored = (base - airlight) / t + airlight;
                float lumC = dot(base, uLumaWeights);
                float shadowGuard = smoothstep(0.0, 0.12, lumC);
                outBase = mix(base, restored, 0.15 + 0.85 * shadowGuard);
                float satBoost = 1.0 + dehazeNorm * 0.16 * (1.0 - t);
                float outLuma = dot(outBase, uLumaWeights);
                outBase = clamp(outLuma + (outBase - outLuma) * satBoost, 0.0, 1.0);
            } else {
                float mist = (-dehazeNorm) * 0.45 * (0.65 + 0.35 * localDark);
                outBase = mix(base, float3(0.92), mist);
            }

            float3 outRgb = (uAllowExtendedRange > 0.5) ? clamp(outBase + ext, -0.75, 1.35) : clamp(outBase, 0.0, 1.0);
            return half4(half3(outRgb * alpha), center.a);
        }
    """

    const val AGSL_CLARITY_SOURCE = """
        uniform shader content;
        uniform float3 uLumaWeights;
        uniform float uClarity;
        uniform float uStepPx;
        uniform float uAllowExtendedRange;

        float sampleLumaClamped(float2 coord) {
            half4 s = content.eval(coord);
            float a = float(s.a);
            float safeA = max(a, 1e-4);
            float3 raw = (a > 0.0) ? (float3(s.rgb) / safeA) : float3(0.0);
            return dot(clamp(raw, 0.0, 1.0), uLumaWeights);
        }

        half4 main(float2 coord) {
            half4 center = content.eval(coord);
            float alpha = float(center.a);
            if (alpha <= 0.0) return half4(0.0);

            float3 rawC = float3(center.rgb) / max(alpha, 1e-4);
            float3 base = clamp(rawC, 0.0, 1.0);
            float3 ext = rawC - base;
            float y11 = dot(base, uLumaWeights);

            float s = uStepPx;
            float y00 = sampleLumaClamped(coord + float2(-s, -s));
            float y10 = sampleLumaClamped(coord + float2(0.0, -s));
            float y20 = sampleLumaClamped(coord + float2(s, -s));
            float y01 = sampleLumaClamped(coord + float2(-s, 0.0));
            float y21 = sampleLumaClamped(coord + float2(s, 0.0));
            float y02 = sampleLumaClamped(coord + float2(-s, s));
            float y12 = sampleLumaClamped(coord + float2(0.0, s));
            float y22 = sampleLumaClamped(coord + float2(s, s));

            float yBlur = (4.0 * y11 + 2.0 * (y01 + y21 + y10 + y12) + (y00 + y20 + y02 + y22)) / 16.0;
            float clarityNorm = uClarity / 100.0;
            float midWeight = clamp(4.0 * y11 * (1.0 - y11), 0.0, 1.0);
            float deltaY = clamp((y11 - yBlur) * clarityNorm * 1.15 * midWeight, -0.28, 0.28);

            float3 outBase = base + deltaY;
            if (clarityNorm > 0.0) {
                float chromaBoost = 1.0 + clarityNorm * 0.08 * midWeight;
                float newY = dot(outBase, uLumaWeights);
                outBase = newY + (outBase - newY) * chromaBoost;
            }

            float3 outRgb = (uAllowExtendedRange > 0.5) ? clamp(outBase + ext, -0.75, 1.35) : clamp(outBase, 0.0, 1.0);
            return half4(half3(outRgb * alpha), center.a);
        }
    """

    const val AGSL_TEXTURE_SOURCE = """
        uniform shader content;
        uniform float3 uLumaWeights;
        uniform float uTexture;
        uniform float uStepPx;
        uniform float uAllowExtendedRange;

        float sampleLumaRaw(float2 coord) {
            half4 s = content.eval(coord);
            float a = float(s.a);
            float safeA = max(a, 1e-4);
            float3 raw = (a > 0.0) ? (float3(s.rgb) / safeA) : float3(0.0);
            float3 rgb = (uAllowExtendedRange > 0.5) ? raw : clamp(raw, 0.0, 1.0);
            return dot(rgb, uLumaWeights);
        }

        half4 main(float2 coord) {
            half4 center = content.eval(coord);
            float alpha = float(center.a);
            if (alpha <= 0.0) return half4(0.0);

            float3 rgbC = float3(center.rgb) / max(alpha, 1e-4);
            if (uAllowExtendedRange <= 0.5) {
                rgbC = clamp(rgbC, 0.0, 1.0);
            }
            float y11 = dot(rgbC, uLumaWeights);

            float s = uStepPx;
            float y00 = sampleLumaRaw(coord + float2(-s, -s));
            float y10 = sampleLumaRaw(coord + float2(0.0, -s));
            float y20 = sampleLumaRaw(coord + float2(s, -s));
            float y01 = sampleLumaRaw(coord + float2(-s, 0.0));
            float y21 = sampleLumaRaw(coord + float2(s, 0.0));
            float y02 = sampleLumaRaw(coord + float2(-s, s));
            float y12 = sampleLumaRaw(coord + float2(0.0, s));
            float y22 = sampleLumaRaw(coord + float2(s, s));

            float yBlur = (4.0 * y11 + 2.0 * (y01 + y21 + y10 + y12) + (y00 + y20 + y02 + y22)) / 16.0;
            float highPass = y11 - yBlur;
            float edgeGuard = 1.0 / (1.0 + abs(highPass) * 6.0);
            float deltaY = clamp(highPass * (uTexture / 100.0) * 1.20 * edgeGuard, -0.22, 0.22);

            float3 outRgb = rgbC + deltaY;
            outRgb = (uAllowExtendedRange > 0.5) ? clamp(outRgb, -0.75, 1.35) : clamp(outRgb, 0.0, 1.0);
            return half4(half3(outRgb * alpha), center.a);
        }
    """

    const val AGSL_GLOW_SOURCE = """
        uniform shader content;
        uniform float3 uLumaWeights;
        uniform float uGlowStrength;
        uniform float uStepPx;
        uniform float uAllowExtendedRange;

        float3 sampleHi(float2 coord, float w) {
            half4 s = content.eval(coord);
            float a = float(s.a);
            float safeA = max(a, 1e-4);
            float3 raw = (a > 0.0) ? (float3(s.rgb) / safeA) : float3(0.0);
            float3 base = clamp(raw, 0.0, 1.0);
            float y = dot(base, uLumaWeights);
            return base * (smoothstep(0.52, 0.92, y) * w);
        }

        half4 main(float2 coord) {
            half4 center = content.eval(coord);
            float alpha = float(center.a);
            if (alpha <= 0.0) return half4(0.0);

            float3 rawC = float3(center.rgb) / max(alpha, 1e-4);
            float3 base = clamp(rawC, 0.0, 1.0);
            float3 ext = rawC - base;

            float s1 = uStepPx;
            float s2 = 2.0 * uStepPx;

            float yC = dot(base, uLumaWeights);
            float3 sumHi = base * (smoothstep(0.52, 0.92, yC) * 4.0);
            sumHi += sampleHi(coord + float2(s1, 0.0), 2.0);
            sumHi += sampleHi(coord + float2(-s1, 0.0), 2.0);
            sumHi += sampleHi(coord + float2(0.0, s1), 2.0);
            sumHi += sampleHi(coord + float2(0.0, -s1), 2.0);
            sumHi += sampleHi(coord + float2(s1, s1), 1.5);
            sumHi += sampleHi(coord + float2(-s1, s1), 1.5);
            sumHi += sampleHi(coord + float2(s1, -s1), 1.5);
            sumHi += sampleHi(coord + float2(-s1, -s1), 1.5);
            sumHi += sampleHi(coord + float2(s2, 0.0), 1.0);
            sumHi += sampleHi(coord + float2(-s2, 0.0), 1.0);
            sumHi += sampleHi(coord + float2(0.0, s2), 1.0);
            sumHi += sampleHi(coord + float2(0.0, -s2), 1.0);

            float3 bClamped = clamp((sumHi / 22.0) * uGlowStrength, 0.0, 0.95);
            float3 outBase = 1.0 - (1.0 - base) * (1.0 - bClamped);
            float3 outRgb = (uAllowExtendedRange > 0.5) ? clamp(outBase + ext, -0.75, 1.35) : clamp(outBase, 0.0, 1.0);
            return half4(half3(outRgb * alpha), center.a);
        }
    """

    const val AGSL_FINISHING_SOURCE = """
        uniform shader content;
        uniform float3 uLumaWeights;
        uniform float2 uImageSize;
        uniform float3 uCropRow0;
        uniform float3 uCropRow1;
        uniform float uFrameAspect;
        uniform float uVignetteAmount;
        uniform float uVignetteMidpoint;
        uniform float uVignetteFeather;
        uniform float uGrainAmount;
        uniform float uGrainSize;
        uniform float uAllowExtendedRange;

        float hash12(float2 p) {
            float3 p3 = fract(float3(p.xyx) * 0.1031);
            p3 += dot(p3, p3.yzx + 33.33);
            return fract((p3.x + p3.y) * p3.z);
        }

        float valueNoise(float2 p) {
            float2 i = floor(p);
            float2 f = p - i;
            float2 u = f * f * (3.0 - 2.0 * f);
            float n00 = hash12(i);
            float n10 = hash12(i + float2(1.0, 0.0));
            float n01 = hash12(i + float2(0.0, 1.0));
            float n11 = hash12(i + float2(1.0, 1.0));
            return mix(mix(n00, n10, u.x), mix(n01, n11, u.x), u.y);
        }

        half4 main(float2 coord) {
            half4 center = content.eval(coord);
            float alpha = float(center.a);
            if (alpha <= 0.0) return half4(0.0);

            float3 rgb = float3(center.rgb) / max(alpha, 1e-4);
            if (uAllowExtendedRange <= 0.5) {
                rgb = clamp(rgb, 0.0, 1.0);
            }

            float2 uv = coord / max(uImageSize, float2(1.0));
            float cu = dot(uCropRow0.xy, uv) + uCropRow0.z;
            float cv = dot(uCropRow1.xy, uv) + uCropRow1.z;

            if (uVignetteAmount != 0.0) {
                float dx = cu * 2.0 - 1.0;
                float dy = cv * 2.0 - 1.0;
                float dist = sqrt(dx * dx + dy * dy) * 0.70710677;
                float midpoint = 0.15 + (uVignetteMidpoint / 100.0) * 0.75;
                float feather = 0.08 + (uVignetteFeather / 100.0) * 0.65;
                float inner = max(midpoint - feather * 0.5, 0.0);
                float outer = max(min(midpoint + feather * 0.5, 1.35), inner + 0.01);
                float mask = smoothstep(inner, outer, dist);
                float amt = uVignetteAmount / 100.0;
                if (amt < 0.0) {
                    float gain = exp2(amt * 2.1 * mask);
                    rgb *= gain;
                } else {
                    float lift = amt * 0.42 * mask;
                    float3 base = clamp(rgb, 0.0, 1.0);
                    rgb = base + (1.0 - base) * lift + (rgb - base);
                }
            }

            if (uGrainAmount > 0.0) {
                float grainFreq = 950.0 + (uGrainSize / 100.0) * (220.0 - 950.0);
                float aspect = max(uFrameAspect, 1e-3);
                float scaleGx = grainFreq * ((aspect >= 1.0) ? 1.0 : aspect);
                float scaleGy = grainFreq * ((aspect >= 1.0) ? (1.0 / aspect) : 1.0);
                float2 gp = float2(cu * scaleGx, cv * scaleGy);
                float n = 0.72 * valueNoise(gp) + 0.28 * valueNoise(gp * 2.03 + float2(17.3, 31.7)) - 0.5;
                float3 base = clamp(rgb, 0.0, 1.0);
                float y = dot(base, uLumaWeights);
                float lumaWeight = 0.25 + 0.75 * clamp(4.0 * y * (1.0 - y), 0.0, 1.0);
                float delta = n * (uGrainAmount / 100.0) * 0.18 * lumaWeight;
                rgb += delta;
            }

            rgb = (uAllowExtendedRange > 0.5) ? clamp(rgb, -0.75, 1.35) : clamp(rgb, 0.0, 1.0);
            return half4(half3(rgb * alpha), center.a);
        }
    """

    const val AGSL_OPTICS_WARP_SOURCE = """
        uniform shader content;
        uniform float2 uImageSize;
        uniform float2 uDistortionK;
        uniform float2 uAspectScale;
        uniform float uInscribedScale;
        uniform float uHasDistortion;
        uniform float uHasCa;
        uniform float uDefringeAmount;
        uniform float uHasLensVignette;
        uniform float uLensVignette;
        uniform float uResScale;
        uniform float3 uLumaWeights;
        uniform float uAllowExtendedRange;

        float3 sampleUnpremulRgb(float2 sampleCoord) {
            float2 clampedCoord = clamp(sampleCoord, float2(0.5), max(uImageSize - float2(0.5), float2(0.5)));
            half4 s = content.eval(clampedCoord);
            float a = float(s.a);
            float safeA = max(a, 1e-4);
            float3 raw = (a > 0.0) ? (float3(s.rgb) / safeA) : float3(0.0);
            return (uAllowExtendedRange > 0.5) ? raw : clamp(raw, 0.0, 1.0);
        }

        half4 main(float2 coord) {
            float2 safeSize = max(uImageSize, float2(1.0));
            float2 uv = coord / safeSize;
            float2 duv = uv - float2(0.5);
            float2 dxy = duv * 2.0 * uAspectScale;
            float r2 = dot(dxy, dxy);

            float2 sampleCoord = coord;
            if (uHasDistortion > 0.5) {
                float factor = uInscribedScale * (1.0 + uDistortionK.x * r2 + uDistortionK.y * r2 * r2);
                float2 srcUv = clamp(float2(0.5) + duv * factor, float2(0.0), float2(1.0));
                sampleCoord = srcUv * safeSize;
            }
            float2 clampedCenter = clamp(sampleCoord, float2(0.5), max(safeSize - float2(0.5), float2(0.5)));
            half4 centerSample = content.eval(clampedCenter);
            float alpha = float(centerSample.a);
            if (alpha <= 0.0) return half4(0.0);

            float3 rgb = float3(centerSample.rgb) / max(alpha, 1e-4);
            if (uAllowExtendedRange <= 0.5) {
                rgb = clamp(rgb, 0.0, 1.0);
            }

            if (uHasCa > 0.5 && uDefringeAmount > 0.0 && r2 > 1e-8) {
                float rDist = sqrt(r2);
                float2 radDir = dxy / rDist;
                float stepPx = (0.75 + 1.15 * rDist) * uResScale;
                float3 rgbIn = sampleUnpremulRgb(clampedCenter - radDir * stepPx);
                float3 rgbOut = sampleUnpremulRgb(clampedCenter + radDir * stepPx);
                float radialEdge = abs(rgbOut.g - rgbIn.g);
                float edgeW = smoothstep(0.08, 0.30, radialEdge) * (uDefringeAmount / 100.0);
                if (edgeW > 0.0) {
                    float dRc = rgb.r - rgb.g;
                    float dRin = rgbIn.r - rgbIn.g;
                    float dRout = rgbOut.r - rgbOut.g;
                    float targetDr = clamp(dRc, min(dRin, dRout), max(dRin, dRout));

                    float dBc = rgb.b - rgb.g;
                    float dBin = rgbIn.b - rgbIn.g;
                    float dBout = rgbOut.b - rgbOut.g;
                    float targetDb = clamp(dBc, min(dBin, dBout), max(dBin, dBout));

                    rgb.r += (rgb.g + targetDr - rgb.r) * edgeW;
                    rgb.b += (rgb.g + targetDb - rgb.b) * edgeW;
                }
            }

            if (uHasLensVignette > 0.5) {
                float r2c = clamp(r2, 0.0, 1.0);
                float falloff = r2c * (0.60 + 0.40 * r2c);
                float vNorm = clamp(uLensVignette / 100.0, -1.0, 1.0);
                if (vNorm > 0.0) {
                    float baseGain = exp2(vNorm * 1.15 * falloff);
                    float lum = clamp(dot(rgb, uLumaWeights), 0.0, 1.0);
                    float shoulder = smoothstep(0.65, 1.0, lum);
                    float3 lifted = rgb * baseGain;
                    float3 softHi = float3(1.0) - (float3(1.0) - rgb) / max(baseGain, 1.0);
                    rgb = mix(lifted, softHi, shoulder);
                } else if (vNorm < 0.0) {
                    float darkGain = exp2(vNorm * 1.35 * falloff);
                    rgb *= darkGain;
                }
            }

            rgb = (uAllowExtendedRange > 0.5) ? clamp(rgb, -0.75, 1.35) : clamp(rgb, 0.0, 1.0);
            return half4(half3(rgb * alpha), centerSample.a);
        }
    """

    const val AGSL_OPTICS_DEFRINGE_SOURCE = """
        uniform shader content;
        uniform float2 uImageSize;
        uniform float3 uLumaWeights;
        uniform float uDefringeAmount;
        uniform float uStepPx;
        uniform float uAllowExtendedRange;

        float sampleLumaClamped(float2 coord) {
            float2 safeCoord = clamp(coord, float2(0.5), max(uImageSize - float2(0.5), float2(0.5)));
            half4 s = content.eval(safeCoord);
            float a = float(s.a);
            float safeA = max(a, 1e-4);
            float3 raw = (a > 0.0) ? (float3(s.rgb) / safeA) : float3(0.0);
            return dot(clamp(raw, 0.0, 1.0), uLumaWeights);
        }

        half4 main(float2 coord) {
            half4 center = content.eval(coord);
            float alpha = float(center.a);
            if (alpha <= 0.0) return half4(0.0);

            float3 rawC = float3(center.rgb) / max(alpha, 1e-4);
            float3 base = clamp(rawC, 0.0, 1.0);
            float3 ext = rawC - base;

            float purpleExcess = min(base.r, base.b) - base.g;
            float greenExcess = base.g - max(base.r, base.b);
            float fringeW = max(smoothstep(0.04, 0.22, purpleExcess), smoothstep(0.04, 0.22, greenExcess));
            if (fringeW <= 0.0) {
                return center;
            }

            float s = uStepPx;
            float y00 = sampleLumaClamped(coord + float2(-s, -s));
            float y10 = sampleLumaClamped(coord + float2(0.0, -s));
            float y20 = sampleLumaClamped(coord + float2(s, -s));
            float y01 = sampleLumaClamped(coord + float2(-s, 0.0));
            float y11 = dot(base, uLumaWeights);
            float y21 = sampleLumaClamped(coord + float2(s, 0.0));
            float y02 = sampleLumaClamped(coord + float2(-s, s));
            float y12 = sampleLumaClamped(coord + float2(0.0, s));
            float y22 = sampleLumaClamped(coord + float2(s, s));

            float minY = min(min(min(y00, y10), min(y20, y01)), min(min(y11, y21), min(y02, min(y12, y22))));
            float maxY = max(max(max(y00, y10), max(y20, y01)), max(max(y11, y21), max(y02, max(y12, y22))));
            float lumaContrast = maxY - minY;
            float edgeGate = smoothstep(0.16, 0.42, lumaContrast);
            float brightGuard = smoothstep(0.35, 0.65, maxY);
            float strength = (uDefringeAmount / 100.0) * edgeGate * brightGuard * fringeW * 0.92;

            float3 outBase = base + (float3(y11) - base) * strength;
            float3 outRgb = (uAllowExtendedRange > 0.5) ? clamp(outBase + ext, -0.75, 1.35) : clamp(outBase, 0.0, 1.0);
            return half4(half3(outRgb * alpha), center.a);
        }
    """

    private val lutLock = Any()
    private var ringSlot = 0
    private val lutPixelScratch = IntArray(ToneCurveMath.LUT_SIZE)
    private val lutBitmaps: Array<Bitmap?> = arrayOfNulls(LUT_RING_SLOTS)
    private var fallbackShader: BitmapShader? = null

    fun isSupported(): Boolean = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU

    @RequiresApi(Build.VERSION_CODES.TIRAMISU)
    fun createRuntimeShader(
        adjustments: EditAdjustments,
        workingColorSpace: WorkingColorSpace = WorkingColorSpace.SRGB,
    ): RuntimeShader {
        val validated = adjustments.validated()
        val hasCurves = validated.hasToneCurveChanges
        val curveShader = if (hasCurves) {
            val lut = ToneCurveMath.buildCompositeLut(validated.toneCurves)
            buildOrReuseLutShader(lut)
        } else {
            getFallbackLutShader()
        }

        val hsl = validated.hsl
        val hasHsl = validated.hasHslChanges
        val compiledGrading = ColorGradingMath.compile(validated.colorGrading, workingColorSpace)
        val hasGrading = !compiledGrading.isIdentity

        return RuntimeShader(AGSL_SOURCE).apply {
            setInputBuffer("uCurveLut", curveShader)
            setFloatUniform("uHasCurves", if (hasCurves) 1f else 0f)
            setFloatUniform("uExposure", validated.exposure)
            setFloatUniform("uBrightness", validated.brightness)
            setFloatUniform("uContrast", validated.contrast)
            setFloatUniform("uHighlights", validated.highlights)
            setFloatUniform("uShadows", validated.shadows)
            setFloatUniform("uWhites", validated.whites)
            setFloatUniform("uBlacks", validated.blacks)
            setFloatUniform("uTemperature", validated.temperature)
            setFloatUniform("uTint", validated.tint)
            setFloatUniform("uSaturation", validated.saturation)
            setFloatUniform("uVibrance", validated.vibrance)
            setFloatUniform(
                "uLumaWeights",
                workingColorSpace.lumaR,
                workingColorSpace.lumaG,
                workingColorSpace.lumaB,
            )
            setFloatUniform(
                "uAllowExtendedRange",
                if (workingColorSpace == WorkingColorSpace.DISPLAY_P3) 1f else 0f,
            )
            setFloatUniform("uHasHsl", if (hasHsl) 1f else 0f)
            setFloatUniform("uHslHue0", hsl.red.hue, hsl.orange.hue, hsl.yellow.hue, hsl.green.hue)
            setFloatUniform("uHslHue1", hsl.aqua.hue, hsl.blue.hue, hsl.purple.hue, hsl.magenta.hue)
            setFloatUniform(
                "uHslSat0",
                hsl.red.saturation,
                hsl.orange.saturation,
                hsl.yellow.saturation,
                hsl.green.saturation,
            )
            setFloatUniform(
                "uHslSat1",
                hsl.aqua.saturation,
                hsl.blue.saturation,
                hsl.purple.saturation,
                hsl.magenta.saturation,
            )
            setFloatUniform(
                "uHslLum0",
                hsl.red.luminance,
                hsl.orange.luminance,
                hsl.yellow.luminance,
                hsl.green.luminance,
            )
            setFloatUniform(
                "uHslLum1",
                hsl.aqua.luminance,
                hsl.blue.luminance,
                hsl.purple.luminance,
                hsl.magenta.luminance,
            )
            setFloatUniform("uHasColorGrading", if (hasGrading) 1f else 0f)
            setFloatUniform(
                "uGradeShadowTint",
                compiledGrading.shadowTintR,
                compiledGrading.shadowTintG,
                compiledGrading.shadowTintB,
            )
            setFloatUniform(
                "uGradeMidtoneTint",
                compiledGrading.midtoneTintR,
                compiledGrading.midtoneTintG,
                compiledGrading.midtoneTintB,
            )
            setFloatUniform(
                "uGradeHighlightTint",
                compiledGrading.highlightTintR,
                compiledGrading.highlightTintG,
                compiledGrading.highlightTintB,
            )
            setFloatUniform(
                "uGradeLum",
                compiledGrading.shadowLum,
                compiledGrading.midtoneLum,
                compiledGrading.highlightLum,
            )
            setFloatUniform(
                "uGradeBlendBalance",
                compiledGrading.blending,
                compiledGrading.balance,
            )
        }
    }

    @RequiresApi(Build.VERSION_CODES.TIRAMISU)
    fun createRenderEffect(
        adjustments: EditAdjustments,
        workingColorSpace: WorkingColorSpace = WorkingColorSpace.SRGB,
        renderWidthPx: Int = 0,
        renderHeightPx: Int = 0,
    ): RenderEffect {
        val validated = adjustments.validated()
        val optics = validated.optics
        val detail = validated.detail
        val effects = validated.effects
        val effW = if (renderWidthPx > 0) renderWidthPx else FALLBACK_RENDER_WIDTH_PX
        val effH = if (renderHeightPx > 0) renderHeightPx else FALLBACK_RENDER_HEIGHT_PX

        var currentEffect: RenderEffect? = null

        fun chain(nextEffect: RenderEffect) {
            val previous = currentEffect
            currentEffect = if (previous != null) {
                RenderEffect.createChainEffect(nextEffect, previous)
            } else {
                nextEffect
            }
        }

        if (!optics.isIdentity) {
            chain(
                RenderEffect.createRuntimeShaderEffect(
                    createOpticsWarpShader(
                        optics = optics,
                        workingColorSpace = workingColorSpace,
                        renderWidthPx = effW,
                        renderHeightPx = effH,
                    ),
                    INPUT_SHADER_NAME,
                ),
            )
            if (optics.hasActiveDefringe) {
                chain(
                    RenderEffect.createRuntimeShaderEffect(
                        createOpticsDefringeShader(
                            optics = optics,
                            workingColorSpace = workingColorSpace,
                            renderWidthPx = effW,
                            renderHeightPx = effH,
                        ),
                        INPUT_SHADER_NAME,
                    ),
                )
            }
        }

        if (validated.hasPointPixelChanges || (!validated.hasOpticsChanges && !validated.hasDetailChanges && !validated.hasEffectsChanges)) {
            chain(
                RenderEffect.createRuntimeShaderEffect(
                    createRuntimeShader(validated, workingColorSpace),
                    INPUT_SHADER_NAME,
                ),
            )
        }

        if (detail.hasNoiseReduction) {
            chain(
                RenderEffect.createRuntimeShaderEffect(
                    createNoiseReductionShader(detail, workingColorSpace),
                    INPUT_SHADER_NAME,
                ),
            )
        }

        if (detail.hasSharpening) {
            chain(
                RenderEffect.createRuntimeShaderEffect(
                    createSharpenShader(detail, workingColorSpace),
                    INPUT_SHADER_NAME,
                ),
            )
        }

        if (effects.hasDehaze) {
            chain(
                RenderEffect.createRuntimeShaderEffect(
                    createDehazeShader(effects, workingColorSpace),
                    INPUT_SHADER_NAME,
                ),
            )
        }

        if (effects.hasClarity) {
            chain(
                RenderEffect.createRuntimeShaderEffect(
                    createClarityShader(effects, workingColorSpace),
                    INPUT_SHADER_NAME,
                ),
            )
        }

        if (effects.hasTexture) {
            chain(
                RenderEffect.createRuntimeShaderEffect(
                    createTextureShader(effects, workingColorSpace),
                    INPUT_SHADER_NAME,
                ),
            )
        }

        if (effects.hasGlow) {
            chain(
                RenderEffect.createRuntimeShaderEffect(
                    createGlowShader(effects, workingColorSpace),
                    INPUT_SHADER_NAME,
                ),
            )
        }

        if (effects.hasFinishingEffects) {
            val cropTransform = EffectsMath.computeCropFrameTransform(
                sourceWidth = effW,
                sourceHeight = effH,
                geometry = validated.geometry,
            )
            chain(
                RenderEffect.createRuntimeShaderEffect(
                    createFinishingShader(
                        effects = effects,
                        workingColorSpace = workingColorSpace,
                        renderWidthPx = effW,
                        renderHeightPx = effH,
                        cropTransform = cropTransform,
                    ),
                    INPUT_SHADER_NAME,
                ),
            )
        }

        return requireNotNull(currentEffect) { "No RenderEffect stage produced" }
    }

    @RequiresApi(Build.VERSION_CODES.TIRAMISU)
    private fun createOpticsWarpShader(
        optics: OpticsAdjustments,
        workingColorSpace: WorkingColorSpace,
        renderWidthPx: Int,
        renderHeightPx: Int,
    ): RuntimeShader {
        val distortionParams = OpticsMath.computeDistortionParams(
            width = renderWidthPx,
            height = renderHeightPx,
            distortion = if (optics.hasDistortion) optics.distortion else 0f,
        )
        return RuntimeShader(AGSL_OPTICS_WARP_SOURCE).apply {
            applyCommonColorUniforms(workingColorSpace)
            setFloatUniform("uImageSize", renderWidthPx.toFloat(), renderHeightPx.toFloat())
            setFloatUniform("uDistortionK", distortionParams.k1, distortionParams.k2)
            setFloatUniform("uAspectScale", distortionParams.sx, distortionParams.sy)
            setFloatUniform("uInscribedScale", distortionParams.inscribedScale)
            setFloatUniform("uHasDistortion", if (optics.hasDistortion) 1f else 0f)
            setFloatUniform("uHasCa", if (optics.hasChromaticAberration) 1f else 0f)
            setFloatUniform("uDefringeAmount", optics.defringeAmount)
            setFloatUniform("uHasLensVignette", if (optics.hasLensVignette) 1f else 0f)
            setFloatUniform("uLensVignette", optics.lensVignette)
            setFloatUniform("uResScale", 1.0f)
        }
    }

    @RequiresApi(Build.VERSION_CODES.TIRAMISU)
    private fun createOpticsDefringeShader(
        optics: OpticsAdjustments,
        workingColorSpace: WorkingColorSpace,
        renderWidthPx: Int,
        renderHeightPx: Int,
    ): RuntimeShader = RuntimeShader(AGSL_OPTICS_DEFRINGE_SOURCE).apply {
        applyCommonColorUniforms(workingColorSpace)
        setFloatUniform("uImageSize", renderWidthPx.toFloat(), renderHeightPx.toFloat())
        setFloatUniform("uDefringeAmount", optics.defringeAmount)
        setFloatUniform("uStepPx", OpticsMath.computeDefringeStepPx(1.0f))
    }

    @RequiresApi(Build.VERSION_CODES.TIRAMISU)
    private fun createNoiseReductionShader(
        detail: DetailAdjustments,
        workingColorSpace: WorkingColorSpace,
    ): RuntimeShader = RuntimeShader(AGSL_NR_SOURCE).apply {
        applyCommonColorUniforms(workingColorSpace)
        setFloatUniform("uLuminanceNr", detail.luminanceNoiseReduction)
        setFloatUniform("uColorNr", detail.colorNoiseReduction)
        setFloatUniform("uStepPx", 1.0f)
    }

    @RequiresApi(Build.VERSION_CODES.TIRAMISU)
    private fun createSharpenShader(
        detail: DetailAdjustments,
        workingColorSpace: WorkingColorSpace,
    ): RuntimeShader = RuntimeShader(AGSL_SHARPEN_SOURCE).apply {
        applyCommonColorUniforms(workingColorSpace)
        setFloatUniform("uSharpening", detail.sharpening)
        setFloatUniform("uStepPx", detail.sharpeningRadius)
        setFloatUniform("uMasking", detail.sharpeningMasking)
    }

    @RequiresApi(Build.VERSION_CODES.TIRAMISU)
    private fun createDehazeShader(
        effects: EffectsAdjustments,
        workingColorSpace: WorkingColorSpace,
    ): RuntimeShader = RuntimeShader(AGSL_DEHAZE_SOURCE).apply {
        applyCommonColorUniforms(workingColorSpace)
        setFloatUniform("uDehaze", effects.dehaze)
        setFloatUniform("uStepPx", EffectsMath.computeDehazeStepPx(1.0f))
    }

    @RequiresApi(Build.VERSION_CODES.TIRAMISU)
    private fun createClarityShader(
        effects: EffectsAdjustments,
        workingColorSpace: WorkingColorSpace,
    ): RuntimeShader = RuntimeShader(AGSL_CLARITY_SOURCE).apply {
        applyCommonColorUniforms(workingColorSpace)
        setFloatUniform("uClarity", effects.clarity)
        setFloatUniform("uStepPx", EffectsMath.computeClarityStepPx(1.0f))
    }

    @RequiresApi(Build.VERSION_CODES.TIRAMISU)
    private fun createTextureShader(
        effects: EffectsAdjustments,
        workingColorSpace: WorkingColorSpace,
    ): RuntimeShader = RuntimeShader(AGSL_TEXTURE_SOURCE).apply {
        applyCommonColorUniforms(workingColorSpace)
        setFloatUniform("uTexture", effects.texture)
        setFloatUniform("uStepPx", EffectsMath.computeTextureStepPx(1.0f))
    }

    @RequiresApi(Build.VERSION_CODES.TIRAMISU)
    private fun createGlowShader(
        effects: EffectsAdjustments,
        workingColorSpace: WorkingColorSpace,
    ): RuntimeShader = RuntimeShader(AGSL_GLOW_SOURCE).apply {
        applyCommonColorUniforms(workingColorSpace)
        setFloatUniform("uGlowStrength", (effects.glowAmount / 100f) * 0.72f)
        setFloatUniform("uStepPx", EffectsMath.computeGlowStepPx(effects, 1.0f))
    }

    @RequiresApi(Build.VERSION_CODES.TIRAMISU)
    private fun createFinishingShader(
        effects: EffectsAdjustments,
        workingColorSpace: WorkingColorSpace,
        renderWidthPx: Int,
        renderHeightPx: Int,
        cropTransform: EffectsMath.CropFrameTransform,
    ): RuntimeShader = RuntimeShader(AGSL_FINISHING_SOURCE).apply {
        applyCommonColorUniforms(workingColorSpace)
        setFloatUniform("uImageSize", renderWidthPx.toFloat(), renderHeightPx.toFloat())
        setFloatUniform("uCropRow0", cropTransform.r0x, cropTransform.r0y, cropTransform.r0z)
        setFloatUniform("uCropRow1", cropTransform.r1x, cropTransform.r1y, cropTransform.r1z)
        setFloatUniform("uFrameAspect", cropTransform.frameAspect)
        setFloatUniform("uVignetteAmount", effects.vignetteAmount)
        setFloatUniform("uVignetteMidpoint", effects.vignetteMidpoint)
        setFloatUniform("uVignetteFeather", effects.vignetteFeather)
        setFloatUniform("uGrainAmount", effects.grainAmount)
        setFloatUniform("uGrainSize", effects.grainSize)
    }

    @RequiresApi(Build.VERSION_CODES.TIRAMISU)
    private fun RuntimeShader.applyCommonColorUniforms(workingColorSpace: WorkingColorSpace) {
        setFloatUniform(
            "uLumaWeights",
            workingColorSpace.lumaR,
            workingColorSpace.lumaG,
            workingColorSpace.lumaB,
        )
        setFloatUniform(
            "uAllowExtendedRange",
            if (workingColorSpace == WorkingColorSpace.DISPLAY_P3) 1f else 0f,
        )
    }

    private fun buildOrReuseLutShader(lut: ToneCurveMath.CompositeCurveLut): BitmapShader {
        synchronized(lutLock) {
            ToneCurveMath.packLutToArgbPixels(lut, lutPixelScratch)
            val idx = ringSlot
            ringSlot = (ringSlot + 1) % LUT_RING_SLOTS
            val bmp = lutBitmaps[idx] ?: createBitmap(ToneCurveMath.LUT_SIZE, 1).also {
                lutBitmaps[idx] = it
            }
            bmp.setPixels(lutPixelScratch, 0, ToneCurveMath.LUT_SIZE, 0, 0, ToneCurveMath.LUT_SIZE, 1)
            return BitmapShader(bmp, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP)
        }
    }

    private fun getFallbackLutShader(): BitmapShader {
        synchronized(lutLock) {
            return fallbackShader ?: run {
                val bmp = createBitmap(1, 1)
                bmp.eraseColor(-0x1)
                BitmapShader(bmp, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP).also {
                    fallbackShader = it
                }
            }
        }
    }
}
