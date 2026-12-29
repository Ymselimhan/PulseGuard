package com.yms.pulseguard

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

data class EmergencyContact(
    val name: String,
    val phone: String
)

object ContactStorage {
    private const val PREFS_NAME = "pulseguard_prefs"
    private const val KEY_CONTACTS = "emergency_contacts"
    private const val KEY_OWNER_NAME = "owner_name"
    private const val KEY_LOGS = "event_logs"
    private const val KEY_DOMAIN_URL = "domain_url"
    private const val KEY_API_TOKEN = "api_token"
    private const val KEY_DOMAIN_VERIFIED = "domain_verified"

    private fun prefs(context: Context) =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun getOwnerName(context: Context): String =
        prefs(context).getString(KEY_OWNER_NAME, "") ?: ""

    fun setOwnerName(context: Context, name: String) {
        prefs(context).edit().putString(KEY_OWNER_NAME, name.trim()).apply()
    }

    fun getContacts(context: Context): List<EmergencyContact> {
        val raw = prefs(context).getString(KEY_CONTACTS, "[]") ?: "[]"
        return try {
            val arr = JSONArray(raw)
            (0 until arr.length()).map { idx ->
                val obj = arr.getJSONObject(idx)
                EmergencyContact(
                    name = obj.optString("name", ""),
                    phone = obj.optString("phone", "")
                )
            }.filter { it.phone.isNotBlank() }
        } catch (_: Exception) {
            emptyList()
        }
    }

    fun saveContacts(context: Context, contacts: List<EmergencyContact>) {
        val arr = JSONArray()
        contacts.forEach { c ->
            arr.put(JSONObject().apply {
                put("name", c.name)
                put("phone", c.phone)
            })
        }
        prefs(context).edit().putString(KEY_CONTACTS, arr.toString()).apply()
    }

    fun getLogs(context: Context): List<String> {
        val raw = prefs(context).getString(KEY_LOGS, "[]") ?: "[]"
        return try {
            val arr = JSONArray(raw)
            (0 until arr.length()).map { arr.getString(it) }
        } catch (_: Exception) {
            emptyList()
        }
    }

    @Synchronized
    fun appendLog(context: Context, entry: String) {
        val current = getLogs(context).toMutableList()
        current.add(0, entry)
        val trimmed = current.take(20)
        val arr = JSONArray()
        trimmed.forEach { arr.put(it) }
        prefs(context).edit().putString(KEY_LOGS, arr.toString()).apply()
    }

    fun getDomainUrl(context: Context): String =
        prefs(context).getString(KEY_DOMAIN_URL, "") ?: ""

    fun setDomainUrl(context: Context, url: String) {
        prefs(context).edit()
            .putString(KEY_DOMAIN_URL, url.trim().trimEnd('/'))
            .putBoolean(KEY_DOMAIN_VERIFIED, false)
            .apply()
    }

    fun getApiToken(context: Context): String =
        prefs(context).getString(KEY_API_TOKEN, "") ?: ""

    fun setApiToken(context: Context, token: String) {
        prefs(context).edit()
            .putString(KEY_API_TOKEN, token.trim())
            .putBoolean(KEY_DOMAIN_VERIFIED, false)
            .apply()
    }

    fun isDomainVerified(context: Context): Boolean =
        prefs(context).getBoolean(KEY_DOMAIN_VERIFIED, false)

    fun setDomainVerified(context: Context, verified: Boolean) {
        prefs(context).edit().putBoolean(KEY_DOMAIN_VERIFIED, verified).apply()
    }
}
