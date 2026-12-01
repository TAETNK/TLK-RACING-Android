package com.tlk.racing.hardware

import android.annotation.SuppressLint
import android.app.PendingIntent
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothSocket
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbManager
import com.hoho.android.usbserial.driver.UsbSerialPort
import com.hoho.android.usbserial.driver.UsbSerialProber
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.io.InputStream
import java.io.OutputStream
import java.util.UUID

enum class ConnectionType { NONE, USB, BLUETOOTH }

data class ConnectionState(
    val isConnected: Boolean = false,
    val type: ConnectionType = ConnectionType.NONE,
    val deviceName: String = "ยังไม่ได้ต่อรถ",
    val statusMessage: String = "เสียบสาย USB หรือเชื่อมต่อ Bluetooth แล้วบิดกุญแจ ON",
    val isUsbAttached: Boolean = false,
    val recoveryResponse: String? = null
)

class ConnectionManager(private val context: Context) {

    private val usbManager = context.getSystemService(Context.USB_SERVICE) as UsbManager
    private val bluetoothManager = context.getSystemService(Context.BLUETOOTH_SERVICE) as BluetoothManager
    private val bluetoothAdapter: BluetoothAdapter? = bluetoothManager.adapter

    private val _state = MutableStateFlow(ConnectionState())
    val state: StateFlow<ConnectionState> = _state

    private val _telemetry = MutableStateFlow(EcuTelemetryData())
    val telemetry: StateFlow<EcuTelemetryData> = _telemetry

    private var usbPort: UsbSerialPort? = null
    private var btSocket: BluetoothSocket? = null
    private var btOutput: OutputStream? = null
    private var pollingJob: Job? = null
    private val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())

    companion object {
        private const val ACTION_USB_PERMISSION = "com.tlk.racing.USB_PERMISSION"
        private val SPP_UUID: UUID = UUID.fromString("00001101-0000-1000-8000-00805F9B34FB")
    }

    private val usbReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            when (intent.action) {
                UsbManager.ACTION_USB_DEVICE_ATTACHED -> {
                    disconnectBluetoothInternal()
                    scanAndConnectUsb()
                }
                UsbManager.ACTION_USB_DEVICE_DETACHED -> {
                    disconnectUsbInternal()
                    _state.value = ConnectionState(
                        isConnected = false,
                        type = ConnectionType.NONE,
                        deviceName = "ถอดสาย USB แล้ว",
                        statusMessage = "ถอด USB แล้ว • สามารถเชื่อมต่อ Bluetooth ได้ทันที",
                        isUsbAttached = false
                    )
                    _telemetry.value = EcuTelemetryData()
                }
                ACTION_USB_PERMISSION -> {
                    val device: UsbDevice? = intent.getParcelableExtra(UsbManager.EXTRA_DEVICE)
                    if (intent.getBooleanExtra(UsbManager.EXTRA_PERMISSION_GRANTED, false) && device != null) {
                        openUsbDevice(device)
                    } else {
                        _state.value = _state.value.copy(
                            isConnected = false,
                            statusMessage = "ไม่ได้รับสิทธิ์เข้าถึงพอร์ต USB"
                        )
                    }
                }
            }
        }
    }

    fun register() {
        val filter = IntentFilter().apply {
            addAction(UsbManager.ACTION_USB_DEVICE_ATTACHED)
            addAction(UsbManager.ACTION_USB_DEVICE_DETACHED)
            addAction(ACTION_USB_PERMISSION)
        }
        context.registerReceiver(usbReceiver, filter, Context.RECEIVER_NOT_EXPORTED)
        scanAndConnectUsb()
    }

    fun unregister() {
        try {
            context.unregisterReceiver(usbReceiver)
        } catch (_: Exception) {}
        disconnectAll()
    }

    fun scanAndConnectUsb() {
        val drivers = UsbSerialProber.getDefaultProber().findAllDrivers(usbManager)
        if (drivers.isEmpty()) {
            _state.value = _state.value.copy(isUsbAttached = false)
            return
        }

        val driver = drivers[0]
        val device = driver.device
        _state.value = _state.value.copy(isUsbAttached = true)

        if (!usbManager.hasPermission(device)) {
            val pendingIntent = PendingIntent.getBroadcast(
                context,
                0,
                Intent(ACTION_USB_PERMISSION),
                PendingIntent.FLAG_IMMUTABLE
            )
            usbManager.requestPermission(device, pendingIntent)
        } else {
            openUsbDevice(device)
        }
    }

    private fun openUsbDevice(device: UsbDevice) {
        val driver = UsbSerialProber.getDefaultProber().findAllDrivers(usbManager)
            .firstOrNull { it.device.deviceId == device.deviceId } ?: return
        val connection = usbManager.openDevice(driver.device) ?: return

        try {
            val port = driver.ports[0]
            port.open(connection)
            port.setParameters(115200, 8, UsbSerialPort.STOPBITS_1, UsbSerialPort.PARITY_NONE)
            usbPort = port

            val label = device.productName ?: "USB Serial (${device.deviceName})"
            _state.value = ConnectionState(
                isConnected = true,
                type = ConnectionType.USB,
                deviceName = label,
                statusMessage = "เชื่อมต่อแล้ว (USB) • อ่านค่าจริงจากกล่อง",
                isUsbAttached = true
            )
            startPollingUsb(port)
        } catch (e: Exception) {
            _state.value = ConnectionState(
                isConnected = false,
                type = ConnectionType.NONE,
                deviceName = "เชื่อมต่อ USB ไม่สำเร็จ",
                statusMessage = e.message ?: "เปิดพอร์ต USB ล้มเหลว",
                isUsbAttached = true
            )
        }
    }

    @SuppressLint("MissingPermission")
    fun getPairedBluetoothDevices(): List<BluetoothDevice> {
        if (_state.value.isUsbAttached) return emptyList()
        return bluetoothAdapter?.bondedDevices?.toList() ?: emptyList()
    }

    @SuppressLint("MissingPermission")
    fun connectBluetooth(device: BluetoothDevice) {
        if (_state.value.isUsbAttached) {
            _state.value = _state.value.copy(
                statusMessage = "กำลังเสียบสาย USB อยู่ • ถอดสาย USB ก่อนเพื่อใช้ Bluetooth"
            )
            return
        }

        scope.launch {
            try {
                disconnectBluetoothInternal()
                bluetoothAdapter?.cancelDiscovery()
                val socket = device.createRfcommSocketToServiceRecord(SPP_UUID)
                socket.connect()
                btSocket = socket
                btOutput = socket.outputStream

                _state.value = ConnectionState(
                    isConnected = true,
                    type = ConnectionType.BLUETOOTH,
                    deviceName = device.name ?: device.address,
                    statusMessage = "เชื่อมต่อแล้ว (Bluetooth) • อ่านค่าจริงจากกล่อง",
                    isUsbAttached = false
                )
                startPollingBluetooth(socket.inputStream, socket.outputStream)
            } catch (e: Exception) {
                _state.value = ConnectionState(
                    isConnected = false,
                    type = ConnectionType.NONE,
                    deviceName = "เชื่อมต่อ Bluetooth ไม่สำเร็จ",
                    statusMessage = "ตรวจสอบบอร์ดและสวิตช์กุญแจ ON แล้วลองอีกครั้ง",
                    isUsbAttached = false
                )
            }
        }
    }

    fun sendRawCommand(command: ByteArray, onResponse: ((ByteArray) -> Unit)? = null) {
        scope.launch {
            try {
                val port = usbPort
                val out = btOutput
                if (port != null && port.isOpen) {
                    port.write(command, 200)
                    if (onResponse != null) {
                        val buf = ByteArray(128)
                        val len = port.read(buf, 300)
                        if (len > 0) onResponse(buf.copyOf(len))
                    }
                } else if (out != null && btSocket?.isConnected == true) {
                    out.write(command)
                    out.flush()
                    if (onResponse != null) {
                        val input = btSocket?.inputStream
                        delay(150)
                        if (input != null && input.available() > 0) {
                            val buf = ByteArray(128)
                            val len = input.read(buf)
                            if (len > 0) onResponse(buf.copyOf(len))
                        }
                    }
                }
            } catch (_: Exception) {}
        }
    }

    fun scanDtcCodes() {
        sendRawCommand(EcuCommands.READ_DTC) { resp ->
            val codes = EcuProtocolParser.parseDtcPacket(resp)
            _telemetry.value = _telemetry.value.copy(dtcCodes = codes)
        }
    }

    fun clearDtcCodes() {
        sendRawCommand(EcuCommands.CLEAR_DTC) {
            _telemetry.value = _telemetry.value.copy(dtcCodes = emptyList())
        }
    }

    fun sendRecoveryPing() {
        if (!_state.value.isConnected) {
            _state.value = _state.value.copy(recoveryResponse = "ยังไม่ได้ต่อกล่อง • เชื่อมต่อ USB หรือ Bluetooth ก่อน")
            return
        }
        sendRawCommand(EcuCommands.RECOVERY_PING) { resp ->
            val hex = resp.joinToString(" ") { String.format("%02X", it.toInt() and 0xFF) }
            _state.value = _state.value.copy(recoveryResponse = "กล่องตอบสนอง Bootloader: $hex")
        }
    }

    private fun startPollingUsb(port: UsbSerialPort) {
        pollingJob?.cancel()
        pollingJob = scope.launch {
            val buffer = ByteArray(128)
            while (isActive && port.isOpen) {
                try {
                    port.write(EcuCommands.READ_LIVE_DATA, 150)
                    val len = port.read(buffer, 150)
                    if (len > 0) {
                        val parsed = EcuProtocolParser.parseLivePacket(buffer.copyOf(len))
                        if (parsed != null) {
                            _telemetry.value = _telemetry.value.copy(
                                ecuModel = parsed.ecuModel,
                                rpm = parsed.rpm,
                                speedKmh = parsed.speedKmh,
                                tpsPercent = parsed.tpsPercent,
                                injectorMs = parsed.injectorMs,
                                ignitionDeg = parsed.ignitionDeg,
                                coolantTempC = parsed.coolantTempC,
                                batteryVolt = parsed.batteryVolt,
                                fuelCutActive = parsed.fuelCutActive
                            )
                        }
                    }
                    delay(60)
                } catch (_: Exception) {
                    disconnectUsbInternal()
                    break
                }
            }
        }
    }

    private fun startPollingBluetooth(input: InputStream, output: OutputStream) {
        pollingJob?.cancel()
        pollingJob = scope.launch {
            val buffer = ByteArray(128)
            while (isActive && btSocket?.isConnected == true) {
                try {
                    output.write(EcuCommands.READ_LIVE_DATA)
                    output.flush()
                    delay(60)
                    if (input.available() > 0) {
                        val len = input.read(buffer)
                        if (len > 0) {
                            val parsed = EcuProtocolParser.parseLivePacket(buffer.copyOf(len))
                            if (parsed != null) {
                                _telemetry.value = _telemetry.value.copy(
                                    ecuModel = parsed.ecuModel,
                                    rpm = parsed.rpm,
                                    speedKmh = parsed.speedKmh,
                                    tpsPercent = parsed.tpsPercent,
                                    injectorMs = parsed.injectorMs,
                                    ignitionDeg = parsed.ignitionDeg,
                                    coolantTempC = parsed.coolantTempC,
                                    batteryVolt = parsed.batteryVolt,
                                    fuelCutActive = parsed.fuelCutActive
                                )
                            }
                        }
                    }
                } catch (_: Exception) {
                    disconnectBluetoothInternal()
                    break
                }
            }
        }
    }

    private fun disconnectUsbInternal() {
        pollingJob?.cancel()
        try { usbPort?.close() } catch (_: Exception) {}
        usbPort = null
    }

    private fun disconnectBluetoothInternal() {
        pollingJob?.cancel()
        try { btOutput?.close() } catch (_: Exception) {}
        try { btSocket?.close() } catch (_: Exception) {}
        btOutput = null
        btSocket = null
    }

    fun disconnectAll() {
        disconnectUsbInternal()
        disconnectBluetoothInternal()
        _state.value = ConnectionState(
            isConnected = false,
            type = ConnectionType.NONE,
            deviceName = "ยังไม่ได้ต่อรถ",
            statusMessage = "ตัดการเชื่อมต่อแล้ว",
            isUsbAttached = false
        )
    }
}
