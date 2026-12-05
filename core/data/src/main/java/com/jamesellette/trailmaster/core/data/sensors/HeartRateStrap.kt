/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.core.data.sensors

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanFilter
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.ParcelUuid
import android.os.SystemClock
import androidx.core.content.ContextCompat
import com.jamesellette.trailmaster.core.data.BuildConfig
import com.jamesellette.trailmaster.core.model.HeartRateMeasurement
import com.jamesellette.trailmaster.core.model.PairedSensor
import dagger.hilt.android.qualifiers.ApplicationContext
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.flowOf

/** A heart-rate strap found while scanning. */
data class FoundSensor(val address: String, val name: String, val rssi: Int)

/** The paired strap's connection, for the screens. */
sealed interface StrapState {
    /** No strap paired, or nothing wants it now (not recording, not on the pairing screen). */
    data object Off : StrapState

    data class Connecting(val sensor: PairedSensor) : StrapState

    data class Connected(
        val sensor: PairedSensor,
        /** The latest reading; null until the first arrives. */
        val bpm: Int? = null,
        /** False while the strap says it isn't touching skin (wet the electrodes). */
        val skinContact: Boolean? = null,
        /** Battery percent, where the strap reports it. */
        val battery: Int? = null,
    ) : StrapState

    /** Lost (out of range, switched off): Android reconnects by itself when it's back. */
    data class Lost(val sensor: PairedSensor) : StrapState
}

/** One reading, timed on the phone's clock. */
data class HeartRateReading(val bpm: Int, val atMillis: Long)

/**
 * Bluetooth LE heart-rate straps and arm bands (Session 19B): anything with the standard Heart Rate
 * Service (0x180D), which is nearly all of them (Polar, Garmin HRM, Wahoo TICKR, COROS, Coospo...).
 *
 * The strap is connected while something holds it ([hold]): the recording, or the pairing screen
 * showing a live reading. Readings arrive about once a second as notifications. If the strap drops
 * out, Android's auto-connect brings it back when it's in range again.
 */
@Singleton
class HeartRateStrap @Inject constructor(@ApplicationContext private val context: Context) {
    private val _state = MutableStateFlow<StrapState>(StrapState.Off)
    val state: StateFlow<StrapState> = _state.asStateFlow()

    private val _readings = MutableSharedFlow<HeartRateReading>(extraBufferCapacity = 16)
    val readings: SharedFlow<HeartRateReading> = _readings.asSharedFlow()

    private val holders = HashSet<String>()
    private var sensor: PairedSensor? = null
    private var gatt: BluetoothGatt? = null

    private val bluetooth get() = context.getSystemService(BluetoothManager::class.java)?.adapter

    /** Whether the phone has Bluetooth LE at all. */
    val supported: Boolean get() = context.packageManager.hasSystemFeature(PackageManager.FEATURE_BLUETOOTH_LE)

    /** Whether Bluetooth is switched on. */
    val enabled: Boolean get() = runCatching { bluetooth?.isEnabled == true }.getOrDefault(false)

    /** Android 12+: "Nearby devices". Older: location, which the app asks for anyway to record. */
    fun hasPermission(): Boolean = PERMISSIONS.all { ContextCompat.checkSelfPermission(context, it) == PackageManager.PERMISSION_GRANTED }

    /** Straps nearby, strongest first, while collected. Empty without Bluetooth or the permission. */
    @SuppressLint("MissingPermission")
    fun scan(): Flow<List<FoundSensor>> {
        if (BuildConfig.DEBUG && debugFound.value.isNotEmpty()) return debugFound
        val scanner = runCatching { bluetooth?.bluetoothLeScanner }.getOrNull()
        if (scanner == null || !hasPermission() || !enabled) return flowOf(emptyList())
        return callbackFlow {
            val found = LinkedHashMap<String, FoundSensor>()
            val callback = object : ScanCallback() {
                override fun onScanResult(callbackType: Int, result: ScanResult) {
                    val name = result.scanRecord?.deviceName ?: runCatching { result.device.name }.getOrNull() ?: result.device.address
                    found[result.device.address] = FoundSensor(result.device.address, name, result.rssi)
                    trySend(found.values.sortedByDescending { it.rssi })
                }
            }
            val filter = ScanFilter.Builder().setServiceUuid(ParcelUuid(HEART_RATE_SERVICE)).build()
            val settings = ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY).build()
            trySend(emptyList())
            runCatching { scanner.startScan(listOf(filter), settings, callback) }
            awaitClose { runCatching { scanner.stopScan(callback) } }
        }
    }

    /**
     * Keeps [paired] connected until every holder has let go. [holder] names who's asking ("recording",
     * "pairing") so two holders don't release each other.
     */
    @Synchronized
    fun hold(holder: String, paired: PairedSensor) {
        holders += holder
        if (sensor == paired && gatt != null) return
        if (sensor != paired) closeGatt()
        sensor = paired
        connect(paired)
    }

    @Synchronized
    fun release(holder: String) {
        holders -= holder
        if (holders.isEmpty()) {
            closeGatt()
            sensor = null
            _state.value = StrapState.Off
        }
    }

    @SuppressLint("MissingPermission")
    private fun connect(paired: PairedSensor) {
        if (BuildConfig.DEBUG && paired.address == DEBUG_ADDRESS) {
            _state.value = StrapState.Connected(paired)
            return
        }
        val adapter = bluetooth
        if (adapter == null || !hasPermission() || !enabled) {
            _state.value = StrapState.Lost(paired)
            return
        }
        _state.value = StrapState.Connecting(paired)
        val device = runCatching { adapter.getRemoteDevice(paired.address) }.getOrNull() ?: run {
            _state.value = StrapState.Lost(paired)
            return
        }
        // autoConnect: Android waits for the strap and reconnects when it drops out and comes back.
        gatt = runCatching { device.connectGatt(context, true, callback, BluetoothDevice.TRANSPORT_LE) }.getOrNull()
    }

    @SuppressLint("MissingPermission")
    private fun closeGatt() {
        gatt?.let { runCatching { it.disconnect(); it.close() } }
        gatt = null
    }

    private val callback = object : BluetoothGattCallback() {
        @SuppressLint("MissingPermission")
        override fun onConnectionStateChange(g: BluetoothGatt, status: Int, newState: Int) {
            val paired = sensor ?: return
            when (newState) {
                BluetoothProfile.STATE_CONNECTED -> {
                    _state.value = StrapState.Connected(paired)
                    runCatching { g.discoverServices() }
                }
                BluetoothProfile.STATE_DISCONNECTED -> if (holders.isNotEmpty()) _state.value = StrapState.Lost(paired)
            }
        }

        @SuppressLint("MissingPermission")
        override fun onServicesDiscovered(g: BluetoothGatt, status: Int) {
            val measurement = g.getService(HEART_RATE_SERVICE)?.getCharacteristic(HEART_RATE_MEASUREMENT) ?: return
            runCatching {
                g.setCharacteristicNotification(measurement, true)
                val cccd = measurement.getDescriptor(CLIENT_CONFIG) ?: return
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    g.writeDescriptor(cccd, BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE)
                } else {
                    @Suppress("DEPRECATION")
                    cccd.value = BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE
                    @Suppress("DEPRECATION")
                    g.writeDescriptor(cccd)
                }
            }
        }

        @SuppressLint("MissingPermission")
        override fun onDescriptorWrite(g: BluetoothGatt, descriptor: BluetoothGattDescriptor, status: Int) {
            // One request at a time over GATT: the battery level after notifications are on.
            g.getService(BATTERY_SERVICE)?.getCharacteristic(BATTERY_LEVEL)?.let { runCatching { g.readCharacteristic(it) } }
        }

        override fun onCharacteristicRead(g: BluetoothGatt, characteristic: BluetoothGattCharacteristic, value: ByteArray, status: Int) {
            if (characteristic.uuid == BATTERY_LEVEL && status == BluetoothGatt.GATT_SUCCESS && value.isNotEmpty()) {
                (_state.value as? StrapState.Connected)?.let { _state.value = it.copy(battery = value[0].toInt() and 0xFF) }
            }
        }

        @Deprecated("Android 12 and older")
        @Suppress("DEPRECATION")
        override fun onCharacteristicRead(g: BluetoothGatt, characteristic: BluetoothGattCharacteristic, status: Int) {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) onCharacteristicRead(g, characteristic, characteristic.value ?: return, status)
        }

        override fun onCharacteristicChanged(g: BluetoothGatt, characteristic: BluetoothGattCharacteristic, value: ByteArray) {
            if (characteristic.uuid == HEART_RATE_MEASUREMENT) HeartRateMeasurement.parse(value)?.let(::deliver)
        }

        @Deprecated("Android 12 and older")
        @Suppress("DEPRECATION")
        override fun onCharacteristicChanged(g: BluetoothGatt, characteristic: BluetoothGattCharacteristic) {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) onCharacteristicChanged(g, characteristic, characteristic.value ?: return)
        }
    }

    private fun deliver(m: HeartRateMeasurement) {
        val paired = sensor ?: return
        val now = SystemClock.elapsedRealtime()
        val current = _state.value as? StrapState.Connected ?: StrapState.Connected(paired)
        // Off the skin, a strap sends 0 or noise: show it, don't record it.
        val good = m.skinContact != false && m.bpm in 25..250
        _state.value = current.copy(bpm = if (good) m.bpm else null, skinContact = m.skinContact)
        if (good) _readings.tryEmit(HeartRateReading(m.bpm, now))
    }

    // --- Debug builds only: a pretend strap for the emulator, which has no Bluetooth peripherals. ---

    private val debugFound = MutableStateFlow<List<FoundSensor>>(emptyList())

    /** Debug builds: shows a pretend strap when scanning ("Debug strap"). */
    fun debugAdvertise(on: Boolean) {
        if (!BuildConfig.DEBUG) return
        debugFound.value = if (on) listOf(FoundSensor(DEBUG_ADDRESS, "Debug strap", -40)) else emptyList()
    }

    /** Debug builds: a reading from the pretend strap, as if it had come over Bluetooth. */
    fun debugReading(bpm: Int, contact: Boolean = true) {
        if (!BuildConfig.DEBUG || sensor?.address != DEBUG_ADDRESS) return
        deliver(HeartRateMeasurement(bpm, contact))
    }

    companion object {
        val HEART_RATE_SERVICE: UUID = UUID.fromString("0000180d-0000-1000-8000-00805f9b34fb")
        val HEART_RATE_MEASUREMENT: UUID = UUID.fromString("00002a37-0000-1000-8000-00805f9b34fb")
        val BATTERY_SERVICE: UUID = UUID.fromString("0000180f-0000-1000-8000-00805f9b34fb")
        val BATTERY_LEVEL: UUID = UUID.fromString("00002a19-0000-1000-8000-00805f9b34fb")
        val CLIENT_CONFIG: UUID = UUID.fromString("00002902-0000-1000-8000-00805f9b34fb")
        const val DEBUG_ADDRESS = "02:00:00:00:00:19"

        /** What to ask for before scanning and connecting. */
        val PERMISSIONS: Array<String> =
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) arrayOf(Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT)
            else arrayOf(Manifest.permission.ACCESS_FINE_LOCATION)
    }
}
