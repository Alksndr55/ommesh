package dev.cm4ker.meshnet.app.radio

interface RadioTransport {
    val label: String

    fun start(
        onConnected: () -> Unit,
        onFrame: (ByteArray) -> Unit,
        onClosed: (String?) -> Unit
    )

    fun writeFrame(frame: ByteArray, onResult: (ok: Boolean, error: String?) -> Unit)

    fun close()
}

data class BleDeviceInfo(
    val address: String,
    val name: String,
    val rssi: Int? = null,
    val bonded: Boolean = false
)
