package com.yms.pulseguard

import android.content.Context
import android.util.Log
import org.json.JSONObject
import java.io.OutputStreamWriter
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL

object DomainTelemetryClient {
    private const val TAG = "DomainTelemetryClient"
    private const val TIMEOUT_MS = 10_000

    fun normalizeUrl(raw: String): String {
        val trimmed = raw.trim().trimEnd('/')
        if (trimmed.isEmpty()) return ""
        return if (trimmed.startsWith("https://", ignoreCase = true) ||
            trimmed.startsWith("http://", ignoreCase = true)
        ) {
            trimmed
        } else {
            "https://$trimmed"
        }
    }

    fun verifyDomain(rawUrl: String, rawToken: String): Pair<Boolean, String> {
        val baseUrl = normalizeUrl(rawUrl)
        val token = rawToken.trim()
        if (baseUrl.isEmpty()) return false to "Domain adresi boş olamaz."
        if (token.isEmpty()) return false to "API token boş olamaz."

        val parsedHost = try {
            URI(baseUrl).host.orEmpty()
        } catch (_: Exception) {
            ""
        }
        if (parsedHost.isBlank() || !parsedHost.contains(".")) {
            return false to "Geçersiz domain formatı: $baseUrl"
        }

        var conn: HttpURLConnection? = null
        return try {
            conn = (URL("$baseUrl/verify").openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = TIMEOUT_MS
                readTimeout = TIMEOUT_MS
                setRequestProperty("Authorization", "Bearer $token")
                setRequestProperty("Accept", "application/json")
            }
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val body = stream?.bufferedReader()?.use { it.readText() }.orEmpty()
            if (code == 200) {
                val json = JSONObject(body)
                if (json.optBoolean("verified", false)) {
                    true to "Domain doğrulandı ($parsedHost)"
                } else {
                    false to "Sunucu doğrulama yanıtı geçersiz."
                }
            } else if (code == 401) {
                false to "Token geçersiz (HTTP 401)."
            } else {
                false to "Sunucu hatası: HTTP $code"
            }
        } catch (e: Exception) {
            Log.w(TAG, "Domain verify failed", e)
            false to "Bağlantı hatası: ${e.javaClass.simpleName} (${e.message ?: "bilinmiyor"})"
        } finally {
            conn?.disconnect()
        }
    }

    fun sendTelemetry(
        context: Context,
        bpm: Int,
        onBody: Boolean,
        reason: String,
        ts: Long = System.currentTimeMillis()
    ): Pair<Boolean, String> {
        if (!ContactStorage.isDomainVerified(context)) {
            return false to "Domain doğrulanmamış."
        }
        val baseUrl = normalizeUrl(ContactStorage.getDomainUrl(context))
        val token = ContactStorage.getApiToken(context)
        if (baseUrl.isEmpty() || token.isEmpty()) {
            return false to "Domain veya token eksik."
        }

        var conn: HttpURLConnection? = null
        return try {
            val payload = JSONObject().apply {
                put("bpm", bpm)
                put("on_body", onBody)
                put("reason", reason)
                put("ts", ts)
                put("source", "mobile")
            }.toString()

            conn = (URL("$baseUrl/api/telemetry").openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                doOutput = true
                connectTimeout = TIMEOUT_MS
                readTimeout = TIMEOUT_MS
                setRequestProperty("Authorization", "Bearer $token")
                setRequestProperty("Content-Type", "application/json; charset=utf-8")
            }
            OutputStreamWriter(conn.outputStream, Charsets.UTF_8).use { writer ->
                writer.write(payload)
            }
            val code = conn.responseCode
            if (code in 200..299) {
                true to "Nabız gönderildi ($bpm BPM)"
            } else {
                false to "Gönderim hatası: HTTP $code"
            }
        } catch (e: Exception) {
            Log.w(TAG, "Telemetry send failed", e)
            false to "Ağ hatası: ${e.message ?: e.javaClass.simpleName}"
        } finally {
            conn?.disconnect()
        }
    }
}
