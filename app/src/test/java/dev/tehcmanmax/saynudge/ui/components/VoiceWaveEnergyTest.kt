package dev.tehcmanmax.saynudge.ui.components

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class VoiceWaveEnergyTest {

    @Test
    fun silentMicLevel_isFlat() {
        // VoiceRecorderController reports 0.04 for silence / idle.
        assertEquals(0f, voiceWaveEnergy(0.04f), 0f)
        assertEquals(0f, voiceWaveEnergy(0f), 0f)
        assertEquals(0f, voiceWaveEnergy(-1f), 0f)
        assertEquals(0f, voiceWaveEnergy(Float.NaN), 0f)
    }

    @Test
    fun roomNoiseAtOrBelowGate_isFlat() {
        assertEquals(0f, voiceWaveEnergy(VOICE_WAVE_NOISE_GATE), 0f)
        assertEquals(0f, voiceWaveEnergy(VOICE_WAVE_NOISE_GATE - 0.01f), 0f)
    }

    @Test
    fun speech_movesWaveProportionallyToLoudness() {
        val quiet = voiceWaveEnergy(0.3f)
        val loud = voiceWaveEnergy(0.8f)
        assertTrue(quiet > 0f)
        assertTrue(loud > quiet)
        assertEquals(1f, voiceWaveEnergy(1f), 1e-6f)
        assertEquals(1f, voiceWaveEnergy(5f), 0f)
    }
}
