package dev.wristflow

import android.Manifest
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothHidDevice
import android.bluetooth.BluetoothHidDeviceAppSdpSettings
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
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
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.wear.compose.material3.Button
import androidx.wear.compose.material3.MaterialTheme
import androidx.wear.compose.material3.ColorScheme
import androidx.wear.compose.material3.dynamicColorScheme
import androidx.wear.compose.material3.AppScaffold
import androidx.wear.compose.material3.Text
import java.util.concurrent.Executor
import kotlin.math.abs
import kotlin.math.sqrt

class MainActivity : ComponentActivity(), SensorEventListener {
    private var hid: BluetoothHidDevice? = null
    private var adapter: BluetoothAdapter? = null
    private var connected: BluetoothDevice? = null
    private var hidReady = false
    private var sensorsRunning = false
    private var mode by mutableStateOf("MEDIA")
    private var status by mutableStateOf("Bluetooth HID가 시작되지 않았어요")
    private var hostName by mutableStateOf("연결된 기기 없음")
    private lateinit var sensors: SensorManager
    private var lastMouseAt = 0L
    private var lastScrollAt = 0L
    private var lastGestureAt = 0L
    private var rollArmed = true
    private var yawArmed = true
    private var accelArmed = true
    private var firstFlickAt = 0L

    private val permissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { result ->
        if (result.values.all { it }) startHid()
        else status = "블루투스 권한이 필요해요"
    }

    private val profileListener = object : BluetoothProfile.ServiceListener {
        override fun onServiceConnected(profile: Int, proxy: BluetoothProfile) {
            if (profile != BluetoothProfile.HID_DEVICE) return
            hid = proxy as BluetoothHidDevice
            registerHid()
        }

        override fun onServiceDisconnected(profile: Int) {
            if (profile == BluetoothProfile.HID_DEVICE) {
                hid = null
                hidReady = false
                connected = null
                hostName = "연결된 기기 없음"
                status = "HID 프로필 연결이 끊어졌어요"
            }
        }
    }

    private val hidCallback = object : BluetoothHidDevice.Callback() {
        override fun onAppStatusChanged(pluggedDevice: BluetoothDevice?, registered: Boolean) {
            runOnUiThread {
                hidReady = registered
                status = if (registered) {
                    "HID 준비 완료 · 연결할 기기에서 WristFlow 선택"
                } else {
                    "HID 등록이 해제됐어요"
                }
            }
        }

        override fun onConnectionStateChanged(device: BluetoothDevice, state: Int) {
            runOnUiThread {
                when (state) {
                    BluetoothProfile.STATE_CONNECTED -> {
                        connected = device
                        hostName = safeDeviceName(device)
                        status = "블루투스 연결됨"
                    }
                    BluetoothProfile.STATE_DISCONNECTED -> {
                        if (connected == device) connected = null
                        hostName = "연결된 기기 없음"
                        status = if (hidReady) "연결 대기 중" else "HID 준비 안 됨"
                    }
                    BluetoothProfile.STATE_CONNECTING -> status = "연결 중…"
                }
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        adapter = (getSystemService(Context.BLUETOOTH_SERVICE) as BluetoothManager).adapter
        sensors = getSystemService(Context.SENSOR_SERVICE) as SensorManager
        mode = getPreferences(MODE_PRIVATE).getString("mode", "MEDIA") ?: "MEDIA"

        setContent {
            MaterialTheme(colorScheme = dynamicColorScheme(this) ?: ColorScheme()) {
                AppScaffold {
                    Column(
                        modifier = Modifier.fillMaxSize()
                            .verticalScroll(rememberScrollState())
                            .padding(horizontal = 12.dp, vertical = 8.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text("WristFlow", style = MaterialTheme.typography.titleLarge)
                        Text(status, style = MaterialTheme.typography.bodySmall)
                        Text(hostName, style = MaterialTheme.typography.bodySmall)

                        Button(onClick = { requestAndStart() }, modifier = Modifier.fillMaxWidth(), label = {
                            Text(if (hidReady) "HID 다시 등록" else "블루투스 HID 시작")
                        })
                        Button(
                            onClick = { makeDiscoverable() },
                            modifier = Modifier.fillMaxWidth(),
                            enabled = hidReady,
                            label = { Text("다른 기기에서 검색 가능하게") })

                        Text("제스처 모드", style = MaterialTheme.typography.titleMedium)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(onClick = { changeMode("MEDIA") }, label = {
                                Text(if (mode == "MEDIA") "✓ 미디어" else "미디어")
                            })
                            Button(onClick = { changeMode("MOUSE") }, label = {
                                Text(if (mode == "MOUSE") "✓ 마우스" else "마우스")
                            })
                        }

                        Button(
                            onClick = { sendMouseClick() },
                            modifier = Modifier.fillMaxWidth(),
                            enabled = connected != null,
                            label = { Text("마우스 왼쪽 클릭") }
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(onClick = { tapConsumer(0x00EA) }, enabled = connected != null, label = { Text("볼륨 −") })
                            Button(onClick = { tapConsumer(0x00E9) }, enabled = connected != null, label = { Text("볼륨 +") })
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(onClick = { tapConsumer(0x00B6) }, enabled = connected != null, label = { Text("이전") })
                            Button(onClick = { tapConsumer(0x00B5) }, enabled = connected != null, label = { Text("다음") })
                        }

                        Text(
                            "사용법: 워치에서 HID 시작 → 검색 가능하게 설정 → S25 또는 PC의 블루투스 메뉴에서 WristFlow를 페어링하세요. 제스처를 쓰는 동안 앱을 화면에 열어 두세요.",
                            style = MaterialTheme.typography.bodySmall
                        )
                        Text(
                            "이 워치는 손가락끼리 닿는 동작을 감지할 수 없어서 손목 자이로 센서로 동작을 인식해요.",
                            style = MaterialTheme.typography.bodySmall
                        )
                    }
                }
            }
        }
    }

    private fun changeMode(value: String) {
        mode = value
        getPreferences(MODE_PRIVATE).edit().putString("mode", value).apply()
        lastGestureAt = 0L
        rollArmed = true
        yawArmed = true
    }

    private fun requestAndStart() {
        val required = mutableListOf<String>()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            if (checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED) {
                required += Manifest.permission.BLUETOOTH_CONNECT
            }
            if (checkSelfPermission(Manifest.permission.BLUETOOTH_ADVERTISE) != PackageManager.PERMISSION_GRANTED) {
                required += Manifest.permission.BLUETOOTH_ADVERTISE
            }
        }
        if (required.isNotEmpty()) permissionLauncher.launch(required.toTypedArray()) else startHid()
    }

    private fun startHid() {
        val bluetooth = adapter
        if (bluetooth == null) {
            status = "이 워치에서 블루투스를 사용할 수 없어요"
            return
        }
        if (!bluetooth.isEnabled) {
            status = "워치 블루투스를 먼저 켜 주세요"
            return
        }
        try {
            val requested = bluetooth.getProfileProxy(this, profileListener, BluetoothProfile.HID_DEVICE)
            status = if (requested) "HID 프로필을 요청했어요…" else {
                "이 워치 펌웨어에서 HID_DEVICE 프로필을 제공하지 않아요"
            }
            startSensors()
        } catch (error: SecurityException) {
            status = "블루투스 권한이 거부됐어요"
        } catch (error: Exception) {
            status = "HID를 사용할 수 없어요: ${error.javaClass.simpleName}"
        }
    }

    private fun registerHid() {
        val descriptor = byteArrayOf(
            0x05, 0x01, 0x09, 0x02, 0xA1.toByte(), 0x01, 0x85.toByte(), 0x01,
            0x09, 0x01, 0xA1.toByte(), 0x00, 0x05, 0x09, 0x19, 0x01, 0x29, 0x03,
            0x15, 0x00, 0x25, 0x01, 0x95.toByte(), 0x03, 0x75, 0x01, 0x81.toByte(), 0x02,
            0x95.toByte(), 0x01, 0x75, 0x05, 0x81.toByte(), 0x01,
            0x05, 0x01, 0x09, 0x30, 0x09, 0x31, 0x09, 0x38, 0x15, 0x81.toByte(),
            0x25, 0x7F, 0x75, 0x08, 0x95.toByte(), 0x03, 0x81.toByte(), 0x06,
            0xC0.toByte(), 0xC0.toByte(),
            0x05, 0x0C, 0x09, 0x01, 0xA1.toByte(), 0x01, 0x85.toByte(), 0x02,
            0x15, 0x00, 0x25, 0x01, 0x09, 0xE9.toByte(), 0x09, 0xEA.toByte(),
            0x09, 0xB5.toByte(), 0x09, 0xB6.toByte(), 0x09, 0xCD.toByte(), 0x09, 0xB7.toByte(),
            0x75, 0x01, 0x95.toByte(), 0x06, 0x81.toByte(), 0x02,
            0x75, 0x02, 0x95.toByte(), 0x01, 0x81.toByte(), 0x01, 0xC0.toByte()
        )
        val sdp = BluetoothHidDeviceAppSdpSettings(
            "WristFlow",
            "Wrist gesture mouse and media controller",
            "WristFlow",
            BluetoothHidDevice.SUBCLASS1_COMBO,
            descriptor
        )
        try {
            val accepted = hid?.registerApp(sdp, null, null, Executor { it.run() }, hidCallback) == true
            if (!accepted) status = "HID 등록 요청이 거부됐어요"
        } catch (error: SecurityException) {
            status = "블루투스 연결 권한이 필요해요"
        } catch (error: Exception) {
            status = "HID 등록 실패: ${error.message}"
        }
    }

    private fun makeDiscoverable() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
            checkSelfPermission(Manifest.permission.BLUETOOTH_ADVERTISE) != PackageManager.PERMISSION_GRANTED
        ) {
            status = "블루투스 검색 권한이 필요해요"
            return
        }
        try {
            startActivity(
                Intent(BluetoothAdapter.ACTION_REQUEST_DISCOVERABLE)
                    .putExtra(BluetoothAdapter.EXTRA_DISCOVERABLE_DURATION, 300)
            )
        } catch (error: Exception) {
            status = "이 워치에서는 검색 가능 모드를 열 수 없어요"
        }
    }

    private fun startSensors() {
        if (sensorsRunning) return
        val gyro = sensors.getDefaultSensor(Sensor.TYPE_GYROSCOPE)
        if (gyro == null) {
            status = "자이로스코프 센서를 찾을 수 없어요"
            return
        }
        sensors.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)?.also {
            sensors.registerListener(this, it, SensorManager.SENSOR_DELAY_GAME)
        }
        sensorsRunning = sensors.registerListener(this, gyro, SensorManager.SENSOR_DELAY_GAME)
        if (!sensorsRunning) status = "센서를 시작하지 못했어요"
    }

    override fun onSensorChanged(event: SensorEvent) {
        if (connected == null) return
        val now = System.currentTimeMillis()
        if (event.sensor.type == Sensor.TYPE_ACCELEROMETER) {
            val magnitude = sqrt(
                event.values[0] * event.values[0] +
                    event.values[1] * event.values[1] +
                    event.values[2] * event.values[2]
            )
            if (magnitude < 13.5f) accelArmed = true
            if (accelArmed && magnitude > 16.5f) {
                accelArmed = false
                if (firstFlickAt in (now - 450L)..(now - 100L)) {
                    sendMouseClick()
                    firstFlickAt = 0L
                } else {
                    firstFlickAt = now
                }
            }
            return
        }
        if (event.sensor.type != Sensor.TYPE_GYROSCOPE) return
        val roll = event.values[0]
        val pitch = event.values[1]
        val yaw = event.values[2]

        if (mode == "MOUSE") {
            if (now - lastMouseAt >= 35L) {
                val dx = (yaw * -10f).toInt().coerceIn(-28, 28)
                val dy = (pitch * 10f).toInt().coerceIn(-28, 28)
                if (abs(dx) + abs(dy) > 0) sendMouse(dx, dy, 0)
                lastMouseAt = now
            }
            return
        }

        if (abs(roll) < 0.45f) rollArmed = true
        if (abs(yaw) < 0.65f) yawArmed = true

        if (rollArmed && abs(roll) > 1.35f && now - lastGestureAt > 260L) {
            tapConsumer(if (roll > 0) 0x00E9 else 0x00EA)
            rollArmed = false
            lastGestureAt = now
        } else if (yawArmed && abs(yaw) > 2.0f && now - lastGestureAt > 420L) {
            tapConsumer(if (yaw > 0) 0x00B5 else 0x00B6)
            yawArmed = false
            lastGestureAt = now
        } else if (abs(pitch) > 1.8f && now - lastScrollAt > 300L) {
            sendMouse(0, 0, if (pitch > 0) 1 else -1)
            lastScrollAt = now
        }
    }

    private fun sendMouse(x: Int, y: Int, wheel: Int) {
        val device = connected ?: return
        runCatching {
            hid?.sendReport(device, 1, byteArrayOf(0, x.toByte(), y.toByte(), wheel.toByte()))
        }
    }

    private fun sendMouseClick() {
        val device = connected ?: return
        runCatching {
            hid?.sendReport(device, 1, byteArrayOf(1, 0, 0, 0))
            hid?.sendReport(device, 1, byteArrayOf(0, 0, 0, 0))
        }
    }

    private fun tapConsumer(usage: Int) {
        val device = connected ?: return
        val bit = when (usage) {
            0xE9 -> 0x01
            0xEA -> 0x02
            0xB5 -> 0x04
            0xB6 -> 0x08
            0xCD -> 0x10
            0xB7 -> 0x20
            else -> 0
        }
        runCatching {
            hid?.sendReport(device, 2, byteArrayOf(bit.toByte()))
            hid?.sendReport(device, 2, byteArrayOf(0))
        }
    }

    private fun safeDeviceName(device: BluetoothDevice): String =
        try { device.name ?: "Bluetooth host" } catch (_: SecurityException) { "Bluetooth host" }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit

    override fun onResume() {
        super.onResume()
        if (::sensors.isInitialized) {
            if (hid != null && !hidReady) registerHid()
            if (hidReady) startSensors()
        }
    }

    override fun onPause() {
        if (::sensors.isInitialized) {
            sensors.unregisterListener(this)
            sensorsRunning = false
        }
        super.onPause()
    }

    override fun onDestroy() {
        if (::sensors.isInitialized) sensors.unregisterListener(this)
        connected?.let { device -> runCatching { hid?.disconnect(device) } }
        runCatching { hid?.unregisterApp() }
        hid?.let { proxy -> runCatching { adapter?.closeProfileProxy(BluetoothProfile.HID_DEVICE, proxy) } }
        super.onDestroy()
    }
}
