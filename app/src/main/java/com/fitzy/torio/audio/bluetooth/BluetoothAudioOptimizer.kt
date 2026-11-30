package com.fitzy.torio.audio.bluetooth

import android.content.Context
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioManager
import com.fitzy.torio.audio.dsp.OutputProfile
import com.fitzy.torio.audio.dsp.PureVoiceState

/**
 * Picks Speaker or Earbud profile from the connected output devices and keeps it current.
 * It cannot read or change the Bluetooth codec (no public API), so it only knows the output TYPE.
 */
class BluetoothAudioOptimizer(ctx: Context) {
    private val am = ctx.getSystemService(AudioManager::class.java)
    private val cb = object : AudioDeviceCallback() {
        override fun onAudioDevicesAdded(added: Array<out AudioDeviceInfo>) = update()
        override fun onAudioDevicesRemoved(removed: Array<out AudioDeviceInfo>) = update()
    }

    fun start() { update(); am.registerAudioDeviceCallback(cb, null) }
    fun stop() = am.unregisterAudioDeviceCallback(cb)
    fun update() = PureVoiceState.applyProfile(current(am))

    companion object {
        private val EARBUD_TYPES = setOf(
            AudioDeviceInfo.TYPE_BLUETOOTH_A2DP, AudioDeviceInfo.TYPE_BLE_HEADSET, AudioDeviceInfo.TYPE_BLUETOOTH_SCO,
            AudioDeviceInfo.TYPE_WIRED_HEADPHONES, AudioDeviceInfo.TYPE_WIRED_HEADSET, AudioDeviceInfo.TYPE_USB_HEADSET,
        )
        fun current(am: AudioManager): OutputProfile =
            if (am.getDevices(AudioManager.GET_DEVICES_OUTPUTS).any { it.type in EARBUD_TYPES }) OutputProfile.EARBUD else OutputProfile.SPEAKER
    }
}
