package dev.jupiter.xonnect.ble

import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.Context
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import dev.jupiter.xonnect.protocol.SmartXonnectGatt
import dev.jupiter.xonnect.state.ConnectionState
import dev.jupiter.xonnect.state.RideStateStore
import dev.jupiter.xonnect.state.ScannedScooter
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Drop-proof BLE GATT client for SmartXonnect (`TVSNT0FHB1790` / `JUPITER_U566`).
 *
 * Fixes three known issues from TVS Connect:
 * 1. Serializes every GATT write through a single coroutine [Mutex] (avoids status-133 crashes).
 * 2. Waits for MTU 515 negotiation (with bounded fallback) before calling discoverServices().
 * 3. Always releases `BluetoothGatt.close()` cleanly on disconnect so reconnect never locks up.
 */
class ScooterBleTransport(
    private val context: Context,
    private val onUnexpectedDrop: (status: Int) -> Unit,
) {
    private val btManager = context.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager
    private val adapter: BluetoothAdapter? get() = btManager?.adapter
    private val mainHandler = Handler(Looper.getMainLooper())
    private val writeMutex = Mutex()

    private val _inboundFrames = MutableSharedFlow<ByteArray>(extraBufferCapacity = 256)
    val inboundFrames: SharedFlow<ByteArray> = _inboundFrames.asSharedFlow()

    @Volatile
    private var gatt: BluetoothGatt? = null

    @Volatile
    private var writeChar: BluetoothGattCharacteristic? = null

    @Volatile
    private var discoveryStarted = false

    @Volatile
    private var manualDisconnect = false

    @Volatile
    private var isScanning = false

    private var scanCallback: ScanCallback? = null

    fun isBluetoothReady(): Boolean = adapter?.isEnabled == true

    @SuppressLint("MissingPermission")
    fun startScan(durationMs: Long = 12_000L) {
        val scanner = adapter?.bluetoothLeScanner ?: run {
            RideStateStore.log("SYS", "Bluetooth scanner unavailable (adapter off?)")
            return
        }
        if (isScanning) return

        RideStateStore.clearScanResults()
        RideStateStore.setConnection(ConnectionState.SCANNING, note = "Scanning unfiltered BLE...")
        isScanning = true

        val cb = object : ScanCallback() {
            override fun onScanResult(callbackType: Int, result: ScanResult) {
                val device = result.device ?: return
                val name = result.scanRecord?.deviceName ?: device.name ?: "Unnamed BLE"
                val uuids = result.scanRecord?.serviceUuids?.map { it.uuid }.orEmpty()
                val score = SmartXonnectGatt.matchScore(name, uuids)
                if (score > 0 || name != "Unnamed BLE") {
                    RideStateStore.addOrUpdateScanResult(
                        ScannedScooter(
                            name = name,
                            address = device.address,
                            rssi = result.rssi,
                            matchScore = score,
                            hasServiceUuid = uuids.any { it == SmartXonnectGatt.SERVICE_UUID },
                        )
                    )
                }
            }

            override fun onScanFailed(errorCode: Int) {
                isScanning = false
                RideStateStore.log("SYS", "BLE scan failed code=$errorCode")
                RideStateStore.setConnection(ConnectionState.DISCONNECTED, note = "Scan error ($errorCode)")
            }
        }
        scanCallback = cb
        val settings = ScanSettings.Builder()
            .setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY)
            .build()
        scanner.startScan(null, settings, cb)
        mainHandler.postDelayed({ stopScan() }, durationMs)
    }

    @SuppressLint("MissingPermission")
    fun stopScan() {
        if (!isScanning) return
        isScanning = false
        runCatching { scanCallback?.let { adapter?.bluetoothLeScanner?.stopScan(it) } }
        scanCallback = null
        if (RideStateStore.state.value.connectionState == ConnectionState.SCANNING) {
            RideStateStore.setConnection(ConnectionState.DISCONNECTED, note = "Scan complete")
        }
    }

    @SuppressLint("MissingPermission")
    fun connect(address: String, displayName: String?): Boolean {
        stopScan()
        val a = adapter ?: return false
        if (!a.isEnabled) return false

        // Ensure no stale client handle blocks reconnect.
        gatt?.let { closeGatt(it) }

        val device = runCatching { a.getRemoteDevice(address) }.getOrNull() ?: return false
        manualDisconnect = false
        discoveryStarted = false
        writeChar = null

        val label = displayName?.takeIf { it.isNotBlank() } ?: device.name ?: address
        RideStateStore.setConnection(ConnectionState.CONNECTING, name = label, address = address, note = "Connecting to $label...")
        RideStateStore.log("SYS", "connectGatt($address, TRANSPORT_LE)")

        gatt = device.connectGatt(context, false, gattCallback, BluetoothDevice.TRANSPORT_LE)
        return gatt != null
    }

    @SuppressLint("MissingPermission")
    suspend fun disconnect() {
        manualDisconnect = true
        writeMutex.withLock {
            gatt?.let { closeGatt(it) }
        }
        RideStateStore.setConnection(ConnectionState.DISCONNECTED, note = "Disconnected")
        RideStateStore.log("SYS", "Manual disconnect complete")
    }

    @SuppressLint("MissingPermission")
    fun readRssi() {
        runCatching { gatt?.readRemoteRssi() }
    }

    fun isReadyToWrite(): Boolean =
        gatt != null && writeChar != null && RideStateStore.state.value.connectionState == ConnectionState.CONNECTED

    @SuppressLint("MissingPermission")
    suspend fun write(bytes: ByteArray, label: String = "frame"): Boolean = writeMutex.withLock {
        val g = gatt
        val ch = writeChar
        if (g == null || ch == null) return@withLock false

        // Wait briefly if CONNECTED was just published while service discovery finishes.
        if (RideStateStore.state.value.connectionState != ConnectionState.CONNECTED) {
            val deadline = SystemClock.elapsedRealtime() + 1500L
            while (writeChar == null && gatt != null && SystemClock.elapsedRealtime() < deadline) {
                delay(40)
            }
        }

        val ok = runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                g.writeCharacteristic(
                    ch,
                    bytes,
                    BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE,
                ) == BluetoothGatt.GATT_SUCCESS
            } else {
                @Suppress("DEPRECATION")
                ch.value = bytes
                @Suppress("DEPRECATION")
                ch.writeType = BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE
                @Suppress("DEPRECATION")
                g.writeCharacteristic(ch)
            }
        }.getOrElse {
            RideStateStore.log("SYS", "GATT write exception: ${it.message}")
            false
        }

        if (ok) {
            RideStateStore.log("TX", label, bytes)
        } else {
            RideStateStore.log("SYS", "Write failed ($label)")
        }
        ok
    }

    @SuppressLint("MissingPermission")
    private fun closeGatt(g: BluetoothGatt) {
        mainHandler.removeCallbacksAndMessages(null)
        if (gatt === g) {
            writeChar = null
            gatt = null
            discoveryStarted = false
        }
        runCatching { g.disconnect() }
        runCatching { g.close() }
    }

    @SuppressLint("MissingPermission")
    private val gattCallback = object : BluetoothGattCallback() {
        override fun onConnectionStateChange(g: BluetoothGatt, status: Int, newState: Int) {
            if (gatt !== g) {
                runCatching { g.close() }
                return
            }
            if (newState == BluetoothProfile.STATE_CONNECTED && status == BluetoothGatt.GATT_SUCCESS) {
                RideStateStore.log("SYS", "GATT connected, requesting MTU ${SmartXonnectGatt.TARGET_MTU}")
                val mtuReq = runCatching { g.requestMtu(SmartXonnectGatt.TARGET_MTU) }.getOrDefault(false)
                // Fallback if OEM BLE stack drops onMtuChanged
                mainHandler.postDelayed({
                    if (!discoveryStarted && gatt === g) {
                        discoveryStarted = true
                        g.discoverServices()
                    }
                }, if (mtuReq) 1500L else 150L)
            } else if (newState == BluetoothProfile.STATE_DISCONNECTED) {
                val wasManual = manualDisconnect
                closeGatt(g)
                RideStateStore.log("SYS", "GATT disconnected (status=$status, manual=$wasManual)")
                if (!wasManual) {
                    onUnexpectedDrop(status)
                }
            }
        }

        override fun onMtuChanged(g: BluetoothGatt, mtu: Int, status: Int) {
            if (gatt !== g) return
            RideStateStore.setLinkMetrics(mtu = mtu)
            RideStateStore.log("SYS", "MTU negotiated: $mtu (status=$status)")
            if (!discoveryStarted) {
                discoveryStarted = true
                g.discoverServices()
            }
        }

        override fun onServicesDiscovered(g: BluetoothGatt, status: Int) {
            if (gatt !== g) return
            if (status != BluetoothGatt.GATT_SUCCESS) {
                RideStateStore.log("SYS", "Service discovery failed status=$status")
                closeGatt(g)
                onUnexpectedDrop(status)
                return
            }

            // Primary match: exact SmartXonnect UUID; fallback: any service exposing both 5352 & 5354 chars.
            val exactService = g.getService(SmartXonnectGatt.SERVICE_UUID)
            val resolvedService = exactService ?: g.services.firstOrNull { svc ->
                svc.getCharacteristic(SmartXonnectGatt.WRITE_CHAR_UUID) != null &&
                    svc.getCharacteristic(SmartXonnectGatt.NOTIFY_CHAR_UUID) != null
            }

            val wChar = resolvedService?.getCharacteristic(SmartXonnectGatt.WRITE_CHAR_UUID)
            val nChar = resolvedService?.getCharacteristic(SmartXonnectGatt.NOTIFY_CHAR_UUID)

            if (wChar == null || nChar == null) {
                RideStateStore.log("SYS", "SmartXonnect write/notify characteristics not found!")
                closeGatt(g)
                RideStateStore.setConnection(ConnectionState.DISCONNECTED, note = "Unsupported BLE device")
                return
            }

            writeChar = wChar
            val notifyOk = g.setCharacteristicNotification(nChar, true)
            val cccd = nChar.getDescriptor(SmartXonnectGatt.CCCD_UUID)
            if (cccd != null) {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    g.writeDescriptor(cccd, BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE)
                } else {
                    @Suppress("DEPRECATION")
                    cccd.value = BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE
                    @Suppress("DEPRECATION")
                    g.writeDescriptor(cccd)
                }
            }
            RideStateStore.setConnection(ConnectionState.CONNECTED, note = "Connected (GATT ready)")
            RideStateStore.log("SYS", "SmartXonnect GATT ready (notify=$notifyOk)")
        }

        override fun onCharacteristicChanged(
            g: BluetoothGatt,
            characteristic: BluetoothGattCharacteristic,
            value: ByteArray,
        ) {
            if (gatt !== g) return
            _inboundFrames.tryEmit(value)
        }

        @Deprecated("Deprecated in API 33")
        @Suppress("DEPRECATION")
        override fun onCharacteristicChanged(
            g: BluetoothGatt,
            characteristic: BluetoothGattCharacteristic,
        ) {
            if (gatt !== g) return
            characteristic.value?.let { _inboundFrames.tryEmit(it) }
        }

        override fun onReadRemoteRssi(g: BluetoothGatt, rssi: Int, status: Int) {
            if (status == BluetoothGatt.GATT_SUCCESS) {
                RideStateStore.setLinkMetrics(rssi = rssi)
            }
        }
    }
}
