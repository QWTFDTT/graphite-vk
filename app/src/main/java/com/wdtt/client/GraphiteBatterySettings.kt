package com.wdtt.client

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.PowerManager
import android.provider.Settings

/** Permission preferences are independent of VPN profiles, versions and server imports. */
internal object GraphiteBatterySettings {
    private const val PREFS = "graphite-permission-prompts"
    private const val PROMPTED = "battery-exemption-prompted-v1"

    @Synchronized
    fun claimAutomaticPrompt(context: Context): Boolean {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val pm = context.getSystemService(Context.POWER_SERVICE) as? PowerManager ?: return false
        val alreadyExempt = runCatching { pm.isIgnoringBatteryOptimizations(context.packageName) }.getOrDefault(true)
        val prompted = prefs.getBoolean(PROMPTED, false)
        if (prompted) return false
        // Persist BEFORE opening the system dialog, including cancellation/failure/recreation.
        if (!prefs.edit().putBoolean(PROMPTED, true).commit()) return false
        return GraphiteCompatibilityPolicy.shouldPromptBattery(alreadyExempt, prompted)
    }

    fun requestIntent(context: Context): Intent = Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS).apply {
        data = Uri.parse("package:${context.packageName}")
    }

    fun detailsIntent(context: Context): Intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
        data = Uri.parse("package:${context.packageName}")
    }
}
