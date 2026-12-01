package dev.cm4ker.meshnet.app.radio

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
import android.os.ParcelUuid
import java.util.ArrayDeque
import java.util.UUID

object BleScanner {
    val NUS_SERVICE: UUID = UUID.fromString("6E400001-B5A3-F393-E0A9-E50E24DCCA9E")
    val NUS_RX: UUID = UUID.fromString("6E400002-B5A3-F393-E0A9-E50E24DCCA9E")
    val NUS_TX: UUID = UUID.fromString("6E400003-B5A3-F393-E0A9-E50E24DCCA9E")
    val CCCD: UUID = UUID.fromString("00002902-0000-1000-8000-00805F9B34FB")

    private var activeCallback: ScanCallback? = null

    private fun cleanName(raw: String?): String? {
        val trimmed = raw?.trimEnd('\u0000')?.trim()
        return if (trimmed.isNullOrEmpty()) null else trimmed
    }

    private fun isMeshCoreBonded(device: BluetoothDevice): Boolean {
        val uuids = runCatching { device.uuids }.getOrNull()
        if (uuids != null && uuids.any { it.uuid == NUS_SERVICE }) return true
        val name = cleanName(runCatching { device.name }.getOrNull()) ?: return false
        return name.startsWith("MeshCore", ignoreCase = true) ||
            name.startsWith("Whisper", ignoreCase = true)
    }

    @SuppressLint("MissingPermission")
    fun bondedDevices(context: Context): List<BleDeviceInfo> {
        val manager = context.getSystemService(BluetoothManager::class.java)
        val adapter = manager?.adapter ?: return emptyList()
        if (!adapter.isEnabled) return emptyList()
        val bonded = runCatching { adapter.bondedDevices }.getOrNull() ?: return emptyList()
        return bonded.mapNotNull { device ->
            if (!isMeshCoreBonded(device)) return@mapNotNull null
            val name = cleanName(runCatching { device.name }.getOrNull()) ?: "MeshCore Radio"
            BleDeviceInfo(
                address = device.address,
                name = name,
                rssi = null,
                bonded = true
            )
        }
    }

    @SuppressLint("MissingPermission")
    fun startScan(
        context: Context,
        onResult: (BleDeviceInfo) -> Unit,
        onError: (String) -> Unit
    ) {
        stopScan(context)
        val manager = context.getSystemService(BluetoothManager::class.java)
        val adapter: BluetoothAdapter? = manager?.adapter
        if (adapter == null || !adapter.isEnabled) {
            onError("Bluetooth выключен или недоступен")
            return
        }
        val scanner = adapter.bluetoothLeScanner
        if (scanner == null) {
            onError("BLE-сканер недоступен")
            return
        }
        fun handleResult(result: ScanResult) {
            val device = result.device ?: return
            val name = cleanName(result.scanRecord?.deviceName)
                ?: cleanName(runCatching { device.name }.getOrNull())
                ?: "MeshCore Radio"
            onResult(BleDeviceInfo(device.address, name, result.rssi, bonded = false))
        }
        val callback = object : ScanCallback() {
            override fun onScanResult(callbackType: Int, result: ScanResult) {
                handleResult(result)
            }

            override fun onBatchScanResults(results: MutableList<ScanResult>) {
                for (r in results) handleResult(r)
            }

            override fun onScanFailed(errorCode: Int) {
                onError("Ошибка BLE-поиска (код $errorCode)")
            }
        }
        activeCallback = callback
        val filter = ScanFilter.Builder()
            .setServiceUuid(ParcelUuid(NUS_SERVICE))
            .build()
        val settings = ScanSettings.Builder()
            .setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY)
            .build()
        runCatching {
            scanner.startScan(listOf(filter), settings, callback)
        }.onFailure {
            onError(it.message ?: "BLE scan error")
        }
    }

    @SuppressLint("MissingPermission")
    fun stopScan(context: Context) {
        val cb = activeCallback ?: return
        activeCallback = null
        val manager = context.getSystemService(BluetoothManager::class.java)
        runCatching { manager?.adapter?.bluetoothLeScanner?.stopScan(cb) }
    }
}

/**
 * Direct Android BLE GATT client for MeshCore Nordic UART Service.
 */
@SuppressLint("MissingPermission")
class BleTransport(
    private val context: Context,
    private val address: String,
    deviceName: String
) : RadioTransport {
    override val label: String = "BLE $deviceName"

    private val main = Handler(Looper.getMainLooper())
    private var gatt: BluetoothGatt? = null
    private var rxChar: BluetoothGattCharacteristic? = null
    private var txChar: BluetoothGattCharacteristic? = null
    private var onConnectedCb: (() -> Unit)? = null
    private var onFrameCb: ((ByteArray) -> Unit)? = null
    private var onClosedCb: ((String?) -> Unit)? = null
    private var closed = false
    private var ready = false
    private var mtuAsked = false
    private var discoveryStarted = false
    private var writeRetries = 0

    private val mtuTimeout = Runnable {
        if (!closed && mtuAsked && !discoveryStarted) {
            mtuAsked = false
            discoveryStarted = true
            gatt?.discoverServices()
        }
    }
    private val retryWrite = Runnable { pumpWrites() }

    private data class PendingWrite(val data: ByteArray, val cb: (Boolean, String?) -> Unit)
    private val writeQueue = ArrayDeque<PendingWrite>()
    private var writing: PendingWrite? = null

    override fun start(
        onConnected: () -> Unit,
        onFrame: (ByteArray) -> Unit,
        onClosed: (String?) -> Unit
    ) {
        onConnectedCb = onConnected
        onFrameCb = onFrame
        onClosedCb = onClosed

        val manager = context.getSystemService(BluetoothManager::class.java)
        val adapter = manager?.adapter
        if (adapter == null || !adapter.isEnabled) {
            onClosed("Bluetooth is off")
            return
        }
        val device = runCatching { adapter.getRemoteDevice(address) }.getOrNull()
        if (device == null) {
            onClosed("Unknown BLE device $address")
            return
        }
        gatt = device.connectGatt(context, false, gattCallback, BluetoothDevice.TRANSPORT_LE)
    }

    override fun writeFrame(frame: ByteArray, onResult: (ok: Boolean, error: String?) -> Unit) {
        main.post {
            if (closed || !ready) {
                onResult(false, "BLE link not ready")
                return@post
            }
            writeQueue.add(PendingWrite(frame, onResult))
            pumpWrites()
        }
    }

    override fun close() {
        main.post {
            if (closed) return@post
            closed = true
            ready = false
            mtuAsked = false
            discoveryStarted = false
            main.removeCallbacks(mtuTimeout)
            main.removeCallbacks(retryWrite)
            failPendingWrites("BLE disconnected")
            runCatching { gatt?.disconnect() }
            runCatching { gatt?.close() }
            gatt = null
        }
    }

    @Suppress("DEPRECATION")
    private fun pumpWrites() {
        if (writing != null || closed) return
        val next = writeQueue.poll() ?: return
        val g = gatt
        val rx = rxChar
        if (g == null || rx == null) {
            next.cb(false, "BLE RX characteristic missing")
            pumpWrites()
            return
        }
        writing = next
        // Prefer WRITE_TYPE_DEFAULT (with response): MeshCore Nordic UART RX requires BLE encryption/bonding.
        val writeType = if ((rx.properties and BluetoothGattCharacteristic.PROPERTY_WRITE) != 0) {
            BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT
        } else {
            BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE
        }
        val started = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            g.writeCharacteristic(rx, next.data, writeType) == BluetoothStatusCodes.SUCCESS
        } else {
            rx.writeType = writeType
            rx.value = next.data
            g.writeCharacteristic(rx)
        }
        if (started) {
            writeRetries = 0
        } else if (++writeRetries < 25) {
            writing = null
            writeQueue.addFirst(next)
            main.postDelayed(retryWrite, 20)
        } else {
            writeRetries = 0
            writing = null
            next.cb(false, "BLE writeCharacteristic refused")
            pumpWrites()
        }
    }

    private fun failPendingWrites(reason: String) {
        writing?.cb?.invoke(false, reason)
        writing = null
        while (writeQueue.isNotEmpty()) {
            writeQueue.poll()?.cb?.invoke(false, reason)
        }
    }

    private val gattCallback = object : BluetoothGattCallback() {
        override fun onConnectionStateChange(g: BluetoothGatt, status: Int, newState: Int) {
            main.post {
                if (closed) return@post
                if (newState == BluetoothProfile.STATE_CONNECTED && status == BluetoothGatt.GATT_SUCCESS) {
                    mtuAsked = true
                    discoveryStarted = false
                    if (g.requestMtu(512)) {
                        main.postDelayed(mtuTimeout, 2000)
                    } else {
                        mtuAsked = false
                        discoveryStarted = true
                        g.discoverServices()
                    }
                } else {
                    closed = true
                    ready = false
                    mtuAsked = false
                    discoveryStarted = false
                    main.removeCallbacks(mtuTimeout)
                    main.removeCallbacks(retryWrite)
                    failPendingWrites("BLE disconnected ($status)")
                    runCatching { g.close() }
                    onClosedCb?.invoke("BLE disconnected ($status)")
                }
            }
        }

        override fun onMtuChanged(g: BluetoothGatt, mtu: Int, status: Int) {
            main.post {
                if (closed || !mtuAsked || discoveryStarted) return@post
                mtuAsked = false
                discoveryStarted = true
                main.removeCallbacks(mtuTimeout)
                g.discoverServices()
            }
        }

        @Suppress("DEPRECATION")
        override fun onServicesDiscovered(g: BluetoothGatt, status: Int) {
            main.post {
                if (closed || ready) return@post
                if (status != BluetoothGatt.GATT_SUCCESS) {
                    closeWithError("Service discovery failed ($status)")
                    return@post
                }
                val svc = g.getService(BleScanner.NUS_SERVICE)
                rxChar = svc?.getCharacteristic(BleScanner.NUS_RX)
                txChar = svc?.getCharacteristic(BleScanner.NUS_TX)
                val tx = txChar
                if (rxChar == null || tx == null) {
                    closeWithError("Nordic UART service not found")
                    return@post
                }
                g.setCharacteristicNotification(tx, true)
                val cccd = tx.getDescriptor(BleScanner.CCCD)
                if (cccd != null) {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                        g.writeDescriptor(cccd, BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE)
                    } else {
                        cccd.value = BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE
                        g.writeDescriptor(cccd)
                    }
                } else {
                    ready = true
                    onConnectedCb?.invoke()
                }
            }
        }

        override fun onDescriptorWrite(g: BluetoothGatt, descriptor: BluetoothGattDescriptor, status: Int) {
            main.post {
                if (closed || ready) return@post
                if (status == BluetoothGatt.GATT_SUCCESS) {
                    ready = true
                    onConnectedCb?.invoke()
                } else {
                    closeWithError("CCCD write failed ($status)")
                }
            }
        }

        override fun onCharacteristicWrite(
            g: BluetoothGatt,
            characteristic: BluetoothGattCharacteristic,
            status: Int
        ) {
            main.post {
                val done = writing
                writing = null
                if (done != null) {
                    if (status == BluetoothGatt.GATT_SUCCESS) {
                        done.cb(true, null)
                    } else {
                        done.cb(false, "BLE write failed ($status)")
                    }
                }
                pumpWrites()
            }
        }

        override fun onCharacteristicChanged(
            g: BluetoothGatt,
            characteristic: BluetoothGattCharacteristic,
            value: ByteArray
        ) {
            main.post {
                if (!closed && characteristic.uuid == BleScanner.NUS_TX) {
                    onFrameCb?.invoke(value)
                }
            }
        }

        @Deprecated("Deprecated in API 33")
        @Suppress("DEPRECATION", "OVERRIDE_DEPRECATION")
        override fun onCharacteristicChanged(
            g: BluetoothGatt,
            characteristic: BluetoothGattCharacteristic
        ) {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
                val bytes = characteristic.value ?: return
                main.post {
                    if (!closed && characteristic.uuid == BleScanner.NUS_TX) {
                        onFrameCb?.invoke(bytes)
                    }
                }
            }
        }
    }

    private fun closeWithError(msg: String) {
        closed = true
        ready = false
        mtuAsked = false
        discoveryStarted = false
        main.removeCallbacks(mtuTimeout)
        main.removeCallbacks(retryWrite)
        failPendingWrites(msg)
        runCatching { gatt?.close() }
        gatt = null
        onClosedCb?.invoke(msg)
    }
}
