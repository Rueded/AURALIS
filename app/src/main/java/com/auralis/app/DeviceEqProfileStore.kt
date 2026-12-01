package com.auralis.app

import android.content.Context
import android.media.AudioDeviceInfo
import android.media.AudioManager
import org.json.JSONArray
import org.json.JSONObject

enum class AudioRouteType { USB_DAC, BLUETOOTH, WIRED, SPEAKER }

data class AudioRouteInfo(
    val routeType: AudioRouteType = AudioRouteType.SPEAKER,
    val deviceKey: String = "speaker:default",
    val displayName: String = "Speaker"
) {
    fun shortLabel(context: Context): String = when (routeType) {
        AudioRouteType.USB_DAC -> "${context.getString(R.string.route_type_usb_dac)} · $displayName"
        AudioRouteType.BLUETOOTH -> "${context.getString(R.string.route_type_bluetooth)} · $displayName"
        AudioRouteType.WIRED -> "${context.getString(R.string.route_type_wired)} · $displayName"
        AudioRouteType.SPEAKER -> context.getString(R.string.route_type_speaker)
    }
}

data class OutputEndpointInfo(
    val id: Int,
    val routeType: AudioRouteType,
    val deviceKey: String,
    val displayName: String,
    val ratesSummary: String = "",
    val bitsSummary: String = ""
)

data class BoundDeviceEqProfile(
    val deviceKey: String,
    val displayName: String,
    val enabled: Boolean,
    val preampDb: Float,
    val bandGainsDb: List<Float>
)

/**
 * Resolves active audio output device identity and persists per-device 10-band PEQ bindings.
 */
object DeviceEqProfileStore {
    private const val PREFS = "MusicSyncPrefs"
    const val KEY_AUTO_SWITCH_EQ = "auto_switch_eq_by_device"
    private const val KEY_DEVICE_PROFILES_JSON = "device_eq_profiles_json"

    fun isAutoSwitchEnabled(context: Context): Boolean =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(KEY_AUTO_SWITCH_EQ, true)

    fun setAutoSwitchEnabled(context: Context, enabled: Boolean) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putBoolean(KEY_AUTO_SWITCH_EQ, enabled).apply()
    }

    fun routeTypeForDevice(dev: AudioDeviceInfo): AudioRouteType? = when (dev.type) {
        AudioDeviceInfo.TYPE_USB_DEVICE, AudioDeviceInfo.TYPE_USB_HEADSET -> AudioRouteType.USB_DAC
        AudioDeviceInfo.TYPE_BLUETOOTH_A2DP,
        AudioDeviceInfo.TYPE_BLE_HEADSET,
        AudioDeviceInfo.TYPE_BLE_SPEAKER,
        AudioDeviceInfo.TYPE_BLE_BROADCAST -> AudioRouteType.BLUETOOTH
        AudioDeviceInfo.TYPE_WIRED_HEADPHONES,
        AudioDeviceInfo.TYPE_WIRED_HEADSET,
        AudioDeviceInfo.TYPE_LINE_ANALOG,
        AudioDeviceInfo.TYPE_LINE_DIGITAL,
        AudioDeviceInfo.TYPE_HDMI,
        AudioDeviceInfo.TYPE_HDMI_ARC -> AudioRouteType.WIRED
        AudioDeviceInfo.TYPE_BUILTIN_SPEAKER -> AudioRouteType.SPEAKER
        else -> null
    }

    fun routeInfoForDevice(context: Context, dev: AudioDeviceInfo): AudioRouteInfo {
        val type = routeTypeForDevice(dev) ?: AudioRouteType.SPEAKER
        val rawName = dev.productName?.toString()?.trim().orEmpty()
        return when (type) {
            AudioRouteType.USB_DAC -> {
                val name = rawName.ifEmpty { "USB DAC" }
                AudioRouteInfo(AudioRouteType.USB_DAC, "usb:${name.lowercase()}", name)
            }
            AudioRouteType.BLUETOOTH -> {
                val name = rawName.ifEmpty { "Bluetooth" }
                AudioRouteInfo(AudioRouteType.BLUETOOTH, "bt:${name.lowercase()}", name)
            }
            AudioRouteType.WIRED -> {
                val name = rawName.ifEmpty { context.getString(R.string.route_type_wired) }
                AudioRouteInfo(AudioRouteType.WIRED, "wired:${name.lowercase()}", name)
            }
            AudioRouteType.SPEAKER -> {
                AudioRouteInfo(AudioRouteType.SPEAKER, "speaker:default", context.getString(R.string.route_type_speaker))
            }
        }
    }

    fun listSelectableOutputs(context: Context, audioManager: AudioManager): List<OutputEndpointInfo> {
        val outputs = audioManager.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
        val dedup = linkedMapOf<String, OutputEndpointInfo>()
        // Prioritize USB DAC -> Bluetooth -> Wired -> Speaker, keeping A2DP ahead of BLE for same device name
        val sorted = outputs.sortedWith(
            compareBy<AudioDeviceInfo>(
                {
                    when (routeTypeForDevice(it)) {
                        AudioRouteType.USB_DAC -> 0
                        AudioRouteType.BLUETOOTH -> 1
                        AudioRouteType.WIRED -> 2
                        AudioRouteType.SPEAKER -> 3
                        null -> 9
                    }
                },
                { if (it.type == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP) 0 else 1 }
            )
        )
        for (dev in sorted) {
            routeTypeForDevice(dev) ?: continue
            val route = routeInfoForDevice(context, dev)
            if (dedup.containsKey(route.deviceKey)) continue
            val rates = dev.sampleRates.toList().sorted()
            val ratesSummary = when {
                rates.isEmpty() -> ""
                rates.size == 1 -> "${rates.first() / 1000.0}kHz"
                else -> "${rates.first() / 1000.0}k–${rates.last() / 1000.0}kHz"
            }
            val bits = dev.encodings.toList().mapNotNull { enc ->
                when (enc) {
                    android.media.AudioFormat.ENCODING_PCM_8BIT -> "8bit"
                    android.media.AudioFormat.ENCODING_PCM_16BIT -> "16bit"
                    android.media.AudioFormat.ENCODING_PCM_24BIT_PACKED -> "24bit"
                    android.media.AudioFormat.ENCODING_PCM_32BIT -> "32bit"
                    android.media.AudioFormat.ENCODING_PCM_FLOAT -> "32f"
                    else -> null
                }
            }.distinct()
            val bitsSummary = bits.joinToString("/")
            dedup[route.deviceKey] = OutputEndpointInfo(
                id = dev.id,
                routeType = route.routeType,
                deviceKey = route.deviceKey,
                displayName = route.displayName,
                ratesSummary = ratesSummary,
                bitsSummary = bitsSummary
            )
        }
        return dedup.values.toList()
    }

    fun resolveCurrentRoute(
        context: Context,
        audioManager: AudioManager,
        preferredDeviceId: Int? = null
    ): AudioRouteInfo {
        val outputs = audioManager.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
        if (preferredDeviceId != null) {
            outputs.firstOrNull { it.id == preferredDeviceId && routeTypeForDevice(it) != null }?.let {
                return routeInfoForDevice(context, it)
            }
        }
        val usb = outputs.firstOrNull {
            it.type == AudioDeviceInfo.TYPE_USB_DEVICE || it.type == AudioDeviceInfo.TYPE_USB_HEADSET
        }
        if (usb != null) return routeInfoForDevice(context, usb)
        val bt = outputs.firstOrNull {
            it.type == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP ||
                it.type == AudioDeviceInfo.TYPE_BLE_HEADSET ||
                it.type == AudioDeviceInfo.TYPE_BLE_SPEAKER ||
                it.type == AudioDeviceInfo.TYPE_BLE_BROADCAST
        }
        if (bt != null) return routeInfoForDevice(context, bt)
        val wired = outputs.firstOrNull {
            it.type == AudioDeviceInfo.TYPE_WIRED_HEADPHONES ||
                it.type == AudioDeviceInfo.TYPE_WIRED_HEADSET ||
                it.type == AudioDeviceInfo.TYPE_LINE_ANALOG
        }
        if (wired != null) return routeInfoForDevice(context, wired)
        return AudioRouteInfo(AudioRouteType.SPEAKER, "speaker:default", context.getString(R.string.route_type_speaker))
    }

    fun getAllProfiles(context: Context): Map<String, BoundDeviceEqProfile> {
        val raw = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(KEY_DEVICE_PROFILES_JSON, null) ?: return emptyMap()
        val result = linkedMapOf<String, BoundDeviceEqProfile>()
        try {
            val obj = JSONObject(raw)
            obj.keys().forEach { key ->
                val item = obj.optJSONObject(key) ?: return@forEach
                val gainsArr = item.optJSONArray("gains") ?: JSONArray()
                val gains = (0 until ParametricEqEngine.BAND_FREQS_HZ.size).map { idx ->
                    gainsArr.optDouble(idx, 0.0).toFloat().coerceIn(-15f, 15f)
                }
                result[key] = BoundDeviceEqProfile(
                    deviceKey = key,
                    displayName = item.optString("name", key),
                    enabled = item.optBoolean("enabled", true),
                    preampDb = item.optDouble("preamp", 0.0).toFloat().coerceIn(-12f, 6f),
                    bandGainsDb = gains
                )
            }
        } catch (_: Exception) {}
        return result
    }

    fun getProfile(context: Context, deviceKey: String): BoundDeviceEqProfile? =
        getAllProfiles(context)[deviceKey]

    fun bindCurrentProfile(
        context: Context,
        route: AudioRouteInfo,
        enabled: Boolean,
        preampDb: Float,
        gainsDb: List<Float>
    ) {
        val all = getAllProfiles(context).toMutableMap()
        all[route.deviceKey] = BoundDeviceEqProfile(
            deviceKey = route.deviceKey,
            displayName = route.displayName,
            enabled = enabled,
            preampDb = preampDb.coerceIn(-12f, 6f),
            bandGainsDb = ParametricEqEngine.BAND_FREQS_HZ.indices.map { i ->
                (gainsDb.getOrNull(i) ?: 0f).coerceIn(-15f, 15f)
            }
        )
        saveAll(context, all)
    }

    fun unbindProfile(context: Context, deviceKey: String) {
        val all = getAllProfiles(context).toMutableMap()
        if (all.remove(deviceKey) != null) saveAll(context, all)
    }

    fun exportJson(context: Context): String =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY_DEVICE_PROFILES_JSON, "") ?: ""

    fun importJsonIfNonEmpty(context: Context, json: String?) {
        if (json.isNullOrBlank()) return
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putString(KEY_DEVICE_PROFILES_JSON, json).apply()
    }

    private fun saveAll(context: Context, map: Map<String, BoundDeviceEqProfile>) {
        val root = JSONObject()
        map.forEach { (key, profile) ->
            val obj = JSONObject().apply {
                put("name", profile.displayName)
                put("enabled", profile.enabled)
                put("preamp", profile.preampDb.toDouble())
                put("gains", JSONArray().apply { profile.bandGainsDb.forEach { put(it.toDouble()) } })
            }
            root.put(key, obj)
        }
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putString(KEY_DEVICE_PROFILES_JSON, root.toString()).apply()
    }
}
