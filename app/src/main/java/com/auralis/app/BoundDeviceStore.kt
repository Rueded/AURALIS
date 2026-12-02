package com.auralis.app

import android.content.Context
import com.google.gson.Gson
import com.google.gson.reflect.TypeToken

data class BoundDevice(
    val deviceId: String,
    val displayName: String,
    val lastSeenMs: Long = 0L
)

object BoundDeviceStore {
    private const val PREFS = "auralis_bound_devices"
    private const val KEY   = "devices_json"
    private val gson = Gson()

    fun getAll(context: Context): List<BoundDevice> {
        val json = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(KEY, null) ?: return emptyList()
        return parseSanitized(json)
    }

    internal fun parseSanitized(json: String): List<BoundDevice> {
        val raw: List<BoundDevice> = try {
            gson.fromJson(json, object : TypeToken<List<BoundDevice>>() {}.type) ?: emptyList()
        } catch (_: Exception) {
            return emptyList()
        }
        // Defend against Gson bypassing Kotlin non-null checks when legacy or obfuscated JSON lacks fields.
        return raw.mapNotNull { entry ->
            val id = (entry.deviceId as String?)?.trim().orEmpty()
            if (id.isEmpty()) null
            else BoundDevice(
                deviceId = id,
                displayName = (entry.displayName as String?)?.trim().orEmpty().ifEmpty { id },
                lastSeenMs = entry.lastSeenMs
            )
        }
    }

    fun bind(context: Context, device: BoundDevice) {
        val list = getAll(context).toMutableList()
        list.removeAll { it.deviceId == device.deviceId }
        list.add(0, device.copy(lastSeenMs = System.currentTimeMillis()))
        save(context, list)
    }

    fun updateSeen(context: Context, deviceId: String) {
        val list = getAll(context).toMutableList()
        val idx = list.indexOfFirst { it.deviceId == deviceId }
        if (idx >= 0) {
            list[idx] = list[idx].copy(lastSeenMs = System.currentTimeMillis())
            save(context, list)
        }
    }

    fun unbind(context: Context, deviceId: String) {
        save(context, getAll(context).filter { it.deviceId != deviceId })
    }

    fun isBound(context: Context, deviceId: String) =
        getAll(context).any { it.deviceId == deviceId }

    private fun save(context: Context, list: List<BoundDevice>) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putString(KEY, gson.toJson(list)).apply()
    }
}