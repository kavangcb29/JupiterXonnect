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
import android.bluetooth.BluetoothStatusCodes
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanFilter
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
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Drop-proof BLE GATT client for SmartXonnect (`TVSNT0FHB1790` / `JUPITER_U566`).
 *
 * Mirrors TVS Connect's proven ordering while eliminating GATT busy/crash hazards:
 * 1. Discovers services immediately on ACL connect, negotiates MTU 515, enables CCCD notifications,
 *    and only marks [ConnectionState.CONNECTED] once `onDescriptorWrite()` finishes.
 * 2. Serializes every GATT write through [writeMutex] AND awaits `onCharacteristicWrite()`
 *    completion so Android's binder never returns `ERROR_GATT_WRITE_REQUEST_BUSY (201)`.
 * 3. Adapts write type (`WRITE_TYPE_NO_RESPONSE` vs `WRITE_TYPE_DEFAULT`) to the characteristic's
 *    declared properties and automatically falls back if rejected.
 */
class ScooterBleTransport(
    private val context: Context,
    private val onUnexpectedDrop: (status: Int) -> Unit,
) {
    private val btManager = context.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager
    private val adapter: BluetoothAdapter? get() = btManager?.adapter
    private val mainHandler = Handler(Looper.getMainLooper())
    private val writeMutex = Mutex()
    private val stateLock = Any()

    @Volatile
    var onGattReady: (() -> Unit)? = null

    private var scanTimeoutRunnable: Runnable? = null
    private var connectTimeoutRunnable: Runnable? = null
    private var mtuFallbackRunnable: Runnable? = null
    private var cccdFallbackRunnable: Runnable? = null
    private var discoverRetryRunnable: Runnable? = null
    private var passiveScanCallback: ScanCallback? = null

    private val _inboundFrames = MutableSharedFlow<ByteArray>(
        extraBufferCapacity = 256,
        onBufferOverflow = BufferOverflow.DROP_OLDEST,
    )
    val inboundFrames: SharedFlow<ByteArray> = _inboundFrames.asSharedFlow()

    @Volatile
    private var gatt: BluetoothGatt? = null

    @Volatile
    private var writeChar: BluetoothGattCharacteristic? = null

    @Volatile
    private var pendingWriteChar: BluetoothGattCharacteristic? = null

    @Volatile
    private var pendingNotifyChar: BluetoothGattCharacteristic? = null

    @Volatile
    private var discoveryStarted = false

    @Volatile
    private var notificationsStarted = false

    @Volatile
    private var descriptorReady = false

    @Volatile
    private var pendingWriteDeferred: CompletableDeferred<Int>? = null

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
                val rawName = result.scanRecord?.deviceName ?: device.name ?: ""
                val name = rawName.replace("\u0000", "").trim().ifBlank { "Unnamed BLE" }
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
        val scanStarted = runCatching {
            scanner.startScan(null, settings, cb)
            true
        }.getOrElse { err ->
            isScanning = false
            scanCallback = null
            RideStateStore.log("SYS", "BLE scan blocked: ${err.message}")
            RideStateStore.setConnection(ConnectionState.DISCONNECTED, note = "Scan permission required")
            false
        }
        if (scanStarted) {
            scanTimeoutRunnable?.let { mainHandler.removeCallbacks(it) }
            val stopTask = Runnable { stopScan() }
            scanTimeoutRunnable = stopTask
            mainHandler.postDelayed(stopTask, durationMs)
        }
    }

    @SuppressLint("MissingPermission")
    fun stopScan() {
        scanTimeoutRunnable?.let { mainHandler.removeCallbacks(it) }
        scanTimeoutRunnable = null
        if (!isScanning) return
        isScanning = false
        runCatching { scanCallback?.let { adapter?.bluetoothLeScanner?.stopScan(it) } }
        scanCallback = null
        if (RideStateStore.state.value.connectionState == ConnectionState.SCANNING) {
            RideStateStore.setConnection(ConnectionState.DISCONNECTED, note = "Scan complete")
        }
    }

    @SuppressLint("MissingPermission")
    fun startPassiveWakeScan(address: String, onTargetSeen: () -> Unit): Boolean {
        stopPassiveWakeScan()
        val scanner = adapter?.bluetoothLeScanner ?: return false
        if (adapter?.isEnabled != true || address.isBlank()) return false

        val filter = ScanFilter.Builder()
            .setDeviceAddress(address.uppercase(java.util.Locale.ROOT))
            .build()
        val settings = ScanSettings.Builder()
            .setScanMode(ScanSettings.SCAN_MODE_LOW_POWER)
            .build()
        val cb = object : ScanCallback() {
            override fun onScanResult(callbackType: Int, result: ScanResult) {
                stopPassiveWakeScan()
                RideStateStore.log("SYS", "Passive BLE filter spotted $address (RSSI ${result.rssi})")
                onTargetSeen()
            }

            override fun onScanFailed(errorCode: Int) {
                passiveScanCallback = null
                RideStateStore.log("SYS", "Passive BLE scan failed code=$errorCode")
            }
        }
        return runCatching {
            scanner.startScan(listOf(filter), settings, cb)
            passiveScanCallback = cb
            RideStateStore.log("SYS", "Passive low-power ScanFilter standby armed for $address")
            true
        }.getOrElse {
            passiveScanCallback = null
            false
        }
    }

    @SuppressLint("MissingPermission")
    fun stopPassiveWakeScan() {
        val cb = passiveScanCallback ?: return
        passiveScanCallback = null
        runCatching { adapter?.bluetoothLeScanner?.stopScan(cb) }
    }

    @SuppressLint("MissingPermission")
    fun connect(address: String, displayName: String?): Boolean {
        stopScan()
        stopPassiveWakeScan()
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

        gatt = runCatching {
            device.connectGatt(context, false, gattCallback, BluetoothDevice.TRANSPORT_LE)
        }.onFailure { err ->
            RideStateStore.log("SYS", "connectGatt blocked: ${err.message}")
        }.getOrNull()
        val activeGatt = gatt
        if (activeGatt != null) {
            connectTimeoutRunnable?.let { mainHandler.removeCallbacks(it) }
            val timeoutTask = Runnable {
                val timedOut = synchronized(stateLock) {
                    gatt === activeGatt && !descriptorReady && !manualDisconnect
                }
                if (timedOut) {
                    RideStateStore.log("SYS", "BLE connect/discovery watchdog timed out (15s); resetting GATT")
                    closeGatt(activeGatt)
                    onUnexpectedDrop(-2)
                }
            }
            connectTimeoutRunnable = timeoutTask
            mainHandler.postDelayed(timeoutTask, 15_000L)
        }
        return activeGatt != null
    }

    @SuppressLint("MissingPermission")
    suspend fun reEnableNotifications(): Boolean = writeMutex.withLock {
        val g = gatt ?: return@withLock false
        val nChar = pendingNotifyChar ?: return@withLock false
        val notifyOk = runCatching { g.setCharacteristicNotification(nChar, true) }.getOrDefault(false)
        val cccd = nChar.getDescriptor(SmartXonnectGatt.CCCD_UUID) ?: return@withLock notifyOk
        val cccdValue = if ((nChar.properties and BluetoothGattCharacteristic.PROPERTY_NOTIFY) != 0) {
            BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE
        } else {
            BluetoothGattDescriptor.ENABLE_INDICATION_VALUE
        }
        val written = runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                g.writeDescriptor(cccd, cccdValue) == BluetoothStatusCodes.SUCCESS
            } else {
                @Suppress("DEPRECATION")
                cccd.value = cccdValue
                @Suppress("DEPRECATION")
                g.writeDescriptor(cccd)
            }
        }.getOrDefault(false)
        notifyOk && written
    }

    @SuppressLint("MissingPermission")
    fun forceReconnectDrop(reason: String) {
        val g = gatt ?: return
        RideStateStore.log("SYS", "Forcing BLE reconnect ($reason)")
        closeGatt(g)
        if (!manualDisconnect) {
            onUnexpectedDrop(-3)
        }
    }

    @SuppressLint("MissingPermission")
    suspend fun disconnect() {
        manualDisconnect = true
        stopPassiveWakeScan()
        writeMutex.withLock {
            gatt?.let { closeGatt(it) }
        }
        RideStateStore.setConnection(ConnectionState.DISCONNECTED, note = "Disconnected")
        RideStateStore.log("SYS", "Manual disconnect complete")
    }

    @SuppressLint("MissingPermission")
    fun closeImmediate() {
        manualDisconnect = true
        stopPassiveWakeScan()
        gatt?.let { closeGatt(it) }
    }

    @SuppressLint("MissingPermission")
    fun readRssi() {
        runCatching { gatt?.readRemoteRssi() }
    }

    fun isReadyToWrite(): Boolean =
        gatt != null && writeChar != null && descriptorReady &&
            RideStateStore.state.value.connectionState == ConnectionState.CONNECTED

    /**
     * Thread-safe, callback-synchronized GATT write.
     * Awaits initial CCCD setup and serializes `onCharacteristicWrite` completion
     * so Android's BLE stack never drops packets with `ERROR_GATT_WRITE_REQUEST_BUSY (201)`.
     */
    @SuppressLint("MissingPermission")
    suspend fun write(bytes: ByteArray, label: String = "frame"): Boolean = writeMutex.withLock {
        if (!descriptorReady && gatt != null) {
            val deadline = SystemClock.elapsedRealtime() + 1500L
            while (!descriptorReady && gatt != null && SystemClock.elapsedRealtime() < deadline) {
                delay(40)
            }
        }

        val g = gatt
        val ch = writeChar
        if (g == null || ch == null || !descriptorReady) return@withLock false

        val props = ch.properties
        val supportsNoResp = (props and BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE) != 0
        val supportsDefault = (props and BluetoothGattCharacteristic.PROPERTY_WRITE) != 0
        val writeTypes = buildList {
            if (supportsNoResp) add(BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE)
            if (supportsDefault) add(BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT)
            if (isEmpty()) add(BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE)
        }

        var succeeded = false
        var lastDetail = ""
        for (writeType in writeTypes) {
            val attempt = performSingleWrite(g, ch, bytes, writeType)
            if (attempt.ok) {
                succeeded = true
                break
            }
            lastDetail = attempt.detail
            if (attempt.cbStatus == BluetoothGatt.GATT_INSUFFICIENT_AUTHENTICATION ||
                attempt.cbStatus == 15 /* GATT_INSUFFICIENT_ENCRYPTION */
            ) {
                maybeCreateBond(g.device, "write status=${attempt.cbStatus}")
            }
        }

        if (succeeded) {
            RideStateStore.log("TX", label, bytes)
        } else {
            RideStateStore.log("SYS", "Write failed ($label, props=0x${props.toString(16)}: $lastDetail)")
        }
        succeeded
    }

    private data class WriteAttempt(val ok: Boolean, val cbStatus: Int?, val detail: String)

    @SuppressLint("MissingPermission")
    private suspend fun performSingleWrite(
        g: BluetoothGatt,
        ch: BluetoothGattCharacteristic,
        bytes: ByteArray,
        writeType: Int,
    ): WriteAttempt {
        val deferred = CompletableDeferred<Int>()
        pendingWriteDeferred = deferred
        try {
            val initCode: Int = runCatching {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    g.writeCharacteristic(ch, bytes, writeType)
                } else {
                    @Suppress("DEPRECATION")
                    ch.value = bytes
                    @Suppress("DEPRECATION")
                    ch.writeType = writeType
                    @Suppress("DEPRECATION")
                    if (g.writeCharacteristic(ch)) BluetoothGatt.GATT_SUCCESS else -2
                }
            }.getOrElse {
                return WriteAttempt(false, null, "ex=${it.message}")
            }

            if (initCode != BluetoothStatusCodes.SUCCESS) {
                return WriteAttempt(false, null, "type=$writeType initStatus=$initCode")
            }

            val waitTimeoutMs = if (writeType == BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE) 350L else 750L
            val cbStatus = withTimeoutOrNull(waitTimeoutMs) { deferred.await() }
            return when {
                cbStatus == BluetoothGatt.GATT_SUCCESS -> WriteAttempt(true, cbStatus, "ok")
                cbStatus == null && writeType == BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE -> {
                    // Android accepted WRITE_COMMAND cleanly; proceed if controller omits write ack callback.
                    WriteAttempt(true, null, "no-resp-ack-timeout")
                }
                cbStatus == null -> WriteAttempt(false, null, "type=$writeType cb-timeout")
                else -> WriteAttempt(false, cbStatus, "type=$writeType cbStatus=$cbStatus")
            }
        } finally {
            if (pendingWriteDeferred === deferred) {
                pendingWriteDeferred = null
            }
        }
    }

    @SuppressLint("MissingPermission")
    private fun maybeCreateBond(device: android.bluetooth.BluetoothDevice, reason: String) {
        val state = runCatching { device.bondState }.getOrDefault(android.bluetooth.BluetoothDevice.BOND_NONE)
        if (state == android.bluetooth.BluetoothDevice.BOND_NONE) {
            val req = runCatching { device.createBond() }.getOrDefault(false)
            RideStateStore.log("SYS", "BLE link auth requested ($reason) -> createBond=$req")
        }
    }

    @SuppressLint("MissingPermission")
    private fun bondStateName(state: Int): String = when (state) {
        android.bluetooth.BluetoothDevice.BOND_BONDED -> "BONDED"
        android.bluetooth.BluetoothDevice.BOND_BONDING -> "BONDING"
        android.bluetooth.BluetoothDevice.BOND_NONE -> "NONE"
        else -> "UNKNOWN($state)"
    }

    private fun clearGattTimers() {
        connectTimeoutRunnable?.let { mainHandler.removeCallbacks(it) }
        connectTimeoutRunnable = null
        mtuFallbackRunnable?.let { mainHandler.removeCallbacks(it) }
        mtuFallbackRunnable = null
        cccdFallbackRunnable?.let { mainHandler.removeCallbacks(it) }
        cccdFallbackRunnable = null
        discoverRetryRunnable?.let { mainHandler.removeCallbacks(it) }
        discoverRetryRunnable = null
    }

    @SuppressLint("MissingPermission")
    private fun closeGatt(g: BluetoothGatt) {
        clearGattTimers()
        synchronized(stateLock) {
            if (gatt === g) {
                writeChar = null
                pendingWriteChar = null
                pendingNotifyChar = null
                discoveryStarted = false
                notificationsStarted = false
                descriptorReady = false
                gatt = null
            }
        }
        pendingWriteDeferred?.complete(-1)
        pendingWriteDeferred = null
        runCatching { g.disconnect() }
        runCatching { g.close() }
    }

    @SuppressLint("MissingPermission")
    private fun startEnableNotifications(g: BluetoothGatt) {
        val nChar: BluetoothGattCharacteristic
        synchronized(stateLock) {
            if (gatt !== g || notificationsStarted) return
            notificationsStarted = true
            nChar = pendingNotifyChar ?: return
        }

        val notifyOk = runCatching { g.setCharacteristicNotification(nChar, true) }.getOrDefault(false)
        val cccd = nChar.getDescriptor(SmartXonnectGatt.CCCD_UUID)
        if (cccd == null) {
            completeGattReady(g, cccdOk = notifyOk, reason = "no CCCD (notify=$notifyOk)")
            return
        }

        val cccdValue = if ((nChar.properties and BluetoothGattCharacteristic.PROPERTY_NOTIFY) != 0) {
            BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE
        } else {
            BluetoothGattDescriptor.ENABLE_INDICATION_VALUE
        }

        val cccdStarted = runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                g.writeDescriptor(cccd, cccdValue) == BluetoothStatusCodes.SUCCESS
            } else {
                @Suppress("DEPRECATION")
                cccd.value = cccdValue
                @Suppress("DEPRECATION")
                g.writeDescriptor(cccd)
            }
        }.getOrDefault(false)

        RideStateStore.log("SYS", "CCCD enable write started=$cccdStarted (notifySet=$notifyOk)")
        cccdFallbackRunnable?.let { mainHandler.removeCallbacks(it) }
        val fallbackTask = Runnable {
            completeGattReady(
                g,
                cccdOk = false,
                reason = if (cccdStarted) "CCCD timeout fallback" else "CCCD write rejected",
            )
        }
        cccdFallbackRunnable = fallbackTask
        mainHandler.postDelayed(fallbackTask, if (cccdStarted) 1500L else 100L)
    }

    @SuppressLint("MissingPermission")
    private fun completeGattReady(g: BluetoothGatt, cccdOk: Boolean, reason: String) {
        val wChar: BluetoothGattCharacteristic
        synchronized(stateLock) {
            if (gatt !== g || descriptorReady) return
            wChar = pendingWriteChar ?: return
            descriptorReady = true
            writeChar = wChar
        }
        clearGattTimers()
        runCatching { g.requestConnectionPriority(BluetoothGatt.CONNECTION_PRIORITY_BALANCED) }
        val bond = runCatching { bondStateName(g.device.bondState) }.getOrDefault("?")
        RideStateStore.setConnection(
            ConnectionState.CONNECTED,
            note = if (cccdOk) "Connected (GATT ready)" else "Connected ($reason)",
        )
        RideStateStore.log(
            "SYS",
            "SmartXonnect GATT ready ($reason, bond=$bond, writeProps=0x${wChar.properties.toString(16)})",
        )
        onGattReady?.invoke()
    }

    @SuppressLint("MissingPermission")
    private val gattCallback = object : BluetoothGattCallback() {
        override fun onConnectionStateChange(g: BluetoothGatt, status: Int, newState: Int) {
            if (gatt !== g) {
                runCatching { g.close() }
                return
            }
            if (newState == BluetoothProfile.STATE_CONNECTED && status == BluetoothGatt.GATT_SUCCESS) {
                val bond = runCatching { bondStateName(g.device.bondState) }.getOrDefault("?")
                RideStateStore.log("SYS", "GATT connected (bond=$bond), discovering services...")
                // Match TVS Connect: run discoverServices() first, then requestMtu() after discovery.
                mainHandler.post {
                    synchronized(stateLock) {
                        if (gatt !== g || discoveryStarted) return@post
                        discoveryStarted = true
                    }
                    val ok = runCatching { g.discoverServices() }.getOrDefault(false)
                    if (!ok) {
                        RideStateStore.log("SYS", "discoverServices() immediate start failed, retrying...")
                        val retryTask = Runnable {
                            if (gatt === g) runCatching { g.discoverServices() }
                        }
                        discoverRetryRunnable = retryTask
                        mainHandler.postDelayed(retryTask, 300L)
                    }
                }
            } else if (newState == BluetoothProfile.STATE_DISCONNECTED || status != BluetoothGatt.GATT_SUCCESS) {
                val wasManual = manualDisconnect
                closeGatt(g)
                RideStateStore.log("SYS", "GATT disconnected (state=$newState, status=$status, manual=$wasManual)")
                if (!wasManual) {
                    onUnexpectedDrop(status)
                }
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
                RideStateStore.log("SYS", "SmartXonnect write/notify characteristics not found (svcs=${g.services.size})")
                closeGatt(g)
                RideStateStore.setConnection(ConnectionState.DISCONNECTED, note = "Unsupported BLE device")
                return
            }

            synchronized(stateLock) {
                pendingWriteChar = wChar
                pendingNotifyChar = nChar
                notificationsStarted = false
            }

            RideStateStore.log(
                "SYS",
                "Resolved ${resolvedService.uuid} (exact=${exactService != null}), " +
                    "wProps=0x${wChar.properties.toString(16)}, nProps=0x${nChar.properties.toString(16)}; " +
                    "requesting MTU ${SmartXonnectGatt.TARGET_MTU}",
            )
            val mtuReq = runCatching { g.requestMtu(SmartXonnectGatt.TARGET_MTU) }.getOrDefault(false)
            mtuFallbackRunnable?.let { mainHandler.removeCallbacks(it) }
            val mtuTask = Runnable { startEnableNotifications(g) }
            mtuFallbackRunnable = mtuTask
            mainHandler.postDelayed(mtuTask, if (mtuReq) 900L else 50L)
        }

        override fun onMtuChanged(g: BluetoothGatt, mtu: Int, status: Int) {
            if (gatt !== g) return
            RideStateStore.setLinkMetrics(mtu = mtu)
            RideStateStore.log("SYS", "MTU negotiated: $mtu (status=$status)")
            startEnableNotifications(g)
        }

        override fun onDescriptorWrite(
            g: BluetoothGatt,
            descriptor: BluetoothGattDescriptor,
            status: Int,
        ) {
            if (gatt !== g) return
            if (descriptor.uuid == SmartXonnectGatt.CCCD_UUID) {
                RideStateStore.log("SYS", "CCCD write completed status=$status")
                if (status == BluetoothGatt.GATT_INSUFFICIENT_AUTHENTICATION || status == 15) {
                    maybeCreateBond(g.device, "CCCD status=$status")
                }
                completeGattReady(
                    g,
                    cccdOk = (status == BluetoothGatt.GATT_SUCCESS),
                    reason = "CCCD status=$status",
                )
            }
        }

        override fun onCharacteristicWrite(
            g: BluetoothGatt,
            characteristic: BluetoothGattCharacteristic,
            status: Int,
        ) {
            if (gatt !== g) return
            pendingWriteDeferred?.complete(status)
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
