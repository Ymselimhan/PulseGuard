package com.yms.pulseguard

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.wear.compose.material.Chip
import androidx.wear.compose.material.ChipDefaults
import androidx.wear.compose.material.MaterialTheme
import androidx.wear.compose.material.Text

class MainActivity : ComponentActivity(), SensorEventListener {

    private lateinit var sensorManager: SensorManager
    private var offBodySensor: Sensor? = null

    private val hrPermission: String
        get() = if (Build.VERSION.SDK_INT >= 36) {
            "android.permission.health.READ_HEART_RATE"
        } else {
            Manifest.permission.BODY_SENSORS
        }

    private val bgHrPermission: String
        get() = if (Build.VERSION.SDK_INT >= 36) {
            "android.permission.health.READ_HEALTH_DATA_IN_BACKGROUND"
        } else {
            Manifest.permission.BODY_SENSORS_BACKGROUND
        }

    private val permissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { grants ->
        val granted = grants[hrPermission] == true ||
            grants[Manifest.permission.BODY_SENSORS] == true ||
            hasHeartRatePermission()
        if (granted) {
            if (needsBgHealthPermission()) {
                bgSensorLauncher.launch(bgHrPermission)
            } else {
                startServiceAfterPermissions()
            }
        }
    }

    private val bgSensorLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) {
        startServiceAfterPermissions()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        sensorManager = getSystemService(Context.SENSOR_SERVICE) as SensorManager
        offBodySensor = sensorManager.getDefaultSensor(Sensor.TYPE_LOW_LATENCY_OFFBODY_DETECT)

        setContent {
            MaterialTheme {
                val state by PulseMonitorState.state.collectAsState()

                LaunchedEffect(Unit) {
                    val (connected, name) = EmergencySender.checkConnectedPhone(this@MainActivity)
                    PulseMonitorState.update { it.copy(phoneConnected = connected, phoneName = name) }
                }

                WatchHomeScreen(
                    state = state,
                    onToggleMonitoring = {
                        if (state.isMonitoring) {
                            PulseMonitorService.stop(this@MainActivity)
                        } else {
                            requestPermissionsAndStart()
                        }
                    },
                    onTestAlert = {
                        startActivity(
                            AlertActivity.createIntent(
                                context = this@MainActivity,
                                countdownSeconds = 15,
                                isTest = true,
                                lastHr = state.heartRateBpm
                            )
                        )
                    }
                )
            }
        }
    }

    override fun onResume() {
        super.onResume()
        offBodySensor?.let {
            sensorManager.registerListener(this, it, SensorManager.SENSOR_DELAY_NORMAL)
        }
    }

    override fun onPause() {
        sensorManager.unregisterListener(this)
        super.onPause()
    }

    override fun onSensorChanged(event: SensorEvent) {
        if (event.sensor.type == Sensor.TYPE_LOW_LATENCY_OFFBODY_DETECT) {
            val onWristNow = event.values.firstOrNull()?.let { it >= 1.0f } ?: false
            PulseMonitorState.update { it.copy(isOnWrist = onWristNow) }
        }
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit

    private fun hasHeartRatePermission(): Boolean {
        return ContextCompat.checkSelfPermission(this, hrPermission) == PackageManager.PERMISSION_GRANTED ||
            ContextCompat.checkSelfPermission(this, Manifest.permission.BODY_SENSORS) == PackageManager.PERMISSION_GRANTED
    }

    private fun needsBgHealthPermission(): Boolean {
        return Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(this, bgHrPermission) != PackageManager.PERMISSION_GRANTED
    }

    private fun startServiceAfterPermissions() {
        if (hasHeartRatePermission()) {
            PulseMonitorService.start(this)
        }
    }

    private fun requestPermissionsAndStart() {
        val needed = mutableListOf(hrPermission)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            needed.add(Manifest.permission.POST_NOTIFICATIONS)
        }
        val missing = needed.filter {
            ContextCompat.checkSelfPermission(this, it) != PackageManager.PERMISSION_GRANTED
        }
        if (missing.isEmpty()) {
            if (needsBgHealthPermission()) {
                bgSensorLauncher.launch(bgHrPermission)
            } else {
                startServiceAfterPermissions()
            }
        } else {
            permissionLauncher.launch(missing.toTypedArray())
        }
    }
}

@Composable
private fun WatchHomeScreen(
    state: MonitorUiState,
    onToggleMonitoring: () -> Unit,
    onTestAlert: () -> Unit
) {
    val scroll = rememberScrollState()
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black)
            .verticalScroll(scroll)
            .padding(horizontal = 16.dp, vertical = 22.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Text(
            text = "PulseGuard",
            fontSize = 15.sp,
            fontWeight = FontWeight.Bold,
            color = Color(0xFFEF5350)
        )

        val hrText = if (state.heartRateBpm > 0) "${state.heartRateBpm} BPM" else "-- BPM"
        Text(
            text = hrText,
            fontSize = 24.sp,
            fontWeight = FontWeight.ExtraBold,
            color = Color.White
        )

        val wristLabel = when (state.isOnWrist) {
            true -> "Bilekte"
            false -> "Bilekte Değil"
            null -> "Sensör..."
        }
        Text(
            text = "$wristLabel • ${if (state.phoneConnected) "BT Bağlı" else "BT Yok"}",
            fontSize = 11.sp,
            color = when {
                state.isOnWrist == false -> Color(0xFFFFB74D)
                state.phoneConnected -> Color(0xFF81C784)
                else -> Color(0xFFFFB74D)
            },
            textAlign = TextAlign.Center
        )

        Spacer(modifier = Modifier.height(4.dp))

        Chip(
            modifier = Modifier.fillMaxWidth(),
            onClick = onToggleMonitoring,
            colors = ChipDefaults.chipColors(
                backgroundColor = if (state.isMonitoring) Color(0xFFC62828) else Color(0xFF2E7D32)
            ),
            label = {
                Text(
                    text = if (state.isMonitoring) "Takibi Durdur" else "Takibi Başlat",
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold
                )
            }
        )

        Chip(
            modifier = Modifier.fillMaxWidth(),
            onClick = onTestAlert,
            colors = ChipDefaults.chipColors(backgroundColor = Color(0xFF37474F)),
            label = {
                Text(
                    text = "Test Alarmı (15sn)",
                    fontSize = 12.sp
                )
            }
        )
    }
}
