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
import kotlin.math.atan2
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
    private val gravity = FloatArray(3)
    private var gravityInitialized = false
    private var neutralRoll = 0f
    private var neutralPitch = 0f
    private var calibrated = false
    private var lastAirMouseAt = 0L
    private var scrollCandidateAt = 0L
    private var scrollActive = false
    private var scrollAnchorRoll = 0f
    private var lastScrollGestureAt = 0L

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
                                Text(if (mode == "MOUSE") "✓ 에어마우스" else "에어마우스")
                            })
                        }
                        Button(
                            onClick = { calibrateAirMouse() },
                            modifier = Modifier.fillMaxWidth(),
                            enabled = mode == "MOUSE",
                            label = { Text("정면 위치 보정") }
                        )
                        Text(
                            if (mode == "MOUSE") {
                                if (scrollActive) "스크롤 모드 · 손목을 좌우로 돌려 스크롤" else
                                    "에어마우스 · 손목을 안쪽으로 굽혀 유지하면 스크롤 모드"
                            } else "미디어 모드 · 손목 제스처로 미디어 제어",
                            style = MaterialTheme.typography.bodySmall
                        )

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
                            "주먹 쥠과 엄지·검지 핀치는 기본 가속도계·자이로만으로 직접 감지할 수 없어요. 대신 손목을 안쪽으로 굽혀 유지하면 스크롤 모드가 켜지고, 손목을 좌우로 돌려 쇼츠를 스크롤해요.",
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
        scrollActive = false
        scrollCandidateAt = 0L
        calibrated = false
    }

    private fun calibrateAirMouse() {
        if (!gravityInitialized) {
            status = "센서 값을 기다리는 중이에요"
            return
        }
        neutralRoll = Math.toDegrees(atan2(gravity[1].toDouble(), gravity[2].toDouble())).toFloat()
        neutralPitch = Math.toDegrees(
            atan2(
                (-gravity[0]).toDouble(),
                sqrt((gravity[1] * gravity[1] + gravity[2] * gravity[2]).toDouble())
            )
        ).toFloat()
        calibrated = true
        scrollActive = false
        scrollCandidateAt = 0L
        status = "에어마우스 정면 위치를 보정했어요"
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

            val alpha = if (gravityInitialized) 0.82f else 0f
            for (i in 0..2) gravity[i] = alpha * gravity[i] + (1f - alpha) * event.values[i]
            gravityInitialized = true
            if (mode == "MOUSE") {
                val roll = Math.toDegrees(atan2(gravity[1].toDouble(), gravity[2].toDouble())).toFloat()
                val pitch = Math.toDegrees(
                    atan2(
                        (-gravity[0]).toDouble(),
                        sqrt((gravity[1] * gravity[1] + gravity[2] * gravity[2]).toDouble())
                    )
                ).toFloat()
                handleAirMouse(roll, pitch, now)
            }
            return
        }
        if (event.sensor.type != Sensor.TYPE_GYROSCOPE) return
        val rollRate = event.values[0]
        val pitchRate = event.values[1]
        val yawRate = event.values[2]
        if (mode == "MOUSE") return

        if (abs(rollRate) < 0.45f) rollArmed = true
        if (abs(yawRate) < 0.65f) yawArmed = true

        if (rollArmed && abs(rollRate) > 1.35f && now - lastGestureAt > 260L) {
            tapConsumer(if (rollRate > 0) 0x00E9 else 0x00EA)
            rollArmed = false
            lastGestureAt = now
        } else if (yawArmed && abs(yawRate) > 2.0f && now - lastGestureAt > 420L) {
            tapConsumer(if (yawRate > 0) 0x00B5 else 0x00B6)
            yawArmed = false
            lastGestureAt = now
        } else if (abs(pitchRate) > 1.8f && now - lastScrollAt > 300L) {
            sendMouse(0, 0, if (pitchRate > 0) 1 else -1)
            lastScrollAt = now
        }
    }

    private fun handleAirMouse(roll: Float, pitch: Float, now: Long) {
        if (!calibrated) {
            neutralRoll = roll
            neutralPitch = pitch
            calibrated = true
            status = "에어마우스 준비 완료 · 정면 위치를 보정할 수 있어요"
        }
        val pitchDelta = pitch - neutralPitch
        val rollDelta = normalizeAngle(roll - neutralRoll)

        // Wrist-flex posture is an explicit fallback for watches without finger-contact sensors.
        if (abs(pitchDelta) > 27f) {
            if (scrollCandidateAt == 0L) scrollCandidateAt = now
            if (!scrollActive && now - scrollCandidateAt >= 350L) {
                scrollActive = true
                scrollAnchorRoll = roll
                lastScrollGestureAt = now
                status = "스크롤 모드 · 손목을 좌우로 돌리세요"
            }
        } else if (abs(pitchDelta) < 13f) {
            scrollCandidateAt = 0L
            if (scrollActive) {
                scrollActive = false
                status = "에어마우스 모드"
            }
        }

        if (scrollActive) {
            val twist = normalizeAngle(roll - scrollAnchorRoll)
            if (abs(twist) >= 18f && now - lastScrollGestureAt >= 180L) {
                // HID wheel: positive/negative pulses move the page in opposite directions.
                sendMouse(0, 0, if (twist > 0f) 1 else -1)
                scrollAnchorRoll = roll
                lastScrollGestureAt = now
            }
            return
        }

        if (now - lastAirMouseAt >= 35L) {
            val dx = tiltVelocity(rollDelta)
            val dy = tiltVelocity(pitchDelta) * -1
            if (abs(dx) + abs(dy) > 0) sendMouse(dx, dy, 0)
            lastAirMouseAt = now
        }
    }

    private fun tiltVelocity(delta: Float): Int {
        val deadZone = 3.5f
        val adjusted = abs(delta) - deadZone
        if (adjusted <= 0f) return 0
        val speed = (adjusted * 0.75f).toInt().coerceIn(1, 18)
        return if (delta > 0f) speed else -speed
    }

    private fun normalizeAngle(value: Float): Float {
        var angle = value
        while (angle > 180f) angle -= 360f
        while (angle < -180f) angle += 360f
        return angle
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
