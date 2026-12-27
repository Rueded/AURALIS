package com.auralis.app

import kotlin.math.pow

/**
 * Pure playback pitch calculation helper supporting:
 *  - Pitch-Lock (time-stretch without chipmunk distortion)
 *  - Independent semitone shift (-12..+12 st)
 *  - Reference 432 Hz concert tuning toggle
 */
object PlaybackPitchHelper {
    const val RATIO_432HZ = 432f / 440f

    fun computePlaybackPitch(
        speed: Float,
        pitchLock: Boolean,
        semitones: Float,
        tuning432Hz: Boolean
    ): Float {
        val base = if (pitchLock) 1.0f else speed.coerceIn(0.5f, 2.0f)
        val semitoneFactor = 2.0.pow((semitones.coerceIn(-12f, 12f)) / 12.0).toFloat()
        val tuningFactor = if (tuning432Hz) RATIO_432HZ else 1.0f
        return (base * semitoneFactor * tuningFactor).coerceIn(0.5f, 2.0f)
    }
}
