package com.yms.pulseguard

import android.util.Log
import com.google.android.gms.wearable.MessageEvent
import com.google.android.gms.wearable.WearableListenerService

class AckListenerService : WearableListenerService() {
    override fun onMessageReceived(messageEvent: MessageEvent) {
        if (messageEvent.path == EmergencySender.PATH_ACK) {
            val msg = String(messageEvent.data, Charsets.UTF_8)
            Log.i("AckListenerService", "Received phone ACK: $msg")
            PulseMonitorState.update { it.copy(lastAckMessage = msg) }
        }
    }
}
