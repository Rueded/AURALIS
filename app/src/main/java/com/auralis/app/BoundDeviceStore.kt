package com.auralis.app

import android.content.Context
import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

data class BoundDevice(
    val deviceId: String,
    val displayName: String,
    val lastSeenMs: Long = 0L,
    val authToken: String = "",
    val lastIp: String = ""
)

object BoundDeviceStore {
    private const val PREFS = "auralis_bound_devices"
    private const val KEY   = "devices_json"
    private val gson = Gson()
    private val _devices = MutableStateFlow<List<BoundDevice>>(emptyList())

    /**
     * 响应式订阅已绑定设备列表：任意配对入口（一键允许、6 位 PIN、NFC 碰一碰、解绑）
     * 修改后都会 0ms 推送到所有页面（NearbyScreen / Connect Hub / 快捷分享），彻底杜绝设备蒸发。
     */
    fun observe(context: Context): StateFlow<List<BoundDevice>> {
        val current = getAll(context)
        if (_devices.value != current) {
            _devices.value = current
        }
        return _devices.asStateFlow()
    }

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
                lastSeenMs = entry.lastSeenMs,
                authToken = (entry.authToken as String?)?.trim().orEmpty(),
                lastIp = (entry.lastIp as String?)?.trim().orEmpty()
            )
        }
    }

    fun savedTokenFor(context: Context, deviceId: String): String =
        getAll(context).firstOrNull { it.deviceId == deviceId }?.authToken.orEmpty()

    @Synchronized
    fun bind(context: Context, device: BoundDevice) {
        val list = getAll(context).toMutableList()
        val prev = list.firstOrNull { it.deviceId == device.deviceId }
        list.removeAll { it.deviceId == device.deviceId }
        val normalizedIp = NsdHelper.normalizeLanHost(device.lastIp)
        val mergedIp = when {
            NsdHelper.isIpv4Host(normalizedIp) -> normalizedIp
            prev != null && NsdHelper.isIpv4Host(prev.lastIp) -> prev.lastIp
            normalizedIp.isNotBlank() -> normalizedIp
            else -> prev?.lastIp.orEmpty()
        }
        list.add(
            0,
            device.copy(
                displayName = device.displayName.ifBlank { prev?.displayName.orEmpty().ifBlank { device.deviceId } },
                lastSeenMs = System.currentTimeMillis(),
                authToken = device.authToken.ifBlank { prev?.authToken.orEmpty() },
                lastIp = mergedIp
            )
        )
        save(context, list)
    }

    @Synchronized
    fun updateSeen(context: Context, deviceId: String) {
        val list = getAll(context).toMutableList()
        val idx = list.indexOfFirst { it.deviceId == deviceId }
        if (idx >= 0) {
            list[idx] = list[idx].copy(lastSeenMs = System.currentTimeMillis())
            save(context, list)
        }
    }

    @Synchronized
    fun updateLastIp(context: Context, deviceId: String, ip: String) {
        val clean = NsdHelper.normalizeLanHost(ip)
        if (clean.isBlank()) return
        val list = getAll(context).toMutableList()
        val idx = list.indexOfFirst { it.deviceId == deviceId }
        if (idx < 0) return
        val existing = list[idx]
        // 若已有 IPv4 地址，不被 IPv6 覆盖；地址相同时不触发冗余写入
        if (existing.lastIp == clean) return
        if (NsdHelper.isIpv4Host(existing.lastIp) && !NsdHelper.isIpv4Host(clean)) return
        list[idx] = existing.copy(lastIp = clean, lastSeenMs = System.currentTimeMillis())
        save(context, list)
    }

    @Synchronized
    fun unbind(context: Context, deviceId: String) {
        save(context, getAll(context).filter { it.deviceId != deviceId })
    }

    fun isBound(context: Context, deviceId: String) =
        getAll(context).any { it.deviceId == deviceId }

    private fun save(context: Context, list: List<BoundDevice>) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putString(KEY, gson.toJson(list)).apply()
        _devices.value = list
    }
}