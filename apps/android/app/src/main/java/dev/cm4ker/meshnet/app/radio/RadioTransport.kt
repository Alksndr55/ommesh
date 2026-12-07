package dev.cm4ker.meshnet.app.radio

import dev.cm4ker.meshnet.app.text.OmmeshI18n

/** Base typed exception for radio transport connection and I/O failures. */
open class TransportException(
    message: String,
    cause: Throwable? = null
) : Exception(message, cause)

/** Bluetooth adapter is turned off or unavailable. */
class BluetoothOffException(
    message: String = OmmeshI18n.t("connect.error.bluetoothOff")
) : TransportException(message)

/** BLE peer requires PIN pairing / bonding, or bonding failed or was cancelled. */
class NeedsPairingException(
    message: String,
    val deviceName: String? = null
) : TransportException(message)

/** Transport connection or handshake operation timed out. */
class TransportTimeoutException(
    message: String
) : TransportException(message)

interface RadioTransport {
    val label: String

    /** Last typed error observed when the transport failed or closed, if available. */
    val lastError: Throwable? get() = null

    fun start(
        onConnected: () -> Unit,
        onFrame: (ByteArray) -> Unit,
        onClosed: (String?) -> Unit
    )

    fun writeFrame(frame: ByteArray, onResult: (ok: Boolean, error: String?) -> Unit)

    fun close()
}

/** Whether a discovered BLE peripheral is a MeshCore radio or a phone sharing its radio. */
enum class BleDeviceRole {
    RADIO,
    PHONE
}

data class BleDeviceInfo(
    val address: String,
    val name: String,
    val rssi: Int? = null,
    val bonded: Boolean = false,
    val role: BleDeviceRole = BleDeviceRole.RADIO,
    val connected: Boolean = false,
    val seenAtMs: Long = 0L
)
