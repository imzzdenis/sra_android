package com.nazomusic.sra

import android.bluetooth.BluetoothDevice
import android.content.Context
import android.content.pm.PackageManager
import android.media.midi.MidiDevice
import android.media.midi.MidiDeviceInfo
import android.media.midi.MidiInputPort
import android.media.midi.MidiManager
import android.media.midi.MidiOutputPort
import android.media.midi.MidiReceiver
import android.os.Handler
import android.os.Looper

class UsbMidiHandler(
    private val context: Context,
    private val onStatusChanged: (String) -> Unit
) {
    private var midiManager: MidiManager? = null
    private data class OpenEntry(
        val name: String,
        val device: MidiDevice,
        val ports: List<MidiOutputPort>,
        val inPort: MidiInputPort?
    )
    private val openPorts = mutableMapOf<Int, OpenEntry>()
    @Volatile
    private var ctrlDeviceName: String? = null
    @Volatile
    private var outputDeviceName: String? = null
    private val outBuf = ThreadLocal.withInitial { ByteArray(3) }
    private val handler = Handler(Looper.getMainLooper())

    private val deviceCallback = object : MidiManager.DeviceCallback() {
        override fun onDeviceAdded(device: MidiDeviceInfo) {
            tryOpenDevice(device)
        }

        override fun onDeviceRemoved(device: MidiDeviceInfo) {
            closeDevice(device.id)
        }
    }

    fun start() {
        if (!context.packageManager.hasSystemFeature(PackageManager.FEATURE_MIDI)) {
            onStatusChanged(context.getString(R.string.midi_unsupported))
            return
        }
        val mgr = context.getSystemService(Context.MIDI_SERVICE) as? MidiManager ?: run {
            onStatusChanged(context.getString(R.string.midi_no_service))
            return
        }
        midiManager = mgr
        mgr.registerDeviceCallback(deviceCallback, handler)
        @Suppress("DEPRECATION")
        mgr.devices.forEach { tryOpenDevice(it) }
        updateLabel()
    }

    fun stop() {
        midiManager?.unregisterDeviceCallback(deviceCallback)
        openPorts.keys.toList().forEach { closeDevice(it) }
        midiManager = null
    }

    fun setCtrlDeviceName(name: String?) {
        ctrlDeviceName = name?.takeIf { it.isNotEmpty() }
    }

    fun setOutputDeviceName(name: String?) {
        outputDeviceName = name?.takeIf { it.isNotEmpty() }
        SraEngine.nativeSetMidiOutEnabled(outputDeviceName != null)
    }

    fun getConnectedDeviceNames(): List<String> {
        return openPorts.values.filter { it.ports.isNotEmpty() }.map { it.name }.distinct()
    }

    fun getConnectedOutputDeviceNames(): List<String> {
        return openPorts.values.filter { it.inPort != null }.map { it.name }.distinct()
    }

    fun sendPackedMidi(packed: Int) {
        val target = outputDeviceName ?: return
        val len = (packed ushr 24) and 0x03
        if (len !in 1..3) return
        val port = openPorts.values.firstOrNull { it.name == target && it.inPort != null }?.inPort ?: return
        val buf = outBuf.get() ?: return
        buf[0] = (packed and 0xFF).toByte()
        if (len >= 2) buf[1] = ((packed ushr 8) and 0xFF).toByte()
        if (len >= 3) buf[2] = ((packed ushr 16) and 0xFF).toByte()
        runCatching { port.send(buf, 0, len) }
    }

    fun openBluetoothDevice(btDevice: BluetoothDevice, onResult: (Boolean) -> Unit) {
        val mgr = midiManager ?: run {
            onResult(false)
            return
        }
        mgr.openBluetoothDevice(btDevice, { device ->
            val ok = openDevicePorts(device)
            onResult(ok)
        }, handler)
    }

    private fun tryOpenDevice(info: MidiDeviceInfo) {
        if ((info.outputPortCount <= 0 && info.inputPortCount <= 0) || openPorts.containsKey(info.id)) return
        val mgr = midiManager ?: return
        mgr.openDevice(info, { device ->
            openDevicePorts(device)
        }, handler)
    }

    private fun resolveDeviceName(info: MidiDeviceInfo): String {
        val props = info.properties
        val name = props.getString(MidiDeviceInfo.PROPERTY_NAME)
        if (!name.isNullOrBlank()) return name
        val product = props.getString(MidiDeviceInfo.PROPERTY_PRODUCT)
        if (!product.isNullOrBlank()) return product
        return "MIDI #${info.id}"
    }

    private fun openDevicePorts(device: MidiDevice?): Boolean {
        if (device == null) return false
        val info = device.info ?: run {
            device.close()
            return false
        }
        if (openPorts.containsKey(info.id)) {
            device.close()
            return true
        }
        val devName = resolveDeviceName(info)
        val ports = mutableListOf<MidiOutputPort>()
        for (i in 0 until info.outputPortCount) {
            val port = device.openOutputPort(i)
            if (port != null) {
                port.connect(MidiStreamReceiver(devName))
                ports.add(port)
            }
        }
        val inPort = if (info.inputPortCount > 0) device.openInputPort(0) else null
        return if (ports.isNotEmpty() || inPort != null) {
            openPorts[info.id] = OpenEntry(devName, device, ports, inPort)
            updateLabel()
            true
        } else {
            device.close()
            false
        }
    }

    private fun closeDevice(deviceId: Int) {
        val entry = openPorts.remove(deviceId) ?: return
        entry.ports.forEach { runCatching { it.close() } }
        entry.inPort?.let { runCatching { it.close() } }
        runCatching { entry.device.close() }
        updateLabel()
    }

    private fun updateLabel() {
        val count = openPorts.size
        onStatusChanged(
            if (count > 0) context.getString(R.string.midi_connected, count)
            else context.getString(R.string.midi_disconnected)
        )
    }

    private inner class MidiStreamReceiver(private val deviceName: String) : MidiReceiver() {
        private var runningStatus = 0
        private val dataBuf = IntArray(2)
        private var dataIndex = 0
        private var expectedBytes = 0

        override fun onSend(msg: ByteArray, offset: Int, count: Int, timestamp: Long) {
            for (i in offset until offset + count) {
                val b = msg[i].toInt() and 0xFF
                if (b >= 0xF8) {
                    // System Real-Time messages can appear anywhere without affecting running status
                    continue
                }
                if ((b and 0x80) != 0) {
                    if (b >= 0xF0) {
                        runningStatus = 0
                        expectedBytes = 0
                        dataIndex = 0
                    } else {
                        runningStatus = b
                        dataIndex = 0
                        val type = b and 0xF0
                        expectedBytes = if (type == 0xC0 || type == 0xD0) 1 else 2
                    }
                } else if (runningStatus != 0 && expectedBytes > 0) {
                    dataBuf[dataIndex++] = b
                    if (dataIndex >= expectedBytes) {
                        val d1 = dataBuf[0]
                        val d2 = if (expectedBytes >= 2) dataBuf[1] else 0
                        if (deviceName == ctrlDeviceName) {
                            SraEngine.nativeMidiCtrlIn(runningStatus, d1, d2)
                        } else {
                            SraEngine.nativeMidiIn(runningStatus, d1, d2)
                        }
                        dataIndex = 0
                    }
                }
            }
        }
    }
}
