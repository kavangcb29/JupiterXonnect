package dev.jupiter.xonnect.service

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.location.Geocoder
import android.location.Location
import android.location.LocationManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Build
import android.telephony.CellInfo
import android.telephony.SubscriptionManager
import android.telephony.TelephonyManager
import androidx.core.content.ContextCompat
import dev.jupiter.xonnect.state.RideStateStore
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale
import kotlin.math.roundToInt

data class PhoneStatusSnapshot(
    val signalLevel: Int,
    val networkTypeCode: Int,
    val ambientTempC: Int? = null,
)

data class WeatherLocationSnapshot(
    val city: String,
    val tempC: Int,
    val conditionLabel: String,
    val fetchedAtMs: Long,
)

/**
 * Provides real cellular signal strength, network type (`0/3/4/5`), and opt-in
 * Open-Meteo weather / city locality for `0x5B 0x4A`, `0x5B 0x5C`, and `0x5B 0x5D`.
 *
 * Strictly zero network or location access occurs unless the rider enables the opt-in
 * Location & Weather setting.
 */
class PhoneStatusTelemetryProvider(private val context: Context) {

    private val appContext = context.applicationContext

    @Volatile
    private var lastCellSignalLevel: Int = -1
    @Volatile
    private var lastCellSignalAtMs: Long = 0L
    @Volatile
    private var lastCellQueryAtMs: Long = 0L

    @Volatile
    var cachedWeather: WeatherLocationSnapshot? = null
        private set
    @Volatile
    private var lastWeatherAttemptAtMs: Long = 0L

    fun readPhoneStatus(allowAmbientTemp: Boolean): PhoneStatusSnapshot {
        val tm = dataTelephony()
        val signal = readSignalLevel(tm)
        val netCode = readNetworkTypeCode(tm)
        val freshTemp = cachedWeather
            ?.takeIf { allowAmbientTemp && (System.currentTimeMillis() - it.fetchedAtMs) <= WEATHER_MAX_STALE_MS }
            ?.tempC
        return PhoneStatusSnapshot(
            signalLevel = signal,
            networkTypeCode = netCode,
            ambientTempC = freshTemp,
        )
    }

    /**
     * Fetches current city + temperature from Open-Meteo when [optInEnabled] is true and at least
     * coarse location permission is granted (or using user's last GPS/network fix).
     */
    @SuppressLint("MissingPermission")
    suspend fun refreshWeatherIfNeeded(
        optInEnabled: Boolean,
        force: Boolean = false,
    ): WeatherLocationSnapshot? {
        if (!optInEnabled) return null
        val now = System.currentTimeMillis()
        val existing = cachedWeather
        if (!force && existing != null && (now - existing.fetchedAtMs) < WEATHER_REFRESH_MS) {
            return existing
        }
        if (!force && (now - lastWeatherAttemptAtMs) < WEATHER_RETRY_COOLDOWN_MS) {
            return existing
        }
        lastWeatherAttemptAtMs = now

        val hasCoarse = hasPermission(Manifest.permission.ACCESS_COARSE_LOCATION)
        val hasFine = hasPermission(Manifest.permission.ACCESS_FINE_LOCATION)
        if (!hasCoarse && !hasFine) {
            RideStateStore.log("SYS", "Opt-in Weather skipped: grant Coarse Location in Settings")
            return existing
        }

        val loc = readLastLocation()
        if (loc == null) {
            RideStateStore.log("SYS", "Opt-in Weather waiting for device location fix")
            return existing
        }

        val city = resolveCityName(loc.latitude, loc.longitude).ifBlank { "Local" }
        val fetched = runCatching {
            val url = String.format(
                Locale.US,
                "https://api.open-meteo.com/v1/forecast?latitude=%.4f&longitude=%.4f&current_weather=true",
                loc.latitude,
                loc.longitude,
            )
            val conn = (URL(url).openConnection() as HttpURLConnection).apply {
                connectTimeout = 6_000
                readTimeout = 6_000
                setRequestProperty("User-Agent", "JupiterXonnect-Android")
            }
            val body = conn.inputStream.bufferedReader().use { it.readText() }
            conn.disconnect()
            val cw = JSONObject(body).getJSONObject("current_weather")
            val tempC = cw.getDouble("temperature").roundToInt()
            val wCode = cw.getInt("weathercode")
            WeatherLocationSnapshot(
                city = city,
                tempC = tempC,
                conditionLabel = mapWmoWeatherLabel(wCode),
                fetchedAtMs = System.currentTimeMillis(),
            )
        }.onFailure { err ->
            RideStateStore.log("SYS", "Opt-in Weather fetch skipped: ${err.message}")
        }.getOrNull()

        if (fetched != null) {
            cachedWeather = fetched
            RideStateStore.updateWeatherPreview(fetched.city, fetched.tempC, fetched.conditionLabel)
            RideStateStore.log(
                "SYS",
                "Weather ready (0x5C/0x5D): ${fetched.city}, ${fetched.tempC}C ${fetched.conditionLabel}",
            )
            return fetched
        }
        return existing
    }

    @SuppressLint("MissingPermission")
    private fun readLastLocation(): Location? = runCatching {
        val lm = appContext.getSystemService(LocationManager::class.java) ?: return@runCatching null
        val gps = if (hasPermission(Manifest.permission.ACCESS_FINE_LOCATION)) {
            lm.getLastKnownLocation(LocationManager.GPS_PROVIDER)
        } else null
        val net = lm.getLastKnownLocation(LocationManager.NETWORK_PROVIDER)
        val passive = lm.getLastKnownLocation(LocationManager.PASSIVE_PROVIDER)
        listOfNotNull(gps, net, passive).maxByOrNull { it.time }
    }.getOrNull()

    private fun resolveCityName(lat: Double, lon: Double): String = runCatching {
        @Suppress("DEPRECATION")
        val list = Geocoder(appContext, Locale.getDefault()).getFromLocation(lat, lon, 1)
        val addr = list?.firstOrNull()
        addr?.locality
            ?: addr?.subAdminArea
            ?: addr?.adminArea
            ?: ""
    }.getOrDefault("")

    private fun dataTelephony(): TelephonyManager? {
        val base = appContext.getSystemService(TelephonyManager::class.java) ?: return null
        val subId = runCatching { SubscriptionManager.getDefaultDataSubscriptionId() }
            .getOrDefault(SubscriptionManager.INVALID_SUBSCRIPTION_ID)
        return if (subId != SubscriptionManager.INVALID_SUBSCRIPTION_ID) {
            runCatching { base.createForSubscriptionId(subId) }.getOrDefault(base)
        } else {
            base
        }
    }

    @SuppressLint("MissingPermission")
    private fun readSignalLevel(tm: TelephonyManager?): Int {
        if (tm != null) {
            maybeRefreshCellInfo(tm)
            val now = System.currentTimeMillis()
            if (lastCellSignalLevel in 0..4 && (now - lastCellSignalAtMs) <= CELL_STALE_MS) {
                return lastCellSignalLevel
            }
            val strength = runCatching { tm.signalStrength }.getOrNull()
            if (strength != null) {
                val cellMax = runCatching {
                    strength.cellSignalStrengths.maxOfOrNull { it.level }
                }.getOrNull() ?: 0
                return maxOf(strength.level, cellMax).coerceIn(0, 4)
            }
        }
        val cm = appContext.getSystemService(ConnectivityManager::class.java) ?: return 2
        val caps = cm.getNetworkCapabilities(cm.activeNetwork) ?: return 0
        return if (caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)) 4 else 1
    }

    @SuppressLint("MissingPermission")
    private fun maybeRefreshCellInfo(tm: TelephonyManager) {
        val now = System.currentTimeMillis()
        if ((now - lastCellQueryAtMs) < CELL_REFRESH_MS) return
        if (!hasPermission(Manifest.permission.ACCESS_FINE_LOCATION)) return
        lastCellQueryAtMs = now
        runCatching {
            tm.requestCellInfoUpdate(
                Runnable::run,
                object : TelephonyManager.CellInfoCallback() {
                    override fun onCellInfo(cellInfo: MutableList<CellInfo>) {
                        val best = cellInfo.filter { it.isRegistered }
                            .maxOfOrNull { it.cellSignalStrength.level }
                        if (best != null) {
                            lastCellSignalLevel = best.coerceIn(0, 4)
                            lastCellSignalAtMs = System.currentTimeMillis()
                        }
                    }
                },
            )
        }
    }

    @SuppressLint("MissingPermission")
    private fun readNetworkTypeCode(tm: TelephonyManager?): Int {
        val cm = appContext.getSystemService(ConnectivityManager::class.java)
        val caps = cm?.getNetworkCapabilities(cm.activeNetwork)
        val hasWifi = caps?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true
        val hasCellular = caps?.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) == true

        if (tm != null && hasPermission(Manifest.permission.READ_PHONE_STATE)) {
            val rawType = runCatching { tm.dataNetworkType }.getOrDefault(TelephonyManager.NETWORK_TYPE_UNKNOWN)
            val mapped = mapTelephonyNetworkType(rawType)
            if (mapped > 0 && (hasCellular || !hasWifi)) {
                return mapped
            }
        }
        return when {
            hasWifi -> 0
            hasCellular -> 4
            else -> 0
        }
    }

    private fun hasPermission(permission: String): Boolean =
        ContextCompat.checkSelfPermission(appContext, permission) == PackageManager.PERMISSION_GRANTED

    companion object {
        private const val CELL_REFRESH_MS = 30_000L
        private const val CELL_STALE_MS = 90_000L
        private const val WEATHER_REFRESH_MS = 15 * 60_000L
        private const val WEATHER_RETRY_COOLDOWN_MS = 90_000L
        private const val WEATHER_MAX_STALE_MS = 60 * 60_000L

        /**
         * Matches TVS `BluetoothUtil.getNetworkType()` codes verified in `RideLink` & `jupiter-iq`:
         * `0` = None/Wi-Fi, `3` = 3G/HSPA/EDGE, `4` = LTE, `5` = 5G NR.
         */
        fun mapTelephonyNetworkType(telephonyType: Int): Int = when (telephonyType) {
            TelephonyManager.NETWORK_TYPE_EDGE,
            TelephonyManager.NETWORK_TYPE_UMTS,
            TelephonyManager.NETWORK_TYPE_HSDPA,
            TelephonyManager.NETWORK_TYPE_HSPA,
            TelephonyManager.NETWORK_TYPE_HSPAP,
            TelephonyManager.NETWORK_TYPE_GSM -> 3
            TelephonyManager.NETWORK_TYPE_LTE -> 4
            TelephonyManager.NETWORK_TYPE_NR -> 5
            else -> 0
        }

        fun mapWmoWeatherLabel(code: Int): String = when (code) {
            0 -> "Clear"
            in 1..3 -> "Cloudy"
            in 45..48 -> "Fog"
            in 51..67 -> "Rain"
            in 71..77 -> "Snow"
            in 80..82 -> "Showers"
            in 95..99 -> "Storm"
            else -> "Fair"
        }
    }
}
