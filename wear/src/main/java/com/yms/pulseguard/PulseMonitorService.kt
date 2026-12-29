package com.yms.pulseguard

import android.app.ActivityOptions
import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.os.SystemClock
import android.util.Log
import androidx.core.app.NotificationCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.sqrt

class PulseMonitorService : Service(), SensorEventListener {

    companion object {
        private const val TAG = "PulseMonitorService"
        private const val CHANNEL_MONITOR = "pulse_monitor_channel"
        private const val CHANNEL_ALERT = "pulse_alert_channel"
        private const val NOTIF_MONITOR_ID = 1001
        private const val NOTIF_ALERT_ID = 1002
        private const val ACTION_CHECK_VITALS = "com.yms.pulseguard.ACTION_CHECK_VITALS"

        // Battery & BioActive PPG friendly check cadence (never hold HR > 10s to prevent off-body lock!)
        private const val CHECK_INTERVAL_MS = 15_000L
        private const val DOZE_WAKE_INTERVAL_MS = 180_000L // 3 min duty cycle
        private const val HR_PROBE_INTERVAL_MS = 180_000L  // Probe HR every 3 min when still
        private const val HR_PROBE_MAX_MS = 10_000L        // Hard cap per probe (with PARTIAL_WAKE_LOCK)
        private const val NO_HR_RECHECK_DELAY_MS = 20_000L // Cooldown before 2nd confirmation probe
        private const val STILL_BEFORE_PROBE_MS = 10_000L
        private const val ACCEL_BATCH_LATENCY_US = 5_000_000 // 5s hardware FIFO batching

        // Trigger alert if on wrist, stationary >= 30s, and 2 consecutive awake HR probes fail
        private const val STATIONARY_THRESHOLD_MS = 30_000L
        private const val MOVEMENT_DELTA_THRESHOLD = 1.2f

        // Hard fall detection: impact >= 26 m/s^2 (~2.65G), then motionless for 15s
        private const val FALL_IMPACT_THRESHOLD = 26.0f
        private const val FALL_SETTLE_MS = 2_500L
        private const val FALL_STILLNESS_MS = 15_000L
        private const val POST_FALL_MOVE_THRESHOLD = 2.2f

        // Critical HR while stationary: < 40 BPM or >= 165 BPM confirmed across 2 probes
        private const val CRITICAL_LOW_HR = 40
        private const val CRITICAL_HIGH_HR = 165
        private const val CRITICAL_HR_STATIONARY_MS = 20_000L

        fun start(context: Context) {
            PulseMonitorState.setAutoStartEnabled(context, true)
            val intent = Intent(context, PulseMonitorService::class.java)
            context.startForegroundService(intent)
        }

        fun stop(context: Context) {
            PulseMonitorState.setAutoStartEnabled(context, false)
            context.stopService(Intent(context, PulseMonitorService::class.java))
        }
    }

    private lateinit var sensorManager: SensorManager
    private var offBodySensor: Sensor? = null
    private var hrSensor: Sensor? = null
    private var accelSensor: Sensor? = null

    private val stateLock = Any()
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var monitorJob: Job? = null
    private var hrProbeTimeoutJob: Job? = null
    private var hrProbeWakeLock: PowerManager.WakeLock? = null

    @Volatile private var isOnWrist: Boolean = false
    @Volatile private var vitalsSensorsActive: Boolean = false
    @Volatile private var hrProbeActive: Boolean = false
    @Volatile private var hrProbeStartMs: Long = 0L
    @Volatile private var lastHrProbeEndMs: Long = 0L
    @Volatile private var consecutiveNoHrProbes: Int = 0
    @Volatile private var consecutiveAbnormalHrProbes: Int = 0
    @Volatile private var lastHrBpm: Int = 0
    @Volatile private var lastValidHrTimeMs: Long = 0L
    @Volatile private var lastMovementTimeMs: Long = 0L
    @Volatile private var pendingFallImpactMs: Long = 0L

    override fun onCreate() {
        super.onCreate()
        sensorManager = getSystemService(Context.SENSOR_SERVICE) as SensorManager
        offBodySensor = sensorManager.getDefaultSensor(Sensor.TYPE_LOW_LATENCY_OFFBODY_DETECT)
        // Prefer non-wakeup HR sensor to avoid continuous wake-up PPG / off-body sensor hub conflicts
        hrSensor = sensorManager.getDefaultSensor(Sensor.TYPE_HEART_RATE, false)
            ?: sensorManager.getDefaultSensor(Sensor.TYPE_HEART_RATE)
        accelSensor = sensorManager.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
        createNotificationChannels()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_CHECK_VITALS) {
            if (!PulseMonitorState.state.value.isMonitoring) {
                cancelDozeCheckAlarm()
                stopSelf(startId)
                return START_NOT_STICKY
            }
            if (isOnWrist) {
                scheduleDozeCheckAlarm()
                checkVitals()
            } else {
                cancelDozeCheckAlarm()
            }
            return START_STICKY
        }

        val now = System.currentTimeMillis()
        synchronized(stateLock) {
            stopHrProbe("service_start")
            monitorJob?.cancel()
            monitorJob = null
            lastValidHrTimeMs = now
            lastMovementTimeMs = now
        }

        val notification = buildMonitorNotification("Nabız takibi aktif")
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                startForeground(NOTIF_MONITOR_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_HEALTH)
            } else {
                startForeground(NOTIF_MONITOR_ID, notification)
            }
        } catch (e: Exception) {
            Log.e(TAG, "Failed to startForeground for health service", e)
            PulseMonitorState.update { it.copy(isMonitoring = false) }
            stopSelf(startId)
            return START_NOT_STICKY
        }

        PulseMonitorState.update { it.copy(isMonitoring = true) }
        registerOffBodyListener()

        return START_STICKY
    }

    private fun registerOffBodyListener() {
        sensorManager.unregisterListener(this)
        vitalsSensorsActive = false

        val offBody = offBodySensor
        if (offBody != null) {
            // Passive wake-up sensor; immediately delivers current on/off-wrist state
            sensorManager.registerListener(this, offBody, SensorManager.SENSOR_DELAY_NORMAL)
        } else {
            Log.w(TAG, "Off-body sensor not available; defaulting to on-wrist")
            onWristStateChanged(true)
        }
    }

    private fun onWristStateChanged(onWristNow: Boolean) {
        val now = System.currentTimeMillis()
        isOnWrist = onWristNow
        PulseMonitorState.update { it.copy(isOnWrist = onWristNow) }

        if (onWristNow) {
            lastValidHrTimeMs = now
            lastMovementTimeMs = now
            pendingFallImpactMs = 0L
            consecutiveNoHrProbes = 0
            consecutiveAbnormalHrProbes = 0
            enableVitalsMonitoring()
        } else {
            // Off-wrist / charging: shut down HR, accelerometer, loops, and alarms for ~0 battery drain
            lastHrBpm = 0
            pendingFallImpactMs = 0L
            consecutiveNoHrProbes = 0
            consecutiveAbnormalHrProbes = 0
            PulseMonitorState.update { it.copy(heartRateBpm = 0) }
            disableVitalsMonitoring()
        }
    }

    private fun enableVitalsMonitoring() {
        if (vitalsSensorsActive) return
        vitalsSensorsActive = true

        accelSensor?.let {
            // Hardware FIFO batching (5s) avoids waking CPU continuously and never conflicts with BioActive PPG
            sensorManager.registerListener(this, it, SensorManager.SENSOR_DELAY_NORMAL, ACCEL_BATCH_LATENCY_US)
        }

        // Brief initial HR probe to populate UI, then duty-cycled only when still
        startHrProbe("initial")

        scheduleDozeCheckAlarm()
        monitorJob?.cancel()
        monitorJob = serviceScope.launch {
            while (isActive && isOnWrist) {
                checkVitals()
                delay(CHECK_INTERVAL_MS)
            }
        }
        Log.i(TAG, "On-wrist: vitals monitoring ENABLED (duty-cycled HR)")
    }

    private fun disableVitalsMonitoring() {
        stopHrProbe("off_wrist")
        if (!vitalsSensorsActive && monitorJob == null) {
            cancelDozeCheckAlarm()
            return
        }
        vitalsSensorsActive = false
        monitorJob?.cancel()
        monitorJob = null
        cancelDozeCheckAlarm()

        accelSensor?.let { sensorManager.unregisterListener(this, it) }
        Log.i(TAG, "Off-wrist: vitals sensors & alarms PAUSED to save battery")
    }

    private fun startHrProbe(reason: String) {
        synchronized(stateLock) {
            if (hrProbeActive || !isOnWrist) return
            val sensor = hrSensor ?: run {
                Log.w(TAG, "Heart rate sensor not available")
                return
            }
            hrProbeActive = true
            hrProbeStartMs = System.currentTimeMillis()
            acquireHrProbeWakeLock()
            sensorManager.registerListener(this, sensor, SensorManager.SENSOR_DELAY_NORMAL)
            hrProbeTimeoutJob?.cancel()
            hrProbeTimeoutJob = serviceScope.launch {
                delay(HR_PROBE_MAX_MS)
                onHrProbeTimeout()
            }
            Log.d(TAG, "HR probe STARTED ($reason)")
        }
    }

    private fun stopHrProbe(reason: String) {
        synchronized(stateLock) {
            hrProbeTimeoutJob?.cancel()
            hrProbeTimeoutJob = null
            releaseHrProbeWakeLock()
            if (!hrProbeActive) return
            hrProbeActive = false
            lastHrProbeEndMs = System.currentTimeMillis()
            hrSensor?.let { sensorManager.unregisterListener(this, it) }
            Log.d(TAG, "HR probe STOPPED ($reason)")
        }
    }

    private fun acquireHrProbeWakeLock() {
        try {
            if (hrProbeWakeLock == null) {
                val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
                hrProbeWakeLock = pm.newWakeLock(
                    PowerManager.PARTIAL_WAKE_LOCK,
                    "PulseGuard:HrProbeWakeLock"
                ).apply { setReferenceCounted(false) }
            }
            hrProbeWakeLock?.acquire(HR_PROBE_MAX_MS + 2_000L)
        } catch (e: Exception) {
            Log.w(TAG, "Failed to acquire HR probe WakeLock", e)
        }
    }

    private fun releaseHrProbeWakeLock() {
        try {
            hrProbeWakeLock?.let { if (it.isHeld) it.release() }
        } catch (e: Exception) {
            Log.w(TAG, "Failed to release HR probe WakeLock", e)
        }
    }

    private fun onHrProbeTimeout() {
        synchronized(stateLock) {
            if (!hrProbeActive) return
            val now = System.currentTimeMillis()
            val gotValidHrThisProbe = lastValidHrTimeMs >= hrProbeStartMs
            stopHrProbe("probe_timeout")

            val currentState = PulseMonitorState.state.value
            if (!isOnWrist || currentState.alertActive || now < PulseMonitorState.cooldownUntilMs) {
                consecutiveNoHrProbes = 0
                return
            }

            val stationaryDuration = now - lastMovementTimeMs
            if (!gotValidHrThisProbe && stationaryDuration >= STATIONARY_THRESHOLD_MS) {
                consecutiveNoHrProbes++
                if (consecutiveNoHrProbes >= 2) {
                    Log.w(TAG, "CRITICAL: On-wrist, stationary ${stationaryDuration}ms, 2 consecutive awake HR probes failed -> launching AlertActivity")
                    consecutiveNoHrProbes = 0
                    triggerAlertScreen(isTest = false, countdownSeconds = 120, reason = "no_pulse")
                } else {
                    Log.w(TAG, "No HR during awake probe #1; releasing PPG and scheduling recheck in ${NO_HR_RECHECK_DELAY_MS}ms")
                    scheduleDozeCheckAlarm(NO_HR_RECHECK_DELAY_MS)
                }
            } else {
                consecutiveNoHrProbes = 0
            }
        }
    }

    private fun dozeCheckPendingIntent(): PendingIntent {
        val intent = Intent(this, PulseMonitorService::class.java).apply {
            action = ACTION_CHECK_VITALS
        }
        return PendingIntent.getForegroundService(
            this,
            2001,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    private fun scheduleDozeCheckAlarm(delayMs: Long = DOZE_WAKE_INTERVAL_MS) {
        val am = getSystemService(Context.ALARM_SERVICE) as AlarmManager
        am.setAndAllowWhileIdle(
            AlarmManager.ELAPSED_REALTIME_WAKEUP,
            SystemClock.elapsedRealtime() + delayMs,
            dozeCheckPendingIntent()
        )
    }

    private fun cancelDozeCheckAlarm() {
        val am = getSystemService(Context.ALARM_SERVICE) as AlarmManager
        am.cancel(dozeCheckPendingIntent())
    }

    override fun onSensorChanged(event: SensorEvent) {
        val now = System.currentTimeMillis()
        when (event.sensor.type) {
            Sensor.TYPE_LOW_LATENCY_OFFBODY_DETECT -> {
                val onWristNow = event.values.firstOrNull()?.let { it >= 1.0f } ?: false
                Log.d(TAG, "Off-body event: value=${event.values.firstOrNull()} -> onWrist=$onWristNow")
                onWristStateChanged(onWristNow)
            }

            Sensor.TYPE_HEART_RATE -> synchronized(stateLock) {
                if (!isOnWrist || !hrProbeActive) return
                val bpm = event.values.firstOrNull()?.toInt() ?: 0
                val reliable = event.accuracy != SensorManager.SENSOR_STATUS_NO_CONTACT &&
                    event.accuracy != SensorManager.SENSOR_STATUS_UNRELIABLE
                if (bpm > 25 && reliable) {
                    lastHrBpm = bpm
                    lastValidHrTimeMs = now
                    consecutiveNoHrProbes = 0
                    PulseMonitorState.update { it.copy(heartRateBpm = bpm) }
                    serviceScope.launch {
                        EmergencySender.sendTelemetry(
                            context = applicationContext,
                            bpm = bpm,
                            onBody = true,
                            reason = "periodic"
                        )
                    }

                    val isCriticalHr = bpm < CRITICAL_LOW_HR || bpm >= CRITICAL_HIGH_HR
                    if (isCriticalHr) {
                        val stationaryDuration = now - lastMovementTimeMs
                        stopHrProbe("critical_bpm_$bpm")
                        if (stationaryDuration >= CRITICAL_HR_STATIONARY_MS) {
                            consecutiveAbnormalHrProbes++
                            if (consecutiveAbnormalHrProbes >= 2) {
                                Log.w(TAG, "CRITICAL: Abnormal HR ($bpm BPM) confirmed across 2 probes -> launching AlertActivity")
                                consecutiveAbnormalHrProbes = 0
                                triggerAlertScreen(isTest = false, countdownSeconds = 120, reason = "critical_hr")
                            } else {
                                Log.w(TAG, "Abnormal HR ($bpm BPM) on probe #1; scheduling confirmation recheck in ${NO_HR_RECHECK_DELAY_MS}ms")
                                scheduleDozeCheckAlarm(NO_HR_RECHECK_DELAY_MS)
                            }
                        } else {
                            consecutiveAbnormalHrProbes = 0
                        }
                    } else {
                        consecutiveAbnormalHrProbes = 0
                        // Normal BPM confirmed: immediately release BioActive PPG to prevent off-body lock conflicts
                        stopHrProbe("valid_bpm_$bpm")
                    }
                }
            }

            Sensor.TYPE_ACCELEROMETER -> {
                if (!isOnWrist) return
                val x = event.values[0]
                val y = event.values[1]
                val z = event.values[2]
                val mag = sqrt(x * x + y * y + z * z)
                val delta = abs(mag - SensorManager.GRAVITY_EARTH)

                if (delta > MOVEMENT_DELTA_THRESHOLD) {
                    lastMovementTimeMs = now
                    consecutiveNoHrProbes = 0
                    consecutiveAbnormalHrProbes = 0
                }

                if (mag >= FALL_IMPACT_THRESHOLD && pendingFallImpactMs == 0L) {
                    Log.w(TAG, "Hard impact detected: mag=$mag m/s^2; watching for stillness")
                    pendingFallImpactMs = now
                } else if (pendingFallImpactMs > 0L) {
                    val elapsedSinceImpact = now - pendingFallImpactMs
                    if (elapsedSinceImpact > FALL_SETTLE_MS && delta > POST_FALL_MOVE_THRESHOLD) {
                        Log.i(TAG, "Movement detected after impact; cancelling fall candidate")
                        pendingFallImpactMs = 0L
                    }
                }
            }
        }
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit

    private fun checkVitals() {
        synchronized(stateLock) {
            val now = System.currentTimeMillis()
            val currentState = PulseMonitorState.state.value
            if (!isOnWrist || currentState.alertActive || now < PulseMonitorState.cooldownUntilMs) {
                return
            }

            val stationaryDuration = now - lastMovementTimeMs

            if (pendingFallImpactMs > 0L && (now - pendingFallImpactMs) >= FALL_STILLNESS_MS) {
                Log.w(TAG, "CRITICAL: Hard fall + stillness detected -> launching AlertActivity")
                pendingFallImpactMs = 0L
                stopHrProbe("fall_alert")
                triggerAlertScreen(isTest = false, countdownSeconds = 120, reason = "fall")
                return
            }

            if (hrProbeActive) {
                // Hard safety net in case coroutine timeout was delayed
                if ((now - hrProbeStartMs) >= HR_PROBE_MAX_MS) {
                    onHrProbeTimeout()
                }
            } else {
                val isRecheck = consecutiveNoHrProbes > 0 || consecutiveAbnormalHrProbes > 0
                val requiredInterval = if (isRecheck) NO_HR_RECHECK_DELAY_MS else HR_PROBE_INTERVAL_MS
                val sinceLastCheck = now - maxOf(lastValidHrTimeMs, lastHrProbeEndMs)
                if (sinceLastCheck >= requiredInterval && stationaryDuration >= STILL_BEFORE_PROBE_MS) {
                    startHrProbe(if (isRecheck) "recheck" else "periodic_still")
                }
            }
        }
    }

    private fun triggerAlertScreen(isTest: Boolean, countdownSeconds: Int, reason: String = "no_pulse") {
        synchronized(stateLock) {
            if (PulseMonitorState.state.value.alertActive) return
            PulseMonitorState.update { it.copy(alertActive = true) }

            val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
            val wakeLock = pm.newWakeLock(
                PowerManager.PARTIAL_WAKE_LOCK,
                "PulseGuard:AlertWakeLock"
            )
            wakeLock.acquire(10_000L)

            val alertIntent = AlertActivity.createIntent(
                context = this,
                countdownSeconds = countdownSeconds,
                isTest = isTest,
                lastHr = lastHrBpm,
                reason = reason
            )

            val piOptions = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                ActivityOptions.makeBasic()
                    .setPendingIntentCreatorBackgroundActivityStartMode(
                        ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOWED
                    )
                    .toBundle()
            } else {
                null
            }

            val fullScreenPendingIntent = PendingIntent.getActivity(
                this,
                0,
                alertIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
                piOptions
            )

            val notif = NotificationCompat.Builder(this, CHANNEL_ALERT)
                .setSmallIcon(android.R.drawable.ic_dialog_alert)
                .setContentTitle("ACİL DURUM KONTROLÜ")
                .setContentText("Tepki alınamıyor! 2 dk içinde iptal edin.")
                .setPriority(NotificationCompat.PRIORITY_MAX)
                .setCategory(NotificationCompat.CATEGORY_ALARM)
                .setFullScreenIntent(fullScreenPendingIntent, true)
                .setAutoCancel(true)
                .build()

            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            nm.notify(NOTIF_ALERT_ID, notif)

            try {
                startActivity(alertIntent)
            } catch (e: Exception) {
                Log.e(TAG, "Direct startActivity failed; relying on fullScreenIntent", e)
            }
        }
    }

    private fun buildMonitorNotification(text: String): Notification {
        val openIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        return NotificationCompat.Builder(this, CHANNEL_MONITOR)
            .setSmallIcon(android.R.drawable.ic_menu_compass)
            .setContentTitle("PulseGuard Aktif")
            .setContentText(text)
            .setOngoing(true)
            .setContentIntent(openIntent)
            .build()
    }

    private fun createNotificationChannels() {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.createNotificationChannel(
            NotificationChannel(
                CHANNEL_MONITOR,
                "Nabız Takibi",
                NotificationManager.IMPORTANCE_LOW
            )
        )
        nm.createNotificationChannel(
            NotificationChannel(
                CHANNEL_ALERT,
                "Acil Durum Alarmı",
                NotificationManager.IMPORTANCE_HIGH
            ).apply {
                enableVibration(true)
                lockscreenVisibility = Notification.VISIBILITY_PUBLIC
            }
        )
    }

    override fun onDestroy() {
        disableVitalsMonitoring()
        serviceScope.cancel()
        sensorManager.unregisterListener(this)
        PulseMonitorState.update { it.copy(isMonitoring = false) }
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null
}
