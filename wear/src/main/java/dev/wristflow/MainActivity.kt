package dev.wristflow

import android.Manifest
import android.bluetooth.*
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.wear.compose.material3.*
import java.util.concurrent.Executor
import kotlin.math.abs

class MainActivity : ComponentActivity(), SensorEventListener {
    private var hid: BluetoothHidDevice? = null
    private var adapter: BluetoothAdapter? = null
    private var connected: BluetoothDevice? = null
    private var hidReady = false
    private var mode by mutableStateOf("MEDIA")
    private var status by mutableStateOf("Bluetooth HID not started")
    private var hostName by mutableStateOf("No host connected")
    private lateinit var sensors: SensorManager
    private var lastAction = 0L
    private var lastMouseAt = 0L

    private val permissionLauncher = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { startHid() }

    private val profileListener = object : BluetoothProfile.ServiceListener {
        override fun onServiceConnected(profile: Int, proxy: BluetoothProfile) {
            if (profile == BluetoothProfile.HID_DEVICE) {
                hid = proxy as BluetoothHidDevice
                registerHid()
            }
        }
        override fun onServiceDisconnected(profile: Int) {
            if (profile == BluetoothProfile.HID_DEVICE) {
                hid = null; hidReady = false; status = "HID profile disconnected"
            }
        }
    }

    private val callback = object : BluetoothHidDevice.Callback() {
        override fun onAppStatusChanged(pluggedDevice: BluetoothDevice?, registered: Boolean) {
            runOnUiThread {
                hidReady = registered
                status = if (registered) "HID ready — pair from target Bluetooth settings" else "HID registration stopped"
            }
        }
        override fun onConnectionStateChanged(device: BluetoothDevice, state: Int) {
            runOnUiThread {
                if (state == BluetoothProfile.STATE_CONNECTED) {
                    connected = device
                    hostName = runCatching { device.name ?: "Connected host" }.getOrDefault("Connected host")
                    status = "Connected"
                } else if (state == BluetoothProfile.STATE_DISCONNECTED) {
                    if (connected == device) connected = null
                    hostName = "No host connected"
                    status = "HID ready — connect a host"
                }
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        adapter = (getSystemService(Context.BLUETOOTH_SERVICE) as BluetoothManager).adapter
        sensors = getSystemService(Context.SENSOR_SERVICE) as SensorManager
        setContent {
            MaterialTheme {
                Scaffold(timeText = { TimeText() }) {
                    Column(
                        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 12.dp, vertical = 8.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text("WristFlow", style = MaterialTheme.typography.titleLarge)
                        Text(status, style = MaterialTheme.typography.bodySmall)
                        Text(hostName, style = MaterialTheme.typography.bodySmall)
                        Button(onClick = { requestAndStart() }, modifier = Modifier.fillMaxWidth()) { Text("Start Bluetooth HID") }
                        Button(onClick = { makeDiscoverable() }, modifier = Modifier.fillMaxWidth(), enabled = hidReady) { Text("Make watch discoverable") }
                        Text("Control mode")
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            Button(onClick = { mode = "MEDIA" }) { Text(if (mode == "MEDIA") "✓ Media" else "Media") }
                            Button(onClick = { mode = "MOUSE" }) { Text(if (mode == "MOUSE") "✓ Mouse" else "Mouse") }
                        }
                        Button(onClick = { sendMouseClick() }, modifier = Modifier.fillMaxWidth(), enabled = connected != null) { Text("Left click") }
                        Button(onClick = { tapConsumer(0x00E9) }, modifier = Modifier.fillMaxWidth(), enabled = connected != null) { Text("Volume +") }
                        Button(onClick = { tapConsumer(0x00EA) }, modifier = Modifier.fillMaxWidth(), enabled = connected != null) { Text("Volume −") }
                        Text("Pair WristFlow in the target device Bluetooth settings.", style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
        }
    }

    private fun requestAndStart() {
        val needed = mutableListOf<String>()
        if (Build.VERSION.SDK_INT >= 31) {
            if (checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED) needed += Manifest.permission.BLUETOOTH_CONNECT
            if (checkSelfPermission(Manifest.permission.BLUETOOTH_ADVERTISE) != PackageManager.PERMISSION_GRANTED) needed += Manifest.permission.BLUETOOTH_ADVERTISE
        }
        if (needed.isNotEmpty()) permissionLauncher.launch(needed.toTypedArray()) else startHid()
    }

    private fun startHid() {
        val a = adapter
        if (a == null || !a.isEnabled) { status = "Turn Bluetooth on first"; return }
        try {
            val accepted = a.getProfileProxy(this, profileListener, BluetoothProfile.HID_DEVICE)
            status = if (accepted) "Requesting HID profile…" else "HID_DEVICE profile unavailable on this firmware"
        } catch (e: Exception) {
            status = "HID unsupported: ${e.javaClass.simpleName}"
        }
        startSensors()
    }

    private fun registerHid() {
        val descriptor = byteArrayOf(
            0x05,0x01,0x09,0x02,0xA1.toByte(),0x01,0x85.toByte(),0x01,
            0x09,0x01,0xA1.toByte(),0x00,0x05,0x09,0x19,0x01,0x29,0x03,0x15,0x00,0x25,0x01,0x95.toByte(),0x03,0x75,0x01,0x81.toByte(),0x02,
            0x95.toByte(),0x01,0x75,0x05,0x81.toByte(),0x01,0x05,0x01,0x09,0x30,0x09,0x31,0x09,0x38,0x15,0x81.toByte(),0x25,0x7F,0x75,0x08,0x95.toByte(),0x03,0x81.toByte(),0x06,0xC0.toByte(),0xC0.toByte(),
            0x05,0x0C,0x09,0x01,0xA1.toByte(),0x01,0x85.toByte(),0x02,0x15,0x00,0x25,0x01,0x09,0xE9.toByte(),0x09,0xEA.toByte(),0x09,0xB5.toByte(),0x09,0xB6.toByte(),0x09,0xCD.toByte(),0x09,0xB7.toByte(),0x75,0x01,0x95.toByte(),0x06,0x81.toByte(),0x02,0x75,0x02,0x95.toByte(),0x01,0x81.toByte(),0x01,0xC0.toByte()
        )
        val sdp = BluetoothHidDeviceAppSdpSettings("WristFlow", "Wrist gesture mouse and media controller", "WristFlow", BluetoothHidDevice.SUBCLASS1_COMBO, descriptor)
        try { hid?.registerApp(sdp, null, null, Executor { it.run() }, callback) }
        catch (e: Exception) { status = "HID registration failed: ${e.message}" }
    }

    private fun makeDiscoverable() {
        if (Build.VERSION.SDK_INT >= 31 && checkSelfPermission(Manifest.permission.BLUETOOTH_ADVERTISE) != PackageManager.PERMISSION_GRANTED) {
            status = "Bluetooth advertise permission required"; return
        }
        startActivity(Intent(BluetoothAdapter.ACTION_REQUEST_DISCOVERABLE).putExtra(BluetoothAdapter.EXTRA_DISCOVERABLE_DURATION, 300))
    }

    private fun startSensors() {
        sensors.getDefaultSensor(Sensor.TYPE_GYROSCOPE)?.also { sensors.registerListener(this, it, SensorManager.SENSOR_DELAY_GAME) }
    }

    override fun onSensorChanged(event: SensorEvent) {
        if (connected == null || event.sensor.type != Sensor.TYPE_GYROSCOPE) return
        val now = System.currentTimeMillis()
        val roll = event.values[0]
        val pitch = event.values[1]
        val yaw = event.values[2]
        if (mode == "MOUSE") {
            if (now - lastMouseAt > 40) {
                sendMouse((-yaw * 7f).toInt().coerceIn(-25,25), (pitch * 7f).toInt().coerceIn(-25,25), 0)
                lastMouseAt = now
            }
        } else {
            if (abs(roll) > 1.1f && now - lastAction > 280) {
                tapConsumer(if (roll > 0) 0x00E9 else 0x00EA); lastAction = now
            } else if (abs(pitch) > 1.7f && now - lastAction > 350) {
                sendMouse(0,0,if (pitch > 0) 1 else -1); lastAction = now
            } else if (abs(yaw) > 2.0f && now - lastAction > 500) {
                tapConsumer(if (yaw > 0) 0x00B5 else 0x00B6); lastAction = now
            }
        }
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit
    private fun sendMouse(x: Int, y: Int, wheel: Int) {
        val d = connected ?: return
        runCatching { hid?.sendReport(d, 1, byteArrayOf(0, x.toByte(), y.toByte(), wheel.toByte())) }
    }
    private fun sendMouseClick() {
        val d = connected ?: return
        runCatching {
            hid?.sendReport(d, 1, byteArrayOf(1,0,0,0))
            hid?.sendReport(d, 1, byteArrayOf(0,0,0,0))
        }
    }
    private fun tapConsumer(usage: Int) {
        val d = connected ?: return
        val bits = when (usage) { 0xE9 -> 0x01; 0xEA -> 0x02; 0xB5 -> 0x04; 0xB6 -> 0x08; 0xCD -> 0x10; 0xB7 -> 0x20; else -> 0 }
        runCatching {
            hid?.sendReport(d, 2, byteArrayOf(bits.toByte()))
            hid?.sendReport(d, 2, byteArrayOf(0))
        }
    }

    override fun onResume() { super.onResume(); if (::sensors.isInitialized) startSensors() }
    override fun onPause() { super.onPause(); if (::sensors.isInitialized) sensors.unregisterListener(this) }
    override fun onDestroy() {
        sensors.unregisterListener(this)
        connected?.let { runCatching { hid?.disconnect(it) } }
        runCatching { hid?.unregisterApp() }
        adapter?.closeProfileProxy(BluetoothProfile.HID_DEVICE, hid)
        super.onDestroy()
    }
}
