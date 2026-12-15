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
}
