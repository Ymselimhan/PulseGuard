package com.yms.pulseguard

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationManager
import android.os.Build
import android.os.CancellationSignal
import android.telephony.SmsManager
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

data class DispatchResult(
    val sentCount: Int,
    val ackCode: String,
    val summary: String
)

object EmergencySmsDispatcher {
    private const val TAG = "EmergencySmsDispatcher"
    private const val CHANNEL_ID = "pulseguard_sms_events"

    fun dispatch(context: Context, isTest: Boolean, rawPayload: String = ""): DispatchResult {
        val timestamp = SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(Date())
        val contacts = ContactStorage.getContacts(context)
        if (contacts.isEmpty()) {
            val msg = "[$timestamp] Sinyal alındı ama kayıtlı acil kişi yok!"
            ContactStorage.appendLog(context, msg)
            showNotification(context, "Acil Kişi Eksik", msg)
            return DispatchResult(0, "no_contacts", msg)
        }

        if (ContextCompat.checkSelfPermission(context, Manifest.permission.SEND_SMS) != PackageManager.PERMISSION_GRANTED) {
            val msg = "[$timestamp] SEND_SMS izni verilmemiş!"
            ContactStorage.appendLog(context, msg)
            showNotification(context, "SMS İzni Eksik", msg)
            return DispatchResult(0, "no_sms_permission", msg)
        }

        val location = getFreshOrLastLocation(context)
        val owner = ContactStorage.getOwnerName(context).ifBlank { "Saat sahibi" }
        val smsBody = buildSmsText(owner, isTest, rawPayload, location)

        val smsManager: SmsManager? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            context.getSystemService(SmsManager::class.java)
        } else {
            @Suppress("DEPRECATION")
            SmsManager.getDefault()
        }

        if (smsManager == null) {
            val msg = "[$timestamp] SmsManager kullanılamıyor!"
            Log.e(TAG, msg)
            ContactStorage.appendLog(context, msg)
            showNotification(context, "SMS Gönderilemedi", msg)
            return DispatchResult(0, "sms_failed", msg)
        }

        var sentCount = 0
        for (contact in contacts) {
            try {
                val parts = smsManager.divideMessage(smsBody)
                smsManager.sendMultipartTextMessage(contact.phone, null, parts, null, null)
                sentCount++
                Log.i(TAG, "SMS sent to ${contact.name} (${contact.phone})")
            } catch (e: Exception) {
                Log.e(TAG, "Failed to send SMS to ${contact.phone}", e)
            }
        }

        val prefix = if (isTest) "TEST SMS" else "ACİL SMS"
        if (sentCount == 0) {
            val summary = "[$timestamp] $prefix gönderilemedi (0/${contacts.size} kişi)"
            ContactStorage.appendLog(context, summary)
            showNotification(context, "$prefix Gönderilemedi", summary)
            return DispatchResult(
                sentCount = 0,
                ackCode = "sms_failed",
                summary = summary
            )
        }

        val summary = "[$timestamp] $prefix gönderildi ($sentCount/${contacts.size} kişi)"
        ContactStorage.appendLog(context, summary)
        showNotification(context, "$prefix Gönderildi", summary)

        return DispatchResult(
            sentCount = sentCount,
            ackCode = "sms_sent:$sentCount",
            summary = summary
        )
    }

    private fun buildSmsText(owner: String, isTest: Boolean, rawPayload: String, location: Location?): String {
        val params = rawPayload.split(";")
            .mapNotNull { part ->
                val idx = part.indexOf('=')
                if (idx > 0) part.substring(0, idx) to part.substring(idx + 1) else null
            }
            .toMap()
        val reason = params["reason"] ?: "no_pulse"
        val hr = params["hr"] ?: "0"

        val header = when {
            isTest -> "[TEST] PulseGuard deneme mesajidir."
            reason == "fall" -> "ACIL DURUM! $owner saatinde SERT DUSME / BAYILMA algilandi ve 2 dakikadir tepki alinamiyor. Lutfen hemen ulasin!"
            reason == "critical_hr" -> "ACIL DURUM! $owner saatinde KRITIK NABIZ ($hr BPM) algilandi ve 2 dakikadir tepki alinamiyor. Lutfen hemen ulasin!"
            else -> "ACIL DURUM! $owner saatinden 2 dakikadir nabiz/tepki alinamiyor. Lutfen hemen ulasin!"
        }
        val locPart = if (location != null) {
            val lat = String.format(Locale.US, "%.6f", location.latitude)
            val lng = String.format(Locale.US, "%.6f", location.longitude)
            "\nKonum: https://maps.google.com/?q=$lat,$lng"
        } else {
            "\nKonum alinamadi."
        }
        return header + locPart
    }

    private fun getFreshOrLastLocation(context: Context): Location? {
        val hasFine = ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
        val hasCoarse = ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED
        if (!hasFine && !hasCoarse) return null

        val lm = context.getSystemService(Context.LOCATION_SERVICE) as LocationManager

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val provider = when {
                Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && lm.allProviders.contains(LocationManager.FUSED_PROVIDER) ->
                    LocationManager.FUSED_PROVIDER
                lm.isProviderEnabled(LocationManager.GPS_PROVIDER) -> LocationManager.GPS_PROVIDER
                lm.isProviderEnabled(LocationManager.NETWORK_PROVIDER) -> LocationManager.NETWORK_PROVIDER
                else -> null
            }
            if (provider != null) {
                val resultRef = AtomicReference<Location?>(null)
                val latch = CountDownLatch(1)
                val cancel = CancellationSignal()
                val executor = Executors.newSingleThreadExecutor()
                try {
                    @Suppress("MissingPermission")
                    lm.getCurrentLocation(provider, cancel, executor) { loc ->
                        resultRef.set(loc)
                        latch.countDown()
                    }
                    latch.await(4, TimeUnit.SECONDS)
                } catch (e: Exception) {
                    Log.w(TAG, "getCurrentLocation failed", e)
                } finally {
                    cancel.cancel()
                    executor.shutdownNow()
                }
                resultRef.get()?.let { return it }
            }
        }

        return getBestLastKnownLocation(context)
    }

    private fun getBestLastKnownLocation(context: Context): Location? {
        val hasFine = ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
        val hasCoarse = ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED
        if (!hasFine && !hasCoarse) return null

        val lm = context.getSystemService(Context.LOCATION_SERVICE) as LocationManager
        val providers = listOf(
            LocationManager.GPS_PROVIDER,
            LocationManager.NETWORK_PROVIDER,
            LocationManager.PASSIVE_PROVIDER
        )
        var best: Location? = null
        for (provider in providers) {
            val loc = try {
                @Suppress("MissingPermission")
                lm.getLastKnownLocation(provider)
            } catch (_: Exception) {
                null
            }
            if (loc != null && (best == null || loc.time > best.time)) {
                best = loc
            }
        }
        return best
    }

    private fun showNotification(context: Context, title: String, body: String) {
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL_ID, "PulseGuard Acil SMS", NotificationManager.IMPORTANCE_HIGH)
        )
        val notif = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_dialog_alert)
            .setContentTitle(title)
            .setContentText(body)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setAutoCancel(true)
            .build()
        nm.notify(System.currentTimeMillis().toInt(), notif)
    }
}
