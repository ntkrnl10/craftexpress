package com.craftexpress.app.editing.color

import android.app.Activity
import android.content.Context
import android.content.pm.ActivityInfo
import android.os.Build
import android.view.Display

/**
 * Checks display wide-gamut and HDR headroom capability and configures the activity window mode
 * safely without requesting unsupported modes on older devices.
 */
object DisplayColorCapability {

    fun isWideColorGamutSupported(context: Context): Boolean =
        context.resources.configuration.isScreenWideColorGamut

    fun isHdrDisplaySupported(activity: Activity): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            return false
        }
        val display: Display? = activity.display
        return display?.isHdrSdrRatioAvailable == true || isWideColorGamutSupported(activity)
    }

    fun applyWindowColorMode(activity: Activity): Boolean {
        if (isWideColorGamutSupported(activity)) {
            activity.window.colorMode = ActivityInfo.COLOR_MODE_WIDE_COLOR_GAMUT
            return true
        }
        return false
    }

    /**
     * Enables Android 14+ HDR display headroom while viewing/editing HDR or Ultra HDR assets,
     * falling back gracefully to wide-color-gamut or default on older/SDR hardware.
     */
    fun applyHdrHeadroom(activity: Activity, enableHdr: Boolean) {
        if (enableHdr && Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE && isHdrDisplaySupported(activity)) {
            activity.window.colorMode = ActivityInfo.COLOR_MODE_HDR
            return
        }
        if (!applyWindowColorMode(activity)) {
            activity.window.colorMode = ActivityInfo.COLOR_MODE_DEFAULT
        }
    }

    fun restoreDefaultWindowColorMode(activity: Activity) {
        if (!applyWindowColorMode(activity)) {
            activity.window.colorMode = ActivityInfo.COLOR_MODE_DEFAULT
        }
    }
}
