package com.yms.pulseguard

import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.media.AudioManager
import android.media.ToneGenerator
import android.os.Build
import android.os.Bundle
import android.os.VibrationAttributes
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.wear.compose.material.Button
import androidx.wear.compose.material.ButtonDefaults
import androidx.wear.compose.material.MaterialTheme
import androidx.wear.compose.material.Text
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive

class AlertActivity : ComponentActivity() {

    companion object {
        private const val EXTRA_COUNTDOWN = "extra_countdown"
        private const val EXTRA_IS_TEST = "extra_is_test"
        private const val EXTRA_LAST_HR = "extra_last_hr"
        private const val EXTRA_REASON = "extra_reason"

        fun createIntent(
            context: Context,
            countdownSeconds: Int = 120,
            isTest: Boolean = false,
            lastHr: Int = 0,
            reason: String = "no_pulse"
        ): Intent = Intent(context, AlertActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            putExtra(EXTRA_COUNTDOWN, countdownSeconds)
            putExtra(EXTRA_IS_TEST, isTest)
            putExtra(EXTRA_LAST_HR, lastHr)
            putExtra(EXTRA_REASON, reason)
        }
    }

    private data class AlertParams(
        val sessionId: Int,
        val countdownSeconds: Int,
        val isTest: Boolean,
        val lastHr: Int,
        val reason: String
    )

    private var vibrator: Vibrator? = null
    private var toneGenerator: ToneGenerator? = null
    private var alertSessionCounter: Int = 0
    private var alertParamsState by mutableStateOf(
        AlertParams(
            sessionId = 0,
            countdownSeconds = 120,
            isTest = false,
            lastHr = 0,
            reason = "no_pulse"
        )
    )

    private fun parseAlertParams(intent: Intent?): AlertParams {
        alertSessionCounter += 1
        return AlertParams(
            sessionId = alertSessionCounter,
            countdownSeconds = intent?.getIntExtra(EXTRA_COUNTDOWN, 120) ?: 120,
            isTest = intent?.getBooleanExtra(EXTRA_IS_TEST, false) ?: false,
            lastHr = intent?.getIntExtra(EXTRA_LAST_HR, 0) ?: 0,
            reason = intent?.getStringExtra(EXTRA_REASON) ?: "no_pulse"
        )
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        setShowWhenLocked(true)
        setTurnScreenOn(true)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)

        alertParamsState = parseAlertParams(intent)

        PulseMonitorState.update { it.copy(alertActive = true, lastAckMessage = "") }

        vibrator = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            (getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as VibratorManager).defaultVibrator
        } else {
            @Suppress("DEPRECATION")
            getSystemService(Context.VIBRATOR_SERVICE) as Vibrator
        }

        toneGenerator = try {
            ToneGenerator(AudioManager.STREAM_ALARM, 100)
        } catch (_: Exception) {
            null
        }

        startAlertVibration()

        setContent {
            MaterialTheme {
                val params = alertParamsState
                AlertScreen(
                    sessionId = params.sessionId,
                    initialSeconds = params.countdownSeconds,
                    isTest = params.isTest,
                    reason = params.reason,
                    onTickBeep = {
                        try {
                            toneGenerator?.startTone(ToneGenerator.TONE_CDMA_ALERT_CALL_GUARD, 350)
                        } catch (_: Exception) {
                        }
                    },
                    onCancel = {
                        stopAlertFeedback()
                        PulseMonitorState.setCooldown(3 * 60_000L)
                        PulseMonitorState.update { it.copy(alertActive = false) }
                        finish()
                    },
                    onCountdownFinished = {
                        stopAlertFeedback()
                        EmergencySender.sendEmergencySignal(
                            context = this@AlertActivity,
                            isTest = params.isTest,
                            lastHr = params.lastHr,
                            reason = params.reason
                        )
                    },
                    onCloseAfterSent = {
                        PulseMonitorState.setCooldown(5 * 60_000L)
                        PulseMonitorState.update { it.copy(alertActive = false) }
                        finish()
                    }
                )
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        stopAlertFeedback()
        alertParamsState = parseAlertParams(intent)
        PulseMonitorState.update { it.copy(alertActive = true, lastAckMessage = "") }
        startAlertVibration()
    }

    private fun startAlertVibration() {
        val pattern = longArrayOf(0, 700, 300, 700, 300)
        val amplitudes = intArrayOf(0, 255, 0, 255, 0)
        val effect = VibrationEffect.createWaveform(pattern, amplitudes, 0)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val attrs = VibrationAttributes.Builder()
                .setUsage(VibrationAttributes.USAGE_ALARM)
                .build()
            vibrator?.vibrate(effect, attrs)
        } else {
            @Suppress("DEPRECATION")
            val attrs = AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_ALARM)
                .build()
            @Suppress("DEPRECATION")
            vibrator?.vibrate(effect, attrs)
        }
    }

    private fun stopAlertFeedback() {
        vibrator?.cancel()
        try {
            toneGenerator?.stopTone()
        } catch (_: Exception) {
        }
    }

    override fun onDestroy() {
        stopAlertFeedback()
        try {
            toneGenerator?.release()
        } catch (_: Exception) {
        }
        toneGenerator = null
        PulseMonitorState.update { it.copy(alertActive = false) }
        super.onDestroy()
    }
}

@Composable
private fun AlertScreen(
    sessionId: Int,
    initialSeconds: Int,
    isTest: Boolean,
    reason: String,
    onTickBeep: () -> Unit,
    onCancel: () -> Unit,
    onCountdownFinished: suspend () -> Boolean,
    onCloseAfterSent: () -> Unit
) {
    var remaining by remember(sessionId) { mutableIntStateOf(initialSeconds) }
    var dispatched by remember(sessionId) { mutableStateOf(false) }
    var sendSuccess by remember(sessionId) { mutableStateOf<Boolean?>(null) }
    var holdProgress by remember(sessionId) { mutableFloatStateOf(0f) }
    var isHolding by remember(sessionId) { mutableStateOf(false) }
    val uiState by PulseMonitorState.state.collectAsState()

    // Countdown + periodic beep
    LaunchedEffect(sessionId) {
        while (remaining > 0 && isActive) {
            if (remaining % 2 == 0) onTickBeep()
            delay(1_000L)
            remaining -= 1
        }
        dispatched = true
        // Retry up to 5 times in case BT reconnects
        var ok = false
        for (attempt in 1..5) {
            ok = onCountdownFinished()
            sendSuccess = ok
            if (ok) break
            delay(8_000L)
        }
    }

    // 2.5s hold-to-cancel timer
    LaunchedEffect(isHolding) {
        if (isHolding && !dispatched) {
            val steps = 25
            for (i in 1..steps) {
                delay(100L)
                holdProgress = i / steps.toFloat()
            }
            onCancel()
        } else {
            holdProgress = 0f
        }
    }

    val bgColor = if (dispatched) Color(0xFF7F0000) else Color(0xFFB71C1C)

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(bgColor)
            .padding(14.dp),
        contentAlignment = Alignment.Center
    ) {
        if (!dispatched) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center
            ) {
                val alertTitle = when {
                    isTest -> "TEST ALARMI"
                    reason == "fall" -> "DÜŞME / BAYILMA?"
                    reason == "critical_hr" -> "KRİTİK NABIZ!"
                    else -> "İYİ MİSİN?"
                }
                Text(
                    text = alertTitle,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Bold,
                    color = Color.White
                )
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = "%02d:%02d".format(remaining / 60, remaining % 60),
                    fontSize = 32.sp,
                    fontWeight = FontWeight.ExtraBold,
                    color = Color.Yellow
                )
                Text(
                    text = "Susturulmazsa SMS gider",
                    fontSize = 11.sp,
                    color = Color.White.copy(alpha = 0.9f),
                    textAlign = TextAlign.Center
                )
                Spacer(modifier = Modifier.height(10.dp))

                Box(
                    modifier = Modifier
                        .fillMaxWidth(0.88f)
                        .height(46.dp)
                        .clip(RoundedCornerShape(23.dp))
                        .background(
                            if (isHolding) Color(0xFF2E7D32) else Color(0xFF1B5E20)
                        )
                        .pointerInput(Unit) {
                            detectTapGestures(
                                onPress = {
                                    isHolding = true
                                    tryAwaitRelease()
                                    isHolding = false
                                }
                            )
                        },
                    contentAlignment = Alignment.Center
                ) {
                    val label = if (isHolding) {
                        "BASILI TUT ${(holdProgress * 100).toInt()}%"
                    } else {
                        "İYİYİM (BASILI TUT)"
                    }
                    Text(
                        text = label,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold,
                        color = Color.White
                    )
                }
            }
        } else {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center
            ) {
                Text(
                    text = if (sendSuccess == true) "SİNYAL GÖNDERİLDİ" else "TELEFON ARANIYOR...",
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Bold,
                    color = Color.Yellow,
                    textAlign = TextAlign.Center
                )
                Spacer(modifier = Modifier.height(6.dp))
                val detail = when {
                    uiState.lastAckMessage.startsWith("sms_sent:") ->
                        "SMS gönderildi (${uiState.lastAckMessage.substringAfter(":")} kişi)"
                    uiState.lastAckMessage == "no_contacts" ->
                        "Telefonda acil kişi kayıtlı değil!"
                    uiState.lastAckMessage == "no_sms_permission" ->
                        "Telefonda SMS izni verilmemiş!"
                    uiState.lastAckMessage == "sms_failed" ->
                        "SMS gönderilemedi! Telefonu kontrol edin."
                    sendSuccess == true ->
                        "Telefon oto SMS gönderiyor..."
                    else ->
                        "Bluetooth bağlantısı bekleniyor"
                }
                Text(
                    text = detail,
                    fontSize = 12.sp,
                    color = Color.White,
                    textAlign = TextAlign.Center
                )
                Spacer(modifier = Modifier.height(12.dp))
                Button(
                    onClick = onCloseAfterSent,
                    colors = ButtonDefaults.buttonColors(backgroundColor = Color.DarkGray)
                ) {
                    Text("Kapat", fontSize = 12.sp)
                }
            }
        }
    }
}
