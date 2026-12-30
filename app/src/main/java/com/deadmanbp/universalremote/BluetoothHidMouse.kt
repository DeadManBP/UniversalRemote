package com.deadmanbp.universalremote

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothHidDevice
import android.bluetooth.BluetoothHidDeviceAppSdpSettings
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import androidx.core.content.ContextCompat
import java.util.concurrent.Executors

class BluetoothHidMouse(
    context: Context,
    private val onStateChanged: (connectedName: String?, status: String) -> Unit
) {
    private val appContext = context.applicationContext
    private val mainHandler = Handler(Looper.getMainLooper())
    private val executor = Executors.newSingleThreadExecutor()
    private val adapter: BluetoothAdapter? by lazy {
        (appContext.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager)?.adapter
    }

    private var hidDevice: BluetoothHidDevice? = null
    private var connectedHost: BluetoothDevice? = null
    private var appRegistered = false

    private fun notifyState(name: String?, status: String) {
        mainHandler.post { onStateChanged(name, status) }
    }

    fun isSupported(): Boolean = Build.VERSION.SDK_INT >= Build.VERSION_CODES.P && adapter != null

    fun isBluetoothEnabled(): Boolean = runCatching { adapter?.isEnabled == true }.getOrDefault(false)

    fun hasPermission(): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return true
        return ContextCompat.checkSelfPermission(
            appContext,
            Manifest.permission.BLUETOOTH_CONNECT
        ) == PackageManager.PERMISSION_GRANTED
    }

    @SuppressLint("MissingPermission")
    fun bondedDevices(): List<BluetoothDevice> {
        if (!hasPermission()) return emptyList()
        return runCatching { adapter?.bondedDevices?.toList().orEmpty() }.getOrDefault(emptyList())
    }

    fun isConnected(): Boolean = connectedHost != null

    @SuppressLint("MissingPermission")
    fun start() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) {
            notifyState(null, "Bluetooth HID requires Android 9+")
            return
        }
        val btAdapter = adapter
        if (btAdapter == null || !btAdapter.isEnabled) {
            notifyState(null, "Turn on Bluetooth to use Mouse on Google TV")
            return
        }
        if (!hasPermission()) {
            notifyState(null, "Bluetooth permission required")
            return
        }
        if (hidDevice != null && appRegistered) return

        runCatching {
            btAdapter.getProfileProxy(appContext, object : BluetoothProfile.ServiceListener {
                override fun onServiceConnected(profile: Int, proxy: BluetoothProfile) {
                    if (profile != BluetoothProfile.HID_DEVICE) return
                    val hid = proxy as BluetoothHidDevice
                    hidDevice = hid
                    registerApp(hid)
                }

                override fun onServiceDisconnected(profile: Int) {
                    if (profile == BluetoothProfile.HID_DEVICE) {
                        hidDevice = null
                        connectedHost = null
                        appRegistered = false
                        notifyState(null, "Bluetooth HID disconnected")
                    }
                }
            }, BluetoothProfile.HID_DEVICE)
        }.onFailure {
            notifyState(null, "Bluetooth HID unavailable")
        }
    }

    @SuppressLint("MissingPermission")
    private fun registerApp(hid: BluetoothHidDevice) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P || !hasPermission()) return
        val sdp = BluetoothHidDeviceAppSdpSettings(
            "Universal Remote",
            "Virtual Mouse",
            "UniversalRemote",
            BluetoothHidDevice.SUBCLASS1_MOUSE,
            MOUSE_REPORT_DESCRIPTOR
        )
        runCatching {
            hid.registerApp(sdp, null, null, executor, object : BluetoothHidDevice.Callback() {
                override fun onAppStatusChanged(pluggedDevice: BluetoothDevice?, registered: Boolean) {
                    appRegistered = registered
                    if (registered) {
                        if (pluggedDevice != null) {
                            connectedHost = pluggedDevice
                            val name = runCatching { pluggedDevice.name }.getOrNull() ?: "TV"
                            notifyState(name, "Mouse connected to $name")
                            sendWakeNudge(hid, pluggedDevice)
                        } else {
                            notifyState(null, "Select your paired TV to connect mouse")
                        }
                    } else {
                        connectedHost = null
                        notifyState(null, "Bluetooth mouse unregistered")
                    }
                }

                override fun onConnectionStateChanged(device: BluetoothDevice?, state: Int) {
                    when (state) {
                        BluetoothProfile.STATE_CONNECTED -> {
                            connectedHost = device
                            val name = runCatching { device?.name }.getOrNull() ?: "TV"
                            notifyState(name, "Mouse connected to $name")
                            if (device != null) sendWakeNudge(hid, device)
                        }
                        BluetoothProfile.STATE_CONNECTING -> {
                            val name = runCatching { device?.name }.getOrNull() ?: "TV"
                            notifyState(null, "Connecting mouse to $name…")
                        }
                        BluetoothProfile.STATE_DISCONNECTED -> {
                            if (connectedHost?.address == device?.address) {
                                connectedHost = null
                            }
                            notifyState(null, "Mouse disconnected")
                        }
                    }
                }

                override fun onGetReport(device: BluetoothDevice?, type: Byte, id: Byte, bufferSize: Int) {
                    if (device != null) {
                        runCatching { hid.replyReport(device, type, id, byteArrayOf(0, 0, 0, 0)) }
                    }
                }

                override fun onSetProtocol(device: BluetoothDevice?, protocol: Byte) {
                    // Accept both Boot and Report protocol modes cleanly.
                }
            })
        }
    }

    @SuppressLint("MissingPermission")
    private fun sendWakeNudge(hid: BluetoothHidDevice, host: BluetoothDevice) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P || !hasPermission()) return
        executor.execute {
            runCatching {
                Thread.sleep(250)
                hid.sendReport(host, REPORT_ID, byteArrayOf(0, 2, 0, 0))
                Thread.sleep(20)
                hid.sendReport(host, REPORT_ID, byteArrayOf(0, (-2).toByte(), 0, 0))
            }
        }
    }

    @SuppressLint("MissingPermission")
    fun connect(device: BluetoothDevice) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P || !hasPermission()) return
        val hid = hidDevice
        if (hid == null || !appRegistered) {
            start()
            notifyState(null, "Initializing Bluetooth mouse… try again")
            return
        }
        runCatching {
            val name = runCatching { device.name }.getOrNull() ?: "TV"
            notifyState(null, "Connecting mouse to $name…")
            hid.connect(device)
        }.onFailure {
            notifyState(null, "Could not connect Bluetooth mouse")
        }
    }

    @SuppressLint("MissingPermission")
    fun disconnect() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P || !hasPermission()) return
        val host = connectedHost ?: return
        runCatching { hidDevice?.disconnect(host) }
        connectedHost = null
        notifyState(null, "Mouse disconnected")
    }

    @SuppressLint("MissingPermission")
    fun move(dx: Int, dy: Int) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P || !hasPermission()) return
        val hid = hidDevice ?: return
        val host = connectedHost ?: return
        val clampedX = dx.coerceIn(-127, 127).toByte()
        val clampedY = dy.coerceIn(-127, 127).toByte()
        if (clampedX == 0.toByte() && clampedY == 0.toByte()) return
        val ok = runCatching {
            hid.sendReport(host, REPORT_ID, byteArrayOf(0, clampedX, clampedY, 0))
        }.getOrDefault(false)
        if (!ok) {
            notifyState(runCatching { host.name }.getOrNull() ?: "TV", "TV rejected mouse report — forget & re-pair Bluetooth")
        }
    }

    @SuppressLint("MissingPermission")
    fun clickLeft() {
        sendButtonClick(1)
    }

    @SuppressLint("MissingPermission")
    fun clickRight() {
        sendButtonClick(2)
    }

    @SuppressLint("MissingPermission")
    private fun sendButtonClick(buttonMask: Int) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P || !hasPermission()) return
        val hid = hidDevice ?: return
        val host = connectedHost ?: return
        executor.execute {
            val ok = runCatching {
                val down = hid.sendReport(host, REPORT_ID, byteArrayOf(buttonMask.toByte(), 0, 0, 0))
                Thread.sleep(35)
                val up = hid.sendReport(host, REPORT_ID, byteArrayOf(0, 0, 0, 0))
                down && up
            }.getOrDefault(false)
            if (!ok) {
                notifyState(runCatching { host.name }.getOrNull() ?: "TV", "TV rejected mouse click — forget & re-pair Bluetooth")
            }
        }
    }

    @SuppressLint("MissingPermission")
    fun close() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P && hasPermission()) {
            runCatching {
                hidDevice?.let { hid ->
                    connectedHost?.let { hid.disconnect(it) }
                    hid.unregisterApp()
                    adapter?.closeProfileProxy(BluetoothProfile.HID_DEVICE, hid)
                }
            }
        }
        hidDevice = null
        connectedHost = null
        appRegistered = false
        executor.shutdownNow()
    }

    companion object {
        private const val REPORT_ID = 1

        // 4-byte HID Mouse Descriptor (Buttons, X, Y, Wheel) with explicit Report ID 1
        private val MOUSE_REPORT_DESCRIPTOR = byteArrayOf(
            0x05.toByte(), 0x01.toByte(), // Usage Page (Generic Desktop)
            0x09.toByte(), 0x02.toByte(), // Usage (Mouse)
            0xA1.toByte(), 0x01.toByte(), // Collection (Application)
            0x85.toByte(), 0x01.toByte(), //   Report ID (1)
            0x09.toByte(), 0x01.toByte(), //   Usage (Pointer)
            0xA1.toByte(), 0x00.toByte(), //   Collection (Physical)
            0x05.toByte(), 0x09.toByte(), //     Usage Page (Buttons)
            0x19.toByte(), 0x01.toByte(), //     Usage Minimum (1)
            0x29.toByte(), 0x03.toByte(), //     Usage Maximum (3)
            0x15.toByte(), 0x00.toByte(), //     Logical Minimum (0)
            0x25.toByte(), 0x01.toByte(), //     Logical Maximum (1)
            0x75.toByte(), 0x01.toByte(), //     Report Size (1)
            0x95.toByte(), 0x03.toByte(), //     Report Count (3)
            0x81.toByte(), 0x02.toByte(), //     Input (Data, Variable, Absolute)
            0x75.toByte(), 0x05.toByte(), //     Report Size (5)
            0x95.toByte(), 0x01.toByte(), //     Report Count (1)
            0x81.toByte(), 0x01.toByte(), //     Input (Constant)
            0x05.toByte(), 0x01.toByte(), //     Usage Page (Generic Desktop)
            0x09.toByte(), 0x30.toByte(), //     Usage (X)
            0x09.toByte(), 0x31.toByte(), //     Usage (Y)
            0x09.toByte(), 0x38.toByte(), //     Usage (Wheel)
            0x15.toByte(), 0x81.toByte(), //     Logical Minimum (-127)
            0x25.toByte(), 0x7F.toByte(), //     Logical Maximum (127)
            0x75.toByte(), 0x08.toByte(), //     Report Size (8)
            0x95.toByte(), 0x03.toByte(), //     Report Count (3)
            0x81.toByte(), 0x06.toByte(), //     Input (Data, Variable, Relative)
            0xC0.toByte(),                //   End Collection
            0xC0.toByte()                 // End Collection
        )
    }
}
