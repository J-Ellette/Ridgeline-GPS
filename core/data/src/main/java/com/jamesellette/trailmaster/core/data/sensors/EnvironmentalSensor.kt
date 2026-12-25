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
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.ContextCompat
import com.jamesellette.trailmaster.core.data.BuildConfig
import com.jamesellette.trailmaster.core.model.EnvironmentalCodec
import com.jamesellette.trailmaster.core.model.EnvironmentalProtocol
import com.jamesellette.trailmaster.core.model.EnvironmentalReading
import com.jamesellette.trailmaster.core.model.EnvironmentalSensorPair
import dagger.hilt.android.qualifiers.ApplicationContext
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

data class FoundEnvironmentalSensor(val address: String, val name: String, val protocol: EnvironmentalProtocol, val rssi: Int)

sealed interface EnvironmentalSensorState {
    data object Off : EnvironmentalSensorState
    data class Connecting(val sensor: EnvironmentalSensorPair) : EnvironmentalSensorState
    data class Connected(val sensor: EnvironmentalSensorPair, val reading: EnvironmentalReading? = null) : EnvironmentalSensorState
    data class Lost(val sensor: EnvironmentalSensorPair) : EnvironmentalSensorState
    data class Unsupported(val sensor: EnvironmentalSensorPair) : EnvironmentalSensorState
}

/** Standard ESS (GATT) and Ruuvi RAWv2 advertisements. Pairing is local; Ruuvi does not need OS bonding. */
@Singleton
class EnvironmentalSensor @Inject constructor(@ApplicationContext private val context: Context) {
    private val _state = MutableStateFlow<EnvironmentalSensorState>(EnvironmentalSensorState.Off)
    val state = _state.asStateFlow()
    private val _readings = MutableSharedFlow<EnvironmentalReading>(replay = 1, extraBufferCapacity = 16)
    val readings = _readings.asSharedFlow()
    private val holders = HashSet<String>()
    private var sensor: EnvironmentalSensorPair? = null
    private var gatt: BluetoothGatt? = null
    private var ruuviCallback: ScanCallback? = null
    private var latest: EnvironmentalReading? = null
    private var sequence: Int? = null
    private var sequenceAt = 0L
    private val queue = ArrayDeque<() -> Boolean>()
    private var operationPending = false
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var readJob: Job? = null
    private var retryJob: Job? = null
    private val bluetooth get() = context.getSystemService(BluetoothManager::class.java)?.adapter

    val debugAvailable: Boolean get() = BuildConfig.DEBUG
    val supported: Boolean get() = context.packageManager.hasSystemFeature(PackageManager.FEATURE_BLUETOOTH_LE)
    val enabled: Boolean get() = runCatching { bluetooth?.isEnabled == true }.getOrDefault(false)
    fun hasPermission(): Boolean = PERMISSIONS.all { ContextCompat.checkSelfPermission(context, it) == PackageManager.PERMISSION_GRANTED }

    @SuppressLint("MissingPermission")
    fun scan(): Flow<List<FoundEnvironmentalSensor>> {
        if (BuildConfig.DEBUG && debugFound.value.isNotEmpty()) return debugFound
        val scanner = runCatching { bluetooth?.bluetoothLeScanner }.getOrNull()
        if (scanner == null || !hasPermission() || !enabled) return flowOf(emptyList())
        return callbackFlow {
            val found = LinkedHashMap<String, FoundEnvironmentalSensor>()
            val callback = object : ScanCallback() {
                override fun onScanResult(callbackType: Int, result: ScanResult) {
                    val item = found(result) ?: return
                    found[item.address] = item
                    trySend(found.values.sortedByDescending { it.rssi })
                }
            }
            trySend(emptyList())
            runCatching { scanner.startScan(null, ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY).build(), callback) }
            awaitClose { runCatching { scanner.stopScan(callback) } }
        }
    }

    @Synchronized
    fun hold(holder: String, paired: EnvironmentalSensorPair) {
        holders += holder
        if (sensor == paired && (gatt != null || ruuviCallback != null || (BuildConfig.DEBUG && paired.address == DEBUG_ADDRESS))) return
        if (sensor != paired) close()
        sensor = paired
        latest = null
        sequence = null
        connect(paired)
    }

    @Synchronized
    fun release(holder: String) {
        holders -= holder
        if (holders.isEmpty()) {
            close()
            sensor = null
            _state.value = EnvironmentalSensorState.Off
        }
    }

    @SuppressLint("MissingPermission")
    private fun connect(paired: EnvironmentalSensorPair) {
        if (BuildConfig.DEBUG && paired.address == DEBUG_ADDRESS) {
            _state.value = EnvironmentalSensorState.Connected(paired)
            debugReading()
            return
        }
        val adapter = bluetooth
        if (adapter == null || !hasPermission() || !enabled) {
            _state.value = EnvironmentalSensorState.Lost(paired)
            retry(paired)
            return
        }
        _state.value = EnvironmentalSensorState.Connecting(paired)
        if (paired.protocol == EnvironmentalProtocol.RUUVI) {
            val scanner = runCatching { adapter.bluetoothLeScanner }.getOrNull() ?: run {
                _state.value = EnvironmentalSensorState.Lost(paired)
                retry(paired)
                return
            }
            val callback = object : ScanCallback() {
                override fun onScanResult(callbackType: Int, result: ScanResult) {
                    if (sensor != paired) return
                    val raw = result.scanRecord?.getManufacturerSpecificData(EnvironmentalCodec.RUUVI_MANUFACTURER) ?: return
                    val packet = EnvironmentalCodec.ruuvi(raw, System.currentTimeMillis()) ?: return
                    if (result.device.address != paired.address && packet.mac != paired.address) return
                    if (packet.sequence != null && packet.sequence == sequence && packet.reading.atMillis - sequenceAt < EnvironmentalReading.FRESH_MILLIS) return
                    sequence = packet.sequence
                    sequenceAt = packet.reading.atMillis
                    deliver(packet.reading, replace = true)
                }
                override fun onScanFailed(errorCode: Int) {
                    if (sensor != paired) return
                    ruuviCallback = null
                    _state.value = EnvironmentalSensorState.Lost(paired)
                    retry(paired)
                }
            }
            ruuviCallback = callback
            if (runCatching { scanner.startScan(null, ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_LOW_POWER).build(), callback) }.isFailure) {
                ruuviCallback = null
                _state.value = EnvironmentalSensorState.Lost(paired)
                retry(paired)
            }
        } else {
            val device = runCatching { adapter.getRemoteDevice(paired.address) }.getOrNull() ?: run {
                _state.value = EnvironmentalSensorState.Lost(paired)
                retry(paired)
                return
            }
            gatt = runCatching { device.connectGatt(context, true, callback, BluetoothDevice.TRANSPORT_LE) }.getOrNull()
            if (gatt == null) {
                _state.value = EnvironmentalSensorState.Lost(paired)
                retry(paired)
            }
        }
    }

    private fun retry(paired: EnvironmentalSensorPair) {
        if (retryJob?.isActive == true) return
        retryJob = scope.launch {
            delay(15_000)
            synchronized(this@EnvironmentalSensor) {
                retryJob = null
                if (sensor == paired && holders.isNotEmpty() && gatt == null && ruuviCallback == null) connect(paired)
            }
        }
    }

    @SuppressLint("MissingPermission")
    private fun close() {
        gatt?.let { runCatching { it.disconnect(); it.close() } }
        gatt = null
        ruuviCallback?.let { callback -> runCatching { bluetooth?.bluetoothLeScanner?.stopScan(callback) } }
        ruuviCallback = null
        readJob?.cancel()
        readJob = null
        retryJob?.cancel()
        retryJob = null
        queue.clear()
        operationPending = false
        latest = null
        sequence = null
    }

    private val callback = object : BluetoothGattCallback() {
        @SuppressLint("MissingPermission")
        override fun onConnectionStateChange(g: BluetoothGatt, status: Int, newState: Int) {
            if (g != gatt) return
            val paired = sensor ?: return
            when (newState) {
                BluetoothProfile.STATE_CONNECTED -> {
                    _state.value = EnvironmentalSensorState.Connected(paired)
                    runCatching { g.discoverServices() }
                }
                BluetoothProfile.STATE_DISCONNECTED -> if (holders.isNotEmpty()) {
                    queue.clear(); operationPending = false
                    readJob?.cancel(); readJob = null
                    _state.value = EnvironmentalSensorState.Lost(paired)
                }
            }
        }

        @SuppressLint("MissingPermission")
        override fun onServicesDiscovered(g: BluetoothGatt, status: Int) {
            if (g != gatt) return
            val paired = sensor ?: return
            val service = g.getService(EnvironmentalCodec.ESS_SERVICE)
            if (status != BluetoothGatt.GATT_SUCCESS || service == null) {
                _state.value = EnvironmentalSensorState.Unsupported(paired)
                return
            }
            queue.clear()
            operationPending = false
            var supported = false
            val polling = mutableListOf<BluetoothGattCharacteristic>()
            for (id in listOf(EnvironmentalCodec.TEMPERATURE, EnvironmentalCodec.HUMIDITY, EnvironmentalCodec.PRESSURE)) {
                val characteristic = service.getCharacteristic(id) ?: continue
                val readable = characteristic.properties and BluetoothGattCharacteristic.PROPERTY_READ != 0
                val notifications = characteristic.properties and (BluetoothGattCharacteristic.PROPERTY_NOTIFY or BluetoothGattCharacteristic.PROPERTY_INDICATE) != 0
                val descriptor = characteristic.getDescriptor(EnvironmentalCodec.CCCD)
                if (readable || (notifications && descriptor != null)) supported = true
                if (readable) {
                    queue.addLast { runCatching { g.readCharacteristic(characteristic) }.getOrDefault(false) }
                    if (!notifications) polling += characteristic
                }
                if (notifications) {
                    if (descriptor != null) queue.addLast {
                        runCatching {
                            g.setCharacteristicNotification(characteristic, true)
                            val value = if (characteristic.properties and BluetoothGattCharacteristic.PROPERTY_NOTIFY != 0) BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE else BluetoothGattDescriptor.ENABLE_INDICATION_VALUE
                            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) g.writeDescriptor(descriptor, value) == BluetoothGatt.GATT_SUCCESS
                            else {
                                @Suppress("DEPRECATION")
                                descriptor.value = value
                                @Suppress("DEPRECATION")
                                g.writeDescriptor(descriptor)
                            }
                        }.getOrDefault(false)
                    }
                }
            }
            if (!supported) _state.value = EnvironmentalSensorState.Unsupported(paired) else advance()
            if (polling.isNotEmpty()) {
                readJob?.cancel()
                readJob = scope.launch {
                    while (isActive) {
                        delay(15_000)
                        synchronized(this@EnvironmentalSensor) {
                            if (gatt == g) {
                                polling.forEach { characteristic -> queue.addLast { runCatching { g.readCharacteristic(characteristic) }.getOrDefault(false) } }
                                if (!operationPending) advance()
                            }
                        }
                    }
                }
            }
        }

        override fun onDescriptorWrite(g: BluetoothGatt, descriptor: BluetoothGattDescriptor, status: Int) = advance()

        override fun onCharacteristicRead(g: BluetoothGatt, characteristic: BluetoothGattCharacteristic, value: ByteArray, status: Int) {
            if (status == BluetoothGatt.GATT_SUCCESS) characteristic(characteristic.uuid, value)
            advance()
        }

        @Deprecated("Android 12 and older")
        @Suppress("DEPRECATION")
        override fun onCharacteristicRead(g: BluetoothGatt, characteristic: BluetoothGattCharacteristic, status: Int) {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) onCharacteristicRead(g, characteristic, characteristic.value ?: byteArrayOf(), status)
        }

        override fun onCharacteristicChanged(g: BluetoothGatt, characteristic: BluetoothGattCharacteristic, value: ByteArray) = characteristic(characteristic.uuid, value)

        @Deprecated("Android 12 and older")
        @Suppress("DEPRECATION")
        override fun onCharacteristicChanged(g: BluetoothGatt, characteristic: BluetoothGattCharacteristic) {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) onCharacteristicChanged(g, characteristic, characteristic.value ?: return)
        }
    }

    @Synchronized
    private fun advance() {
        operationPending = false
        while (queue.isNotEmpty() && !operationPending) {
            operationPending = queue.removeFirst().invoke()
        }
    }

    private fun characteristic(id: UUID, data: ByteArray) {
        EnvironmentalCodec.characteristic(id, data, System.currentTimeMillis())?.let(::deliver)
    }

    @Synchronized
    private fun deliver(reading: EnvironmentalReading, replace: Boolean = false) {
        val paired = sensor ?: return
        if (holders.isEmpty() || (!reading.hasValues && !replace)) return
        val merged = if (replace) reading else latest?.merge(reading) ?: reading
        latest = merged
        _state.value = EnvironmentalSensorState.Connected(paired, merged)
        _readings.tryEmit(merged)
    }

    @SuppressLint("MissingPermission")
    private fun found(result: ScanResult): FoundEnvironmentalSensor? {
        val record = result.scanRecord ?: return null
        val name = record.deviceName ?: runCatching { result.device.name }.getOrNull() ?: result.device.address
        val raw = record.getManufacturerSpecificData(EnvironmentalCodec.RUUVI_MANUFACTURER)
        if (raw != null) {
            val packet = EnvironmentalCodec.ruuvi(raw, System.currentTimeMillis())
            if (packet != null) return FoundEnvironmentalSensor(packet.mac ?: result.device.address, name, EnvironmentalProtocol.RUUVI, result.rssi)
        }
        if (record.serviceUuids?.any { it.uuid == EnvironmentalCodec.ESS_SERVICE } == true) return FoundEnvironmentalSensor(result.device.address, name, EnvironmentalProtocol.ESS, result.rssi)
        return null
    }

    private val debugFound = MutableStateFlow<List<FoundEnvironmentalSensor>>(emptyList())
    fun debugAdvertise(on: Boolean) {
        if (!BuildConfig.DEBUG) return
        debugFound.value = if (on) listOf(FoundEnvironmentalSensor(DEBUG_ADDRESS, "Debug environment sensor", EnvironmentalProtocol.RUUVI, -40)) else emptyList()
    }
    fun debugReading(temperatureC: Double? = 18.5, humidityPercent: Double? = 55.0, pressureHpa: Double? = 1013.25) {
        if (!BuildConfig.DEBUG || sensor?.address != DEBUG_ADDRESS) return
        deliver(EnvironmentalReading(temperatureC, humidityPercent, pressureHpa, System.currentTimeMillis()))
    }

    companion object {
        const val DEBUG_ADDRESS = "02:00:00:00:00:1A"
        val PERMISSIONS: Array<String> = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) arrayOf(Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT) else arrayOf(Manifest.permission.ACCESS_FINE_LOCATION)
    }
}
