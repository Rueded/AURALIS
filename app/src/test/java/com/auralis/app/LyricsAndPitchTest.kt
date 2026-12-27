package com.auralis.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class LyricsAndPitchTest {

    @Test
    fun mergeRomanizationAttachesWithoutDisturbingTranslation() {
        val base = "[00:10.00]君の名は\n[00:10.00]你的名字\n[00:20.00]前前前世"
        val roma = "[00:10.00]kimi no na wa\n[00:20.00]zen zen zense"
        val merged = LrcParser.mergeRomanizationRaw(base, roma)
        val parsed = LrcParser.parseRaw(merged)
        assertEquals(2, parsed.size)
        assertEquals("君の名は", parsed[0].text)
        assertEquals("你的名字", parsed[0].translation)
        assertEquals("kimi no na wa", parsed[0].romanization)
        assertEquals("前前前世", parsed[1].text)
        assertNull(parsed[1].translation)
        assertEquals("zen zen zense", parsed[1].romanization)
    }

    @Test
    fun pitchHelperSupportsPitchLockSemitonesAnd432Hz() {
        // Pitch lock keeps 1.0 pitch when speed changes
        assertEquals(1.0f, PlaybackPitchHelper.computePlaybackPitch(1.5f, pitchLock = true, semitones = 0f, tuning432Hz = false), 0.001f)
        // Without pitch lock, pitch tracks speed
        assertEquals(1.25f, PlaybackPitchHelper.computePlaybackPitch(1.25f, pitchLock = false, semitones = 0f, tuning432Hz = false), 0.001f)
        // +12 semitones doubles pitch, -12 halves pitch
        assertEquals(2.0f, PlaybackPitchHelper.computePlaybackPitch(1.0f, pitchLock = true, semitones = 12f, tuning432Hz = false), 0.001f)
        assertEquals(0.5f, PlaybackPitchHelper.computePlaybackPitch(1.0f, pitchLock = true, semitones = -12f, tuning432Hz = false), 0.001f)
        // 432 Hz concert tuning lowers pitch by 432/440
        assertEquals(432f / 440f, PlaybackPitchHelper.computePlaybackPitch(1.0f, pitchLock = true, semitones = 0f, tuning432Hz = true), 0.0005f)
    }
}
