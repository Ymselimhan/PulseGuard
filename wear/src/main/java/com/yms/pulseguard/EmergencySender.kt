package com.yms.pulseguard

import android.content.Context
import android.util.Log
import com.google.android.gms.wearable.Wearable
import kotlinx.coroutines.tasks.await

object EmergencySender {
    private const val TAG = "EmergencySender"
    const val PATH_EMERGENCY_SMS = "/pulseguard/emergency_sms"
    const val PATH_TEST_SMS = "/pulseguard/test_sms"
    const val PATH_ACK = "/pulseguard/ack"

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
            val payload = "hr=$lastHr;reason=$reason;ts=${System.currentTimeMillis()};test=$isTest".toByteArray(Charsets.UTF_8)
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
}
