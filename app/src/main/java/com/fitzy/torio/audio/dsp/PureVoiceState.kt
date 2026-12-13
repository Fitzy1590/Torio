package com.fitzy.torio.audio.dsp

import kotlinx.coroutines.flow.MutableStateFlow

/** Output type picked by [com.fitzy.torio.audio.bluetooth.BluetoothAudioOptimizer]. */
enum class OutputProfile { SPEAKER, EARBUD }

/** In-process switchboard between the UI / output detector and [StudioAudioDSPChain] (same process as the player service). */
object PureVoiceState {
    /** Master Pure Voice switch (crossfaded inside the chain). */
    val enabled = MutableStateFlow(true)
    @Volatile var profile = OutputProfile.EARBUD
    @Volatile var exciter = false
    /** Speech loudness levelling inside the studio chain (Settings). */
    @Volatile var leveling = true
    /** Set when a different book starts so the loudness estimate is learned again. */
    @Volatile var levelerReset = false
    /** Plain-English state of the studio/isolator pipeline for Settings, the Pure Voice pill and the diagnostics export. */
    val status = MutableStateFlow("Off in Settings")
    /** e.g. "32-Bit Float | 48kHz"; null while the studio chain is not part of the audio pipeline. */
    val badge = MutableStateFlow<String?>(null)
    /** Set by the neural isolator processor while it runs; read by the diagnostics export. */
    @Volatile var isolatorProbe: (() -> String)? = null
    val profileFlow = MutableStateFlow(OutputProfile.EARBUD)
    fun applyProfile(p: OutputProfile) { profile = p; profileFlow.value = p }
}
