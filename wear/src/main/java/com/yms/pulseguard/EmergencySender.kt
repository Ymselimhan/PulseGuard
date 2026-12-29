package com.yms.pulseguard

import android.content.Context
import android.content.Intent
import android.util.Log
import com.google.android.gms.wearable.Wearable
import kotlinx.coroutines.tasks.await

object EmergencySender {
    private const val TAG = "EmergencySender"
    const val PATH_EMERGENCY_SMS = "/pulseguard/emergency_sms"
    const val PATH_TEST_SMS = "/pulseguard/test_sms"
    const val PATH_ACK = "/pulseguard/ack"
    const val PATH_TELEMETRY = "/pulseguard/telemetry"

    private const val HUB_PKG = "com.nova.watchhub"
    private const val ACTION_FROM_WATCH_APP = "com.nova.watchhub.ACTION_FROM_WATCH_APP"
    private const val BRIDGE_PERMISSION = "com.nova.watchhub.permission.BRIDGE"

    private fun relayToNovaHub(context: Context, hubPath: String, payload: String) {
        try {
            val intent = Intent(ACTION_FROM_WATCH_APP).apply {
                setPackage(HUB_PKG)
                putExtra("hub_path", hubPath)
                putExtra("hub_payload", payload)
            }
            context.sendBroadcast(intent, BRIDGE_PERMISSION)
        } catch (_: Exception) {}
    }

    suspend fun checkConnectedPhone(context: Context): Pair<Boolean, String> {
        return try {
            val nodes = Wearable.getNodeClient(context).connectedNodes.await()
            val nearby = nodes.firstOrNull { it.isNearby } ?: nodes.firstOrNull()
            if (nearby != null) {
                true to nearby.displayName
            } else {
                false to ""
            }
        } catch (e: Exception) {
            Log.e(TAG, "Failed to query connected nodes", e)
            false to ""
        }
    }

    suspend fun sendEmergencySignal(
        context: Context,
        isTest: Boolean = false,
        lastHr: Int = 0,
        reason: String = "no_pulse"
    ): Boolean {
        return try {
            val nodes = Wearable.getNodeClient(context).connectedNodes.await()
            if (nodes.isEmpty()) {
                Log.w(TAG, "No connected phone nodes found")
                return false
            }
            val path = if (isTest) PATH_TEST_SMS else PATH_EMERGENCY_SMS
            val hubPath = if (isTest) "/hub/pulseguard/test_sms" else "/hub/pulseguard/emergency_sms"
            val payloadStr = "hr=$lastHr;reason=$reason;ts=${System.currentTimeMillis()};test=$isTest"
            relayToNovaHub(context, hubPath, payloadStr)
            val payload = payloadStr.toByteArray(Charsets.UTF_8)
            val messageClient = Wearable.getMessageClient(context)
            var sentAny = false
            for (node in nodes) {
                try {
                    messageClient.sendMessage(node.id, path, payload).await()
                    Log.i(TAG, "Sent $path to ${node.displayName} (${node.id})")
                    sentAny = true
                } catch (e: Exception) {
                    Log.e(TAG, "Failed sending $path to ${node.id}", e)
                }
            }
            sentAny
        } catch (e: Exception) {
            Log.e(TAG, "Error sending emergency signal", e)
            false
        }
    }

    suspend fun sendTelemetry(
        context: Context,
        bpm: Int,
        onBody: Boolean = true,
        reason: String = "periodic"
    ) {
        try {
            val nodes = Wearable.getNodeClient(context).connectedNodes.await()
            if (nodes.isEmpty()) return
            val payloadStr = "hr=$bpm;on_body=$onBody;reason=$reason;ts=${System.currentTimeMillis()}"
            relayToNovaHub(context, "/hub/pulseguard/telemetry", payloadStr)
            val payload = payloadStr.toByteArray(Charsets.UTF_8)
            val messageClient = Wearable.getMessageClient(context)
            for (node in nodes) {
                try {
                    messageClient.sendMessage(node.id, PATH_TELEMETRY, payload).await()
                } catch (_: Exception) {
                    // Best-effort telemetry; ignore transient BT errors
                }
            }
        } catch (_: Exception) {
            // Ignore
        }
    }
}
