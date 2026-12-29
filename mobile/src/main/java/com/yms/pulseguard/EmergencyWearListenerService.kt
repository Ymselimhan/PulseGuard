package com.yms.pulseguard

import android.util.Log
import com.google.android.gms.wearable.MessageEvent
import com.google.android.gms.wearable.Wearable
import com.google.android.gms.wearable.WearableListenerService

class EmergencyWearListenerService : WearableListenerService() {

    companion object {
        private const val TAG = "EmergencyWearListener"
        private const val PATH_EMERGENCY_SMS = "/pulseguard/emergency_sms"
        private const val PATH_TEST_SMS = "/pulseguard/test_sms"
        private const val PATH_ACK = "/pulseguard/ack"
        private const val PATH_TELEMETRY = "/pulseguard/telemetry"
    }

    private fun parsePayload(raw: String): Map<String, String> =
        raw.split(";")
            .mapNotNull { part ->
                val idx = part.indexOf('=')
                if (idx > 0) part.substring(0, idx) to part.substring(idx + 1) else null
            }
            .toMap()

    override fun onMessageReceived(messageEvent: MessageEvent) {
        val payload = String(messageEvent.data, Charsets.UTF_8)
        Log.i(TAG, "Received message path=${messageEvent.path} payload=$payload")

        if (messageEvent.path == PATH_TELEMETRY) {
            val map = parsePayload(payload)
            val bpm = map["hr"]?.toIntOrNull() ?: 0
            val onBody = map["on_body"]?.toBooleanStrictOrNull() ?: true
            val reason = map["reason"] ?: "periodic"
            val ts = map["ts"]?.toLongOrNull() ?: System.currentTimeMillis()
            val (ok, msg) = DomainTelemetryClient.sendTelemetry(applicationContext, bpm, onBody, reason, ts)
            if (!ok) Log.d(TAG, "Telemetry forward skipped/failed: $msg")
            return
        }

        val isTest = when (messageEvent.path) {
            PATH_EMERGENCY_SMS -> false
            PATH_TEST_SMS -> true
            else -> return
        }

        val map = parsePayload(payload)
        val bpm = map["hr"]?.toIntOrNull() ?: 0
        val reason = map["reason"] ?: if (isTest) "test" else "emergency"
        val ts = map["ts"]?.toLongOrNull() ?: System.currentTimeMillis()
        DomainTelemetryClient.sendTelemetry(applicationContext, bpm, true, reason, ts)

        val result = EmergencySmsDispatcher.dispatch(
            context = applicationContext,
            isTest = isTest,
            rawPayload = payload
        )

        // Send ACK back to watch
        Wearable.getMessageClient(applicationContext)
            .sendMessage(
                messageEvent.sourceNodeId,
                PATH_ACK,
                result.ackCode.toByteArray(Charsets.UTF_8)
            )
            .addOnFailureListener { e ->
                Log.e(TAG, "Failed to send ACK back to watch", e)
            }
    }
}
