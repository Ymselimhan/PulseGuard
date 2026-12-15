package com.yms.pulseguard

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

data class MonitorUiState(
    val isMonitoring: Boolean = false,
    val isOnWrist: Boolean? = null,
    val heartRateBpm: Int = 0,
    val phoneConnected: Boolean = false,
    val phoneName: String = "",
    val alertActive: Boolean = false,
    val lastAckMessage: String = ""
)

object PulseMonitorState {
    private const val PREFS = "pulseguard_wear_prefs"
    private const val KEY_AUTO_START = "auto_start_enabled"

    private val _state = MutableStateFlow(MonitorUiState())
    val state: StateFlow<MonitorUiState> = _state.asStateFlow()

    @Volatile
    var cooldownUntilMs: Long = 0L

    fun update(transform: (MonitorUiState) -> MonitorUiState) {
        _state.update(transform)
    }

    fun setCooldown(durationMs: Long) {
        cooldownUntilMs = System.currentTimeMillis() + durationMs
    }

    fun setAutoStartEnabled(context: Context, enabled: Boolean) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(KEY_AUTO_START, enabled)
            .apply()
    }

    fun isAutoStartEnabled(context: Context): Boolean =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getBoolean(KEY_AUTO_START, false)
}
