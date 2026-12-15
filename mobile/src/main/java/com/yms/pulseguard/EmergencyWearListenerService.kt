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
    }

    override fun onMessageReceived(messageEvent: MessageEvent) {
        val payload = String(messageEvent.data, Charsets.UTF_8)
        Log.i(TAG, "Received message path=${messageEvent.path} payload=$payload")

        val isTest = when (messageEvent.path) {
            PATH_EMERGENCY_SMS -> false
            PATH_TEST_SMS -> true
            else -> return
        }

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
