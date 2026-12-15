package com.yms.pulseguard

import android.Manifest
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.util.Log
import androidx.core.content.ContextCompat

class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        val action = intent?.action ?: return
        if (action != Intent.ACTION_BOOT_COMPLETED && action != Intent.ACTION_MY_PACKAGE_REPLACED) {
            return
        }

        if (!PulseMonitorState.isAutoStartEnabled(context)) {
            Log.i("BootReceiver", "Auto-start disabled by user; skipping service start")
            return
        }

        val hasSensorPerm = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.BODY_SENSORS
        ) == PackageManager.PERMISSION_GRANTED || ContextCompat.checkSelfPermission(
            context,
            "android.permission.health.READ_HEART_RATE"
        ) == PackageManager.PERMISSION_GRANTED

        if (!hasSensorPerm) {
            Log.w("BootReceiver", "Heart rate / BODY_SENSORS permission missing; cannot start on boot")
            return
        }

        val hasBgSensorPerm = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            val hasHealthBg = ContextCompat.checkSelfPermission(
                context,
                "android.permission.health.READ_HEALTH_DATA_IN_BACKGROUND"
            ) == PackageManager.PERMISSION_GRANTED
            val hasBodySensorsBg = ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.BODY_SENSORS_BACKGROUND
            ) == PackageManager.PERMISSION_GRANTED
            if (Build.VERSION.SDK_INT >= 36) {
                hasHealthBg || hasBodySensorsBg
            } else {
                hasBodySensorsBg
            }
        } else {
            true
        }

        if (!hasBgSensorPerm) {
            Log.w("BootReceiver", "Background health/sensor permission missing (API ${Build.VERSION.SDK_INT}); skipping boot start")
            return
        }

        try {
            Log.i("BootReceiver", "Starting PulseMonitorService on $action")
            PulseMonitorService.start(context)
        } catch (e: Exception) {
            Log.e("BootReceiver", "Failed to start PulseMonitorService on boot", e)
        }
    }
}
