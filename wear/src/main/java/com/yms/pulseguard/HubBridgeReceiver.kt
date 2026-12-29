package com.yms.pulseguard

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log

/**
 * Signed local bridge receiver for Nova Watch Hub (com.nova.watchhub).
 * Receives ACK messages relayed from S21 FE Nova Watch Hub.
 */
class HubBridgeReceiver : BroadcastReceiver() {

    companion object {
        private const val TAG = "PulseGuardHubBridge"
        private const val ACTION_TO_WATCH_APP = "com.nova.watchhub.ACTION_TO_WATCH_APP"
        private const val EXTRA_PATH = "hub_path"
        private const val EXTRA_PAYLOAD = "hub_payload"
    }

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != ACTION_TO_WATCH_APP) return
        val path = intent.getStringExtra(EXTRA_PATH) ?: return
        val payload = intent.getStringExtra(EXTRA_PAYLOAD).orEmpty()
        if (path == "/hub/pulseguard/ack") {
            Log.i(TAG, "Received Hub ACK: $payload")
            PulseMonitorState.update { it.copy(lastAckMessage = payload) }
        }
    }
}
