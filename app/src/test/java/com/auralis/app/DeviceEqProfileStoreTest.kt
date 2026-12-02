package com.auralis.app

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioManager
import androidx.test.core.app.ApplicationProvider
import com.google.common.collect.ImmutableList
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import org.robolectric.shadows.AudioDeviceInfoBuilder

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class DeviceEqProfileStoreTest {

    @Test
    fun resolveCurrentRouteRespectsOsActiveMediaRouteOverStaticUsbPriority() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        val shadowAudio = Shadows.shadowOf(audioManager)

        val usbDac = AudioDeviceInfoBuilder.newBuilder()
            .setType(AudioDeviceInfo.TYPE_USB_DEVICE)
            .build()
        val btA2dp = AudioDeviceInfoBuilder.newBuilder()
            .setType(AudioDeviceInfo.TYPE_BLUETOOTH_A2DP)
            .build()
        val speaker = AudioDeviceInfoBuilder.newBuilder()
            .setType(AudioDeviceInfo.TYPE_BUILTIN_SPEAKER)
            .build()

        shadowAudio.setOutputDevices(listOf(usbDac, btA2dp, speaker))

        val mediaAttrs = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_MEDIA)
            .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
            .build()

        // OS routed media to Bluetooth even though USB DAC is still connected
        shadowAudio.setAudioDevicesForAttributes(mediaAttrs, ImmutableList.of(btA2dp))
        val autoBt = DeviceEqProfileStore.resolveCurrentRoute(
            context = context,
            audioManager = audioManager,
            preferredDeviceId = null
        )
        assertEquals(AudioRouteType.BLUETOOTH, autoBt.routeType)

        // OS routed media to built-in Speaker even while USB & BT are connected
        shadowAudio.setAudioDevicesForAttributes(mediaAttrs, ImmutableList.of(speaker))
        val autoSpeaker = DeviceEqProfileStore.resolveCurrentRoute(
            context = context,
            audioManager = audioManager,
            preferredDeviceId = null
        )
        assertEquals(AudioRouteType.SPEAKER, autoSpeaker.routeType)
    }

    @Test
    fun resolvePreferredAudioDevicePrefersA2dpOverBleForSameDevice() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        val shadowAudio = Shadows.shadowOf(audioManager)

        val bleHeadset = AudioDeviceInfoBuilder.newBuilder()
            .setType(AudioDeviceInfo.TYPE_BLE_HEADSET)
            .build()
        val a2dpHeadset = AudioDeviceInfoBuilder.newBuilder()
            .setType(AudioDeviceInfo.TYPE_BLUETOOTH_A2DP)
            .build()

        shadowAudio.setOutputDevices(listOf(bleHeadset, a2dpHeadset))

        val resolved = DeviceEqProfileStore.resolvePreferredAudioDevice(audioManager, bleHeadset.id)
        assertNotNull(resolved)
        assertEquals(AudioDeviceInfo.TYPE_BLUETOOTH_A2DP, resolved!!.type)
    }
}
