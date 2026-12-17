package dev.jupiter.xonnect.ble

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.bluetooth.le.ScanFilter
import android.companion.AssociationInfo
import android.companion.AssociationRequest
import android.companion.BluetoothLeDeviceFilter
import android.companion.CompanionDeviceManager
import android.companion.CompanionDeviceService
import android.content.Context
import android.content.IntentSender
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.ComponentActivity
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import dev.jupiter.xonnect.service.RideForegroundService
import dev.jupiter.xonnect.state.PrefsStore
import dev.jupiter.xonnect.state.RideStateStore
import java.util.Locale

/**
 * Hardware-backed Android 12+ (`minSdk = 31`) Companion Device presence bridge.
 *
 * When the associated Jupiter 125 cluster wakes on ignition ON, Android binds this service and
 * triggers [RideForegroundService.ACTION_RESUME_LAST] without holding a `PARTIAL_WAKE_LOCK`
 * or polling GATT overnight.
 */
class ScooterPresenceService : CompanionDeviceService() {

    @Suppress("OVERRIDE_DEPRECATION")
    override fun onDeviceAppeared(address: String) {
        handleAppeared(address)
    }

    override fun onDeviceAppeared(associationInfo: AssociationInfo) {
        val mac = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            associationInfo.deviceMacAddress?.toString()
        } else {
            null
        }
        handleAppeared(mac)
    }

    @Suppress("OVERRIDE_DEPRECATION")
    override fun onDeviceDisappeared(address: String) {
        RideStateStore.log("SYS", "Companion presence out of range ($address)")
    }

    override fun onDeviceDisappeared(associationInfo: AssociationInfo) {
        val mac = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            associationInfo.deviceMacAddress?.toString()
        } else {
            null
        }
        RideStateStore.log("SYS", "Companion presence out of range (${mac ?: "device"})")
    }

    private fun handleAppeared(rawAddress: String?) {
        val address = rawAddress?.trim().orEmpty()
        if (address.isBlank()) return

        val now = System.currentTimeMillis()
        synchronized(CompanionWakeDedup) {
            if (address.equals(CompanionWakeDedup.lastAddress, ignoreCase = true) &&
                (now - CompanionWakeDedup.lastAtMs) < 3_000L
            ) {
                return
            }
            CompanionWakeDedup.lastAddress = address
            CompanionWakeDedup.lastAtMs = now
        }

        val prefs = PrefsStore.load(this)
        if (!prefs.autoReconnect || RideStateStore.isManualDisconnectSuppressed()) {
            RideStateStore.log("SYS", "Companion appeared ($address), suppressed by autoReconnect/manual Disconnect")
            return
        }
        if (!prefs.savedAddress.equals(address, ignoreCase = true)) {
            RideStateStore.log("SYS", "Companion appeared for non-selected device ($address); ignored")
            return
        }
        val hasConnect = ContextCompat.checkSelfPermission(
            this,
            Manifest.permission.BLUETOOTH_CONNECT,
        ) == PackageManager.PERMISSION_GRANTED
        if (!hasConnect) {
            RideStateStore.log("SYS", "Companion appeared ($address) but BLUETOOTH_CONNECT is missing")
            return
        }

        RideStateStore.log("SYS", "Companion hardware wake -> resuming $address")
        RideForegroundService.sendAction(this, RideForegroundService.ACTION_RESUME_LAST)
    }

    private object CompanionWakeDedup {
        var lastAddress: String = ""
        var lastAtMs: Long = 0L
    }
}

object ScooterCompanionSupport {
    fun isHardwareSupported(context: Context): Boolean =
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
            context.packageManager.hasSystemFeature(PackageManager.FEATURE_COMPANION_DEVICE_SETUP)

    @SuppressLint("MissingPermission")
    fun isAssociated(context: Context, address: String?): Boolean {
        if (!isHardwareSupported(context) || address.isNullOrBlank()) return false
        val cdm = context.getSystemService(CompanionDeviceManager::class.java) ?: return false
        return runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                cdm.myAssociations.any { it.deviceMacAddress?.toString().equals(address, ignoreCase = true) }
            } else {
                @Suppress("DEPRECATION")
                cdm.associations.any { it.equals(address, ignoreCase = true) }
            }
        }.getOrDefault(false)
    }

    @SuppressLint("MissingPermission")
    fun startObserving(context: Context, address: String?): Boolean {
        if (!isHardwareSupported(context) || address.isNullOrBlank()) return false
        if (!isAssociated(context, address)) return false
        val cdm = context.getSystemService(CompanionDeviceManager::class.java) ?: return false
        return runCatching {
            cdm.startObservingDevicePresence(address.uppercase(Locale.ROOT))
            true
        }.onSuccess {
            RideStateStore.log("SYS", "Companion presence wake-up active for $address")
        }.onFailure { err ->
            RideStateStore.log("SYS", "Companion startObserving failed: ${err.message}")
        }.getOrDefault(false)
    }

    @SuppressLint("MissingPermission")
    fun stopObserving(context: Context, address: String?) {
        if (!isHardwareSupported(context) || address.isNullOrBlank()) return
        val cdm = context.getSystemService(CompanionDeviceManager::class.java) ?: return
        runCatching { cdm.stopObservingDevicePresence(address.uppercase(Locale.ROOT)) }
    }
}

/**
 * Activity-scoped launcher helper for associating a SmartXonnect scooter with [CompanionDeviceManager].
 * Must be constructed before the Activity enters `STARTED`.
 */
class ScooterCompanionHelper(private val activity: ComponentActivity) {

    private var pendingAddress: String? = null
    private var onSettled: ((Boolean) -> Unit)? = null

    private val launcher = activity.registerForActivityResult(
        ActivityResultContracts.StartIntentSenderForResult(),
    ) { result ->
        val address = pendingAddress
        val cb = onSettled
        pendingAddress = null
        onSettled = null
        val ok = result.resultCode == Activity.RESULT_OK && !address.isNullOrBlank()
        if (ok && address != null) {
            ScooterCompanionSupport.startObserving(activity, address)
        }
        RideStateStore.refreshSystemReadiness(
            context = activity,
            notificationAccessEnabled = RideStateStore.state.value.notificationAccessEnabled,
        )
        cb?.invoke(ok)
    }

    @SuppressLint("MissingPermission")
    fun associateIfNeeded(
        address: String,
        forcePrompt: Boolean = false,
        onComplete: (Boolean) -> Unit = {},
    ) {
        if (address.isBlank() || !ScooterCompanionSupport.isHardwareSupported(activity)) {
            onComplete(false)
            return
        }
        val cdm = activity.getSystemService(CompanionDeviceManager::class.java)
        if (cdm == null) {
            onComplete(false)
            return
        }
        if (ScooterCompanionSupport.isAssociated(activity, address)) {
            val started = ScooterCompanionSupport.startObserving(activity, address)
            onComplete(started)
            return
        }
        if (!forcePrompt && PrefsStore.wasCompanionAsked(activity, address)) {
            onComplete(false)
            return
        }
        PrefsStore.markCompanionAsked(activity, address, asked = true)

        val filter = BluetoothLeDeviceFilter.Builder()
            .setScanFilter(ScanFilter.Builder().setDeviceAddress(address.uppercase(Locale.ROOT)).build())
            .build()
        val request = AssociationRequest.Builder()
            .addDeviceFilter(filter)
            .setSingleDevice(true)
            .build()

        pendingAddress = address
        onSettled = onComplete
        val callback = object : CompanionDeviceManager.Callback() {
            override fun onAssociationPending(intentSender: IntentSender) {
                runCatching { launcher.launch(IntentSenderRequest.Builder(intentSender).build()) }
                    .onFailure { finishWithFailure("Association prompt launch failed: ${it.message}") }
            }

            @Suppress("DEPRECATION")
            override fun onDeviceFound(intentSender: IntentSender) {
                runCatching { launcher.launch(IntentSenderRequest.Builder(intentSender).build()) }
                    .onFailure { finishWithFailure("Association prompt launch failed: ${it.message}") }
            }

            override fun onFailure(error: CharSequence?) {
                finishWithFailure("Companion association declined/failed: $error")
            }

            private fun finishWithFailure(msg: String) {
                pendingAddress = null
                val cb = onSettled
                onSettled = null
                RideStateStore.log("SYS", msg)
                cb?.invoke(false)
            }
        }

        runCatching {
            cdm.associate(request, callback, null)
        }.onFailure { err ->
            pendingAddress = null
            onSettled = null
            PrefsStore.markCompanionAsked(activity, address, asked = false)
            RideStateStore.log("SYS", "Companion associate() refused: ${err.message}")
            onComplete(false)
        }
    }
}
