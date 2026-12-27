package com.auralis.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DeviceVolumeAndFadeTest {

    @Test
    fun microFadeVolumeBoundariesAndMonotonicity() {
        assertEquals(1f, DeviceEqProfileStore.computeMicroFadeVolume(0L, 140L, 1f, 0f), 0.001f)
        assertEquals(0f, DeviceEqProfileStore.computeMicroFadeVolume(140L, 140L, 1f, 0f), 0.001f)
        assertEquals(0f, DeviceEqProfileStore.computeMicroFadeVolume(0L, 140L, 0f, 1f), 0.001f)
        assertEquals(1f, DeviceEqProfileStore.computeMicroFadeVolume(140L, 140L, 0f, 1f), 0.001f)

        val midOut = DeviceEqProfileStore.computeMicroFadeVolume(70L, 140L, 1f, 0f)
        val lateOut = DeviceEqProfileStore.computeMicroFadeVolume(110L, 140L, 1f, 0f)
        assertTrue("Fade out should decrease monotonically", midOut in 0.05f..0.95f && lateOut < midOut)

        val earlyIn = DeviceEqProfileStore.computeMicroFadeVolume(30L, 140L, 0f, 1f)
        val midIn = DeviceEqProfileStore.computeMicroFadeVolume(70L, 140L, 0f, 1f)
        assertTrue("Fade in should increase monotonically", earlyIn in 0.01f..0.95f && midIn > earlyIn)
    }

    @Test
    fun safeRestoreVolumeClampsAndCapsNewHeadsets() {
        // Explicit saved volume is honored & clamped to 0..maxIndex
        assertEquals(12, DeviceEqProfileStore.resolveSafeRestoreVolume(12, 25, AudioRouteType.BLUETOOTH, 20))
        assertEquals(25, DeviceEqProfileStore.resolveSafeRestoreVolume(40, 25, AudioRouteType.USB_DAC, 10))
        assertEquals(0, DeviceEqProfileStore.resolveSafeRestoreVolume(-5, 25, AudioRouteType.WIRED, 10))

        // Unsaved headset route caps loud speaker volume safely to 70%
        assertEquals(17, DeviceEqProfileStore.resolveSafeRestoreVolume(null, 25, AudioRouteType.WIRED, 24))
        // Unsaved speaker keeps current volume
        assertEquals(24, DeviceEqProfileStore.resolveSafeRestoreVolume(null, 25, AudioRouteType.SPEAKER, 24))
    }
}
