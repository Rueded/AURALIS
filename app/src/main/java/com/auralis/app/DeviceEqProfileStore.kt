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
    val bandGainsDb: List<Float>,
    val exactFilters: List<ParametricEqEngine.ParametricFilterBand> = emptyList()
)

/**
 * Resolves active audio output device identity and persists per-device 10-band PEQ bindings.
 */
object DeviceEqProfileStore {
    private const val PREFS = "MusicSyncPrefs"
    const val KEY_AUTO_SWITCH_EQ = "auto_switch_eq_by_device"
    const val KEY_MICRO_FADE_ENABLED = "click_free_micro_fade"
    const val KEY_DEVICE_VOLUME_MEMORY = "device_volume_memory_enabled"
    const val KEY_AUTO_RESUME_ON_CONNECT = "auto_resume_on_headset_connect"
    private const val KEY_DEVICE_PROFILES_JSON = "device_eq_profiles_json"
    private const val KEY_DEVICE_VOLUMES_JSON = "device_volumes_json"

    fun isMicroFadeEnabled(context: Context): Boolean =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(KEY_MICRO_FADE_ENABLED, true)

    fun setMicroFadeEnabled(context: Context, enabled: Boolean) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putBoolean(KEY_MICRO_FADE_ENABLED, enabled).apply()
    }

    fun isVolumeMemoryEnabled(context: Context): Boolean =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(KEY_DEVICE_VOLUME_MEMORY, true)

    fun setVolumeMemoryEnabled(context: Context, enabled: Boolean) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putBoolean(KEY_DEVICE_VOLUME_MEMORY, enabled).apply()
    }

    fun isAutoResumeOnConnectEnabled(context: Context): Boolean =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(KEY_AUTO_RESUME_ON_CONNECT, false)

    fun setAutoResumeOnConnectEnabled(context: Context, enabled: Boolean) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putBoolean(KEY_AUTO_RESUME_ON_CONNECT, enabled).apply()
    }

    /**
     * Perceptual logarithmic micro-fade volume curve (default 140ms) preventing digital clicks on play/pause.
     */
    fun computeMicroFadeVolume(elapsedMs: Long, durationMs: Long, fromVol: Float, toVol: Float): Float {
        if (durationMs <= 0L || elapsedMs >= durationMs) return toVol.coerceIn(0f, 1f)
        if (elapsedMs <= 0L) return fromVol.coerceIn(0f, 1f)
        val t = (elapsedMs.toFloat() / durationMs.toFloat()).coerceIn(0f, 1f)
        // Smooth S-curve / squared perceptual ramp (avoids harsh jump near silence)
        val shaped = if (toVol < fromVol) {
            1f - (1f - t) * (1f - t)
        } else {
            t * t
        }
        return (fromVol + (toVol - fromVol) * shaped).coerceIn(0f, 1f)
    }

    /**
     * Resolves a safe stream volume index when switching routes.
     * Unsaved wired/BT/USB routes cap loud speaker volumes to <= 70% of maxIndex to protect ears & IEMs.
     */
    fun resolveSafeRestoreVolume(
        savedIndex: Int?,
        maxIndex: Int,
        routeType: AudioRouteType,
        currentIndex: Int
    ): Int {
        val safeMax = maxIndex.coerceAtLeast(1)
        if (savedIndex != null) return savedIndex.coerceIn(0, safeMax)
        if (routeType == AudioRouteType.SPEAKER) return currentIndex.coerceIn(0, safeMax)
        val safeCap = (safeMax * 0.70f).toInt().coerceAtLeast(1)
        return currentIndex.coerceIn(0, safeCap)
    }

    fun getDeviceVolume(context: Context, deviceKey: String): Int? {
        val raw = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(KEY_DEVICE_VOLUMES_JSON, null) ?: return null
        return try {
            val obj = JSONObject(raw)
            if (obj.has(deviceKey)) obj.getInt(deviceKey) else null
        } catch (_: Exception) {
            null
        }
    }

    fun saveDeviceVolume(context: Context, deviceKey: String, volumeIndex: Int) {
        if (deviceKey.isBlank()) return
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val obj = try {
            JSONObject(prefs.getString(KEY_DEVICE_VOLUMES_JSON, "{}") ?: "{}")
        } catch (_: Exception) {
            JSONObject()
        }
        obj.put(deviceKey, volumeIndex.coerceAtLeast(0))
        prefs.edit().putString(KEY_DEVICE_VOLUMES_JSON, obj.toString()).apply()
    }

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

    private fun getSystemActiveMediaDevices(audioManager: AudioManager): List<AudioDeviceInfo> {
        if (android.os.Build.VERSION.SDK_INT >= 33) {
            try {
                val attrs = android.media.AudioAttributes.Builder()
                    .setUsage(android.media.AudioAttributes.USAGE_MEDIA)
                    .setContentType(android.media.AudioAttributes.CONTENT_TYPE_MUSIC)
                    .build()
                val active = audioManager.getAudioDevicesForAttributes(attrs)
                if (active.isNotEmpty()) return active
            } catch (_: Throwable) {}
        }
        return emptyList()
    }

    /**
     * Resolves the best matching live [AudioDeviceInfo] for a user-selected [targetId].
     * When multiple endpoints share the same physical device (e.g. BLE Headset + Bluetooth A2DP,
     * or USB Headset + USB Device), prefers the OS-active media route or A2DP/USB media sink.
     */
    fun resolvePreferredAudioDevice(audioManager: AudioManager, targetId: Int): AudioDeviceInfo? {
        val outputs = audioManager.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
        val direct = outputs.firstOrNull { it.id == targetId } ?: return null
        val targetRoute = routeTypeForDevice(direct) ?: return direct
        val activeIds = getSystemActiveMediaDevices(audioManager).map { it.id }.toSet()
        if (direct.id in activeIds) return direct

        val targetKey = "${targetRoute.name.lowercase()}:${normalizedProductName(direct)}"
        val samePhysicalDevices = outputs.filter { dev ->
            val rt = routeTypeForDevice(dev) ?: return@filter false
            "${rt.name.lowercase()}:${normalizedProductName(dev)}" == targetKey
        }
        if (samePhysicalDevices.size <= 1) return direct

        samePhysicalDevices.firstOrNull { it.id in activeIds }?.let { return it }
        return samePhysicalDevices.minByOrNull { devicePriorityScore(it) } ?: direct
    }

    private fun devicePriorityScore(device: AudioDeviceInfo): Int = when (device.type) {
        AudioDeviceInfo.TYPE_BLUETOOTH_A2DP -> 0
        AudioDeviceInfo.TYPE_USB_HEADSET -> 1
        AudioDeviceInfo.TYPE_USB_DEVICE -> 2
        AudioDeviceInfo.TYPE_WIRED_HEADPHONES -> 3
        AudioDeviceInfo.TYPE_WIRED_HEADSET -> 4
        AudioDeviceInfo.TYPE_BLE_HEADSET -> 5
        AudioDeviceInfo.TYPE_BLE_SPEAKER -> 6
        AudioDeviceInfo.TYPE_BLE_BROADCAST -> 7
        AudioDeviceInfo.TYPE_BUILTIN_SPEAKER -> 8
        else -> 9
    }

    private fun normalizedProductName(device: AudioDeviceInfo): String {
        val raw = device.productName?.toString()?.trim().orEmpty()
        return raw.lowercase().replace(Regex("[^a-z0-9]+"), "_").trim('_').ifEmpty { "default" }
    }

    fun activeMediaPlaybackRoutes(context: Context, audioManager: AudioManager): List<AudioRouteInfo> {
        if (android.os.Build.VERSION.SDK_INT >= 30) {
            try {
                val routes = audioManager.activePlaybackConfigurations.mapNotNull { cfg ->
                    if (cfg.audioAttributes?.usage == android.media.AudioAttributes.USAGE_MEDIA) {
                        cfg.audioDeviceInfo?.takeIf { routeTypeForDevice(it) != null }
                            ?.let { routeInfoForDevice(context, it) }
                    } else null
                }
                if (routes.isNotEmpty()) return routes
            } catch (_: Throwable) {}
        }
        return emptyList()
    }

    fun resolveCurrentRoute(
        context: Context,
        audioManager: AudioManager,
        preferredDeviceId: Int? = null,
        activeTrackRoutedDevice: AudioDeviceInfo? = null
    ): AudioRouteInfo {
        val outputs = audioManager.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
        if (preferredDeviceId != null) {
            outputs.firstOrNull { it.id == preferredDeviceId && routeTypeForDevice(it) != null }?.let {
                return routeInfoForDevice(context, it)
            }
        }
        if (activeTrackRoutedDevice != null && routeTypeForDevice(activeTrackRoutedDevice) != null) {
            return routeInfoForDevice(context, activeTrackRoutedDevice)
        }
        // Query Android AudioPolicy's actual active output for media playback on API 33+
        getSystemActiveMediaDevices(audioManager).firstOrNull { routeTypeForDevice(it) != null }?.let {
            return routeInfoForDevice(context, it)
        }
        activeMediaPlaybackRoutes(context, audioManager).firstOrNull()?.let { return it }
        @Suppress("DEPRECATION")
        if (audioManager.isBluetoothA2dpOn) {
            val bt = outputs.firstOrNull {
                it.type == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP ||
                    it.type == AudioDeviceInfo.TYPE_BLE_HEADSET ||
                    it.type == AudioDeviceInfo.TYPE_BLE_SPEAKER
            }
            if (bt != null) return routeInfoForDevice(context, bt)
        }
        @Suppress("DEPRECATION")
        if (audioManager.isWiredHeadsetOn) {
            val wiredOrUsb = outputs.firstOrNull {
                it.type == AudioDeviceInfo.TYPE_WIRED_HEADPHONES ||
                    it.type == AudioDeviceInfo.TYPE_WIRED_HEADSET ||
                    it.type == AudioDeviceInfo.TYPE_USB_HEADSET ||
                    it.type == AudioDeviceInfo.TYPE_USB_DEVICE ||
                    it.type == AudioDeviceInfo.TYPE_LINE_ANALOG
            }
            if (wiredOrUsb != null) return routeInfoForDevice(context, wiredOrUsb)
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
                val exactArr = item.optJSONArray("exactFilters")
                val exactList = if (exactArr != null) {
                    buildList {
                        for (i in 0 until exactArr.length()) {
                            val f = exactArr.optJSONObject(i) ?: continue
                            val fc = f.optDouble("fc", 0.0).toFloat()
                            val q = f.optDouble("q", 0.707).toFloat()
                            if (fc >= 20f && q > 0.05f) {
                                add(
                                    ParametricEqEngine.ParametricFilterBand(
                                        type = f.optString("type", "PK").uppercase(),
                                        freqHz = fc.coerceIn(20f, 20000f),
                                        gainDb = f.optDouble("gain", 0.0).toFloat().coerceIn(-15f, 15f),
                                        q = q.coerceIn(0.2f, 12f)
                                    )
                                )
                            }
                        }
                    }
                } else emptyList()
                result[key] = BoundDeviceEqProfile(
                    deviceKey = key,
                    displayName = item.optString("name", key),
                    enabled = item.optBoolean("enabled", true),
                    preampDb = item.optDouble("preamp", 0.0).toFloat().coerceIn(-20f, 6f),
                    bandGainsDb = gains,
                    exactFilters = exactList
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
        gainsDb: List<Float>,
        exactFilters: List<ParametricEqEngine.ParametricFilterBand> = emptyList()
    ) {
        val all = getAllProfiles(context).toMutableMap()
        all[route.deviceKey] = BoundDeviceEqProfile(
            deviceKey = route.deviceKey,
            displayName = route.displayName,
            enabled = enabled,
            preampDb = preampDb.coerceIn(-20f, 6f),
            bandGainsDb = ParametricEqEngine.BAND_FREQS_HZ.indices.map { i ->
                (gainsDb.getOrNull(i) ?: 0f).coerceIn(-15f, 15f)
            },
            exactFilters = exactFilters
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
                if (profile.exactFilters.isNotEmpty()) {
                    put("exactFilters", JSONArray().apply {
                        profile.exactFilters.forEach { f ->
                            put(JSONObject().apply {
                                put("type", f.type)
                                put("fc", f.freqHz.toDouble())
                                put("gain", f.gainDb.toDouble())
                                put("q", f.q.toDouble())
                            })
                        }
                    })
                }
            }
            root.put(key, obj)
        }
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putString(KEY_DEVICE_PROFILES_JSON, root.toString()).apply()
    }
}
