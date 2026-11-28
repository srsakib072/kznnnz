package com.tapdeck.remote

import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothHidDevice
import android.bluetooth.BluetoothHidDeviceAppSdpSettings
import android.bluetooth.BluetoothProfile
import android.content.Context

/** Makes the phone look like a Bluetooth keyboard + mouse + media keys (Bluetooth HID device profile). */
@SuppressLint("MissingPermission")
class HidController(private val ctx: Context, private val onStatus: (String) -> Unit) {

    private var hid: BluetoothHidDevice? = null
    private var host: BluetoothDevice? = null

    private val callback = object : BluetoothHidDevice.Callback() {
        override fun onAppStatusChanged(pluggedDevice: BluetoothDevice?, registered: Boolean) {
            if (registered) {
                if (pluggedDevice != null) host = pluggedDevice
                onStatus("Ready. Pair with your PC, then tap Connect PC.")
            } else {
                onStatus("Bluetooth keyboard is not registered")
            }
        }

        override fun onConnectionStateChanged(device: BluetoothDevice, state: Int) {
            val name = device.name ?: device.address
            when (state) {
                BluetoothProfile.STATE_CONNECTED -> { host = device; onStatus("Connected to $name") }
                BluetoothProfile.STATE_CONNECTING -> onStatus("Connecting to $name…")
                BluetoothProfile.STATE_DISCONNECTED -> {
                    if (host == device) host = null
                    onStatus("Disconnected. Tap Connect PC.")
                }
            }
        }
    }

    fun start(adapter: BluetoothAdapter) {
        try {
            val ok = adapter.getProfileProxy(ctx, object : BluetoothProfile.ServiceListener {
                override fun onServiceConnected(profile: Int, proxy: BluetoothProfile) {
                    if (profile != BluetoothProfile.HID_DEVICE) return
                    val h = proxy as BluetoothHidDevice
                    hid = h
                    val sdp = BluetoothHidDeviceAppSdpSettings(
                        "TapDeck", "Keyboard and mouse", "TapDeck",
                        BluetoothHidDevice.SUBCLASS1_COMBO, DESCRIPTOR
                    )
                    h.registerApp(sdp, null, null, ctx.mainExecutor, callback)
                }

                override fun onServiceDisconnected(profile: Int) {
                    hid = null
                    host = null
                    onStatus("Bluetooth service stopped")
                }
            }, BluetoothProfile.HID_DEVICE)
            if (!ok) onStatus("This phone does not support the Bluetooth keyboard (HID) profile")
        } catch (e: Exception) {
            onStatus("Bluetooth error: ${e.message}")
        }
    }

    fun stop() {
        try { hid?.unregisterApp() } catch (e: Exception) {}
        hid = null
        host = null
    }

    fun connect(device: BluetoothDevice) {
        try { hid?.connect(device) } catch (e: Exception) { onStatus("Connect failed: ${e.message}") }
    }

    private fun send(id: Int, data: ByteArray) {
        val h = hid ?: return
        val d = host ?: return
        try { h.sendReport(d, id, data) } catch (e: Exception) {}
    }

    /** One keyboard report: modifier bits + one key code (0 = no key). */
    fun keyboard(mods: Int, key: Int) =
        send(1, byteArrayOf(mods.toByte(), 0, key.toByte(), 0, 0, 0, 0, 0))

    /** Relative mouse report. Large moves are split into several reports. */
    fun mouse(buttons: Int, dx: Int, dy: Int, wheel: Int) {
        var x = dx
        var y = dy
        var w = wheel
        do {
            val sx = x.coerceIn(-127, 127)
            val sy = y.coerceIn(-127, 127)
            val sw = w.coerceIn(-127, 127)
            send(2, byteArrayOf(buttons.toByte(), sx.toByte(), sy.toByte(), sw.toByte()))
            x -= sx
            y -= sy
            w -= sw
        } while (x != 0 || y != 0 || w != 0)
    }

    /** Media keys: bit0 volume up, bit1 volume down, bit2 mute, bit3 play/pause. */
    fun consumer(bits: Int) = send(3, byteArrayOf(bits.toByte()))

    companion object {
        val DESCRIPTOR: ByteArray = intArrayOf(
            // Keyboard (report id 1)
            0x05, 0x01, 0x09, 0x06, 0xA1, 0x01, 0x85, 0x01,
            0x05, 0x07, 0x19, 0xE0, 0x29, 0xE7, 0x15, 0x00, 0x25, 0x01, 0x75, 0x01, 0x95, 0x08, 0x81, 0x02,
            0x95, 0x01, 0x75, 0x08, 0x81, 0x01,
            0x95, 0x06, 0x75, 0x08, 0x15, 0x00, 0x25, 0x65, 0x05, 0x07, 0x19, 0x00, 0x29, 0x65, 0x81, 0x00,
            0xC0,
            // Mouse (report id 2)
            0x05, 0x01, 0x09, 0x02, 0xA1, 0x01, 0x85, 0x02, 0x09, 0x01, 0xA1, 0x00,
            0x05, 0x09, 0x19, 0x01, 0x29, 0x03, 0x15, 0x00, 0x25, 0x01, 0x95, 0x03, 0x75, 0x01, 0x81, 0x02,
            0x95, 0x01, 0x75, 0x05, 0x81, 0x03,
            0x05, 0x01, 0x09, 0x30, 0x09, 0x31, 0x09, 0x38, 0x15, 0x81, 0x25, 0x7F, 0x75, 0x08, 0x95, 0x03, 0x81, 0x06,
            0xC0, 0xC0,
            // Media keys (report id 3)
            0x05, 0x0C, 0x09, 0x01, 0xA1, 0x01, 0x85, 0x03, 0x15, 0x00, 0x25, 0x01, 0x75, 0x01, 0x95, 0x04,
            0x09, 0xE9, 0x09, 0xEA, 0x09, 0xE2, 0x09, 0xCD, 0x81, 0x02,
            0x95, 0x04, 0x81, 0x03,
            0xC0
        ).map { it.toByte() }.toByteArray()
    }
}
