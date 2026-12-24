package com.kalprix.perfectshot.audio

import android.content.Context
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.media.MediaRecorder
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.Log
import com.kalprix.perfectshot.settings.MicChoice

/** Which microphones are connected, and which one Android really uses. */
class Microphones(context: Context) {
    private val audio = context.applicationContext.getSystemService(AudioManager::class.java)
    private var callback: AudioDeviceCallback? = null
    private var bluetoothOn = false

    private fun inputs() = audio.getDevices(AudioManager.GET_DEVICES_INPUTS).toList()

    fun connected(): Set<MicChoice> = inputs().mapNotNull { kind(it.type) }.toSet()

    /** Most channels that the phone's own microphones offer. */
    fun ownChannels(): Int = inputs().filter { it.type == AudioDeviceInfo.TYPE_BUILTIN_MIC }
        .maxOfOrNull { it.channelCounts.maxOrNull() ?: 1 } ?: 0

    /** Auto prefers a plugged-in microphone. Bluetooth sounds worse, so it is never chosen by itself. */
    fun pick(wanted: MicChoice): MicChoice {
        val here = connected()
        return when {
            wanted != MicChoice.AUTO && wanted in here -> wanted
            MicChoice.USB in here -> MicChoice.USB
            MicChoice.WIRED in here -> MicChoice.WIRED
            else -> MicChoice.BUILT_IN
        }
    }

    /** The camcorder source always means the phone's own mics; the plain one follows what is plugged in. */
    fun source(mic: MicChoice) =
        if (mic == MicChoice.BUILT_IN) MediaRecorder.AudioSource.CAMCORDER else MediaRecorder.AudioSource.MIC

    /** The microphone that the running recording is getting its sound from. */
    fun inUse(source: Int): MicChoice? = audio.activeRecordingConfigurations
        .firstOrNull { it.clientAudioSource == source && it.audioDevice != null }
        ?.audioDevice?.let { kind(it.type) }

    fun watch(onChange: () -> Unit) {
        stopWatching()
        callback = object : AudioDeviceCallback() {
            override fun onAudioDevicesAdded(added: Array<out AudioDeviceInfo>) = onChange()
            override fun onAudioDevicesRemoved(removed: Array<out AudioDeviceInfo>) = onChange()
        }.also { audio.registerAudioDeviceCallback(it, Handler(Looper.getMainLooper())) }
    }

    fun stopWatching() {
        callback?.let(audio::unregisterAudioDeviceCallback)
        callback = null
    }

    /** A Bluetooth microphone only works while its call link is open. */
    @Suppress("DEPRECATION")
    fun useBluetooth(on: Boolean) {
        if (on == bluetoothOn) return
        try {
            if (Build.VERSION.SDK_INT >= 31) {
                if (on) {
                    val headset = audio.availableCommunicationDevices.firstOrNull { kind(it.type) == MicChoice.BLUETOOTH } ?: return
                    if (!audio.setCommunicationDevice(headset)) return
                } else {
                    audio.clearCommunicationDevice()
                }
            } else {
                if (on) audio.startBluetoothSco() else audio.stopBluetoothSco()
                audio.isBluetoothScoOn = on
            }
            bluetoothOn = on
        } catch (e: RuntimeException) {
            Log.w("PerfectShot", "Bluetooth microphone link failed", e)
        }
    }

    private fun kind(type: Int): MicChoice? = when (type) {
        AudioDeviceInfo.TYPE_BUILTIN_MIC -> MicChoice.BUILT_IN
        AudioDeviceInfo.TYPE_WIRED_HEADSET, AudioDeviceInfo.TYPE_LINE_ANALOG -> MicChoice.WIRED
        AudioDeviceInfo.TYPE_USB_DEVICE, AudioDeviceInfo.TYPE_USB_HEADSET, AudioDeviceInfo.TYPE_USB_ACCESSORY -> MicChoice.USB
        AudioDeviceInfo.TYPE_BLUETOOTH_SCO, AudioDeviceInfo.TYPE_BLE_HEADSET -> MicChoice.BLUETOOTH
        else -> null
    }
}
