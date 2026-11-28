package dev.cm4ker.meshnet.app.session

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.util.Log
import dev.cm4ker.meshnet.app.model.MessageDirection
import dev.cm4ker.meshnet.app.model.SessionSnapshot
import dev.cm4ker.meshnet.app.model.SessionStatus
import dev.cm4ker.meshnet.app.radio.BleDeviceInfo
import dev.cm4ker.meshnet.app.radio.BleScanner
import dev.cm4ker.meshnet.app.radio.BleTransport
import dev.cm4ker.meshnet.app.radio.DemoTransport
import dev.cm4ker.meshnet.app.radio.RadioTransport
import dev.cm4ker.meshnet.app.radio.TcpTransport
import dev.cm4ker.meshnet.app.service.MeshRelayService
import dev.cm4ker.meshnet.app.service.MessageNotifier
import dev.cm4ker.meshnet.core.Session
import dev.cm4ker.meshnet.core.SessionAction
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.File

data class LogEntry(
    val id: Long,
    val timestampMs: Long,
    val line: String
)

/**
 * Bridges the Rust UniFFI [Session] state machine with Android transports and Compose UI state.
 * All calls into [Session] happen on the main looper, keeping execution strictly single-threaded.
 */
class OmmeshController(private val appContext: Context) {
    companion object {
        private const val TAG = "OmmeshNative"
        private const val MAX_LOGS = 400
    }

    private val main = Handler(Looper.getMainLooper())
    private val dbPath = File(appContext.filesDir, "ommesh_session.db").absolutePath
    private val session = Session(dbPath, "Ommesh Android")

    private var transport: RadioTransport? = null
    private val timers = mutableMapOf<ULong, Runnable>()
    private var bleScanStopRunnable: Runnable? = null
    private var nextLogId = 1L

    private val _snapshot = MutableStateFlow(SessionSnapshot.fromJson(session.snapshotJson()))
    val snapshot: StateFlow<SessionSnapshot> = _snapshot.asStateFlow()

    private val _transportLabel = MutableStateFlow<String?>(null)
    val transportLabel: StateFlow<String?> = _transportLabel.asStateFlow()

    private val _connecting = MutableStateFlow(false)
    val connecting: StateFlow<Boolean> = _connecting.asStateFlow()

    private val _bleDevices = MutableStateFlow<List<BleDeviceInfo>>(emptyList())
    val bleDevices: StateFlow<List<BleDeviceInfo>> = _bleDevices.asStateFlow()

    private val _scanning = MutableStateFlow(false)
    val scanning: StateFlow<Boolean> = _scanning.asStateFlow()

    private val _bleError = MutableStateFlow<String?>(null)
    val bleError: StateFlow<String?> = _bleError.asStateFlow()

    private val _logs = MutableStateFlow<List<LogEntry>>(emptyList())
    val logs: StateFlow<List<LogEntry>> = _logs.asStateFlow()

    private fun appendLog(line: String) {
        val entry = LogEntry(nextLogId++, System.currentTimeMillis(), line)
        val current = _logs.value
        val next = if (current.size >= MAX_LOGS) {
            current.subList(current.size - MAX_LOGS + 1, current.size) + entry
        } else {
            current + entry
        }
        _logs.value = next
    }

    fun clearLogs() {
        _logs.value = emptyList()
    }

    fun startBleScan() {
        bleScanStopRunnable?.let { main.removeCallbacks(it) }
        bleScanStopRunnable = null
        _bleError.value = null
        _scanning.value = true
        val seen = LinkedHashMap<String, BleDeviceInfo>()
        for (dev in BleScanner.bondedDevices(appContext)) {
            seen[dev.address.uppercase()] = dev
        }
        _bleDevices.value = seen.values.sortedWith(
            compareByDescending<BleDeviceInfo> { it.rssi != null }
                .thenByDescending { it.rssi ?: Int.MIN_VALUE }
        )
        BleScanner.startScan(
            context = appContext,
            onResult = { dev ->
                main.post {
                    seen[dev.address.uppercase()] = dev
                    _bleDevices.value = seen.values.sortedWith(
                        compareByDescending<BleDeviceInfo> { it.rssi != null }
                            .thenByDescending { it.rssi ?: Int.MIN_VALUE }
                    )
                }
            },
            onError = { err ->
                main.post {
                    stopBleScan()
                    _bleError.value = err
                }
            }
        )
        val stop = Runnable { stopBleScan() }
        bleScanStopRunnable = stop
        main.postDelayed(stop, 12_000)
    }

    fun stopBleScan() {
        bleScanStopRunnable?.let { main.removeCallbacks(it) }
        bleScanStopRunnable = null
        BleScanner.stopScan(appContext)
        _scanning.value = false
    }

    fun connectDemo() {
        stopBleScan()
        connectWith(DemoTransport())
    }

    fun connectTcp(host: String, port: Int) {
        stopBleScan()
        connectWith(TcpTransport(host.trim(), port))
    }

    fun connectBle(device: BleDeviceInfo) {
        stopBleScan()
        connectWith(BleTransport(appContext, device.address, device.name))
    }

    private fun connectWith(next: RadioTransport) {
        disconnect(null)
        transport = next
        _transportLabel.value = next.label
        _connecting.value = true
        appendLog("Подключение: ${next.label}")
        next.start(
            onConnected = {
                if (transport !== next) return@start
                _connecting.value = false
                appendLog("Транспорт подключён: ${next.label}")
                if (next !is DemoTransport) {
                    MeshRelayService.start(appContext, next.label)
                }
                execute(session.connect(System.currentTimeMillis()))
            },
            onFrame = { frame ->
                if (transport !== next) return@start
                execute(session.fromRadio(frame, System.currentTimeMillis()))
            },
            onClosed = { reason ->
                if (transport !== next) return@start
                transport = null
                _transportLabel.value = null
                _connecting.value = false
                clearTimers()
                MeshRelayService.stop(appContext)
                appendLog("Соединение закрыто${reason?.let { ": $it" } ?: ""}")
                execute(session.disconnect(reason, System.currentTimeMillis()))
            }
        )
    }

    fun disconnect(reason: String? = null) {
        val current = transport
        transport = null
        _transportLabel.value = null
        _connecting.value = false
        clearTimers()
        MeshRelayService.stop(appContext)
        current?.close()
        execute(session.disconnect(reason, System.currentTimeMillis()))
    }

    fun focus(conversationId: String?) {
        execute(session.focus(conversationId))
    }

    fun sendDirect(contactPubKeyHex: String, text: String) {
        execute(session.sendDirect(contactPubKeyHex, text, System.currentTimeMillis()))
    }

    fun sendChannel(channelIndex: Int, text: String) {
        execute(session.sendChannel(channelIndex.toUByte(), text, System.currentTimeMillis()))
    }

    fun sendAdvert(flood: Boolean) {
        appendLog(if (flood) "Анонс: на всю сеть (flood)" else "Анонс: рядом (zero-hop)")
        execute(session.sendAdvert(flood, System.currentTimeMillis()))
    }

    fun refreshBattery() {
        execute(session.refreshBattery(System.currentTimeMillis()))
    }

    fun setAdvertName(name: String) {
        appendLog("Смена имени узла: $name")
        execute(session.setAdvertName(name, System.currentTimeMillis()))
    }

    fun setRadioParams(frequencyKhz: Int, bandwidthHz: Int, sf: Int, cr: Int) {
        appendLog("Параметры LoRa: ${frequencyKhz / 1000.0} МГц, SF$sf")
        execute(
            session.setRadioParams(
                frequencyKhz.toUInt(),
                bandwidthHz.toUInt(),
                sf.toUByte(),
                cr.toUByte(),
                System.currentTimeMillis()
            )
        )
    }

    fun setTxPower(dbm: Int) {
        appendLog("Мощность передатчика: $dbm дБм")
        execute(session.setTxPower(dbm.toByte(), System.currentTimeMillis()))
    }

    fun setAdvertLatLon(lat: Double, lon: Double) {
        appendLog("Координаты радио: $lat, $lon")
        execute(session.setAdvertLatLon(lat, lon, System.currentTimeMillis()))
    }

    fun resetContactPath(publicKeyHex: String) {
        appendLog("Сброс маршрута: ${publicKeyHex.take(8)}")
        execute(session.resetContactPath(publicKeyHex, System.currentTimeMillis()))
    }

    fun removeContact(publicKeyHex: String) {
        appendLog("Удаление контакта: ${publicKeyHex.take(8)}")
        execute(session.removeContact(publicKeyHex, System.currentTimeMillis()))
    }

    fun setChannel(index: Int, name: String, secretHex: String? = null) {
        appendLog("Сохранение канала #$index: $name")
        execute(session.setChannel(index.toUByte(), name, secretHex, System.currentTimeMillis()))
    }

    fun rebootRadio() {
        appendLog("Перезагрузка радио…")
        execute(session.rebootRadio(System.currentTimeMillis()))
    }

    fun deleteConversation(conversationId: String) {
        execute(session.deleteConversation(conversationId))
    }

    fun sendLogin(publicKeyHex: String, password: String) {
        appendLog("Вход в узел: ${publicKeyHex.take(8)}")
        execute(session.sendLogin(publicKeyHex, password, System.currentTimeMillis()))
    }

    fun sendCli(publicKeyHex: String, command: String) {
        appendLog("CLI ${publicKeyHex.take(8)}: $command")
        execute(session.sendCli(publicKeyHex, command, System.currentTimeMillis()))
    }

    fun clearConsole(publicKeyHex: String) {
        execute(session.clearConsole(publicKeyHex))
    }

    fun shutdown() {
        stopBleScan()
        disconnect(null)
    }

    private fun clearTimers() {
        for (r in timers.values) main.removeCallbacks(r)
        timers.clear()
    }

    private fun execute(actions: List<SessionAction>) {
        var stateDirty = false
        for (action in actions) {
            when (action) {
                is SessionAction.SendFrame -> {
                    val active = transport
                    val writeId = action.writeId
                    if (active == null) {
                        execute(session.writeDone(writeId, false, "No active transport", System.currentTimeMillis()))
                    } else {
                        active.writeFrame(action.frame) { ok, err ->
                            main.post {
                                if (transport !== active) return@post
                                execute(session.writeDone(writeId, ok, err, System.currentTimeMillis()))
                            }
                        }
                    }
                }
                is SessionAction.SetTimer -> {
                    val timerId = action.timerId
                    timers.remove(timerId)?.let { main.removeCallbacks(it) }
                    val runnable = Runnable {
                        timers.remove(timerId)
                        execute(session.timeout(timerId, System.currentTimeMillis()))
                    }
                    timers[timerId] = runnable
                    main.postDelayed(runnable, action.millis.toLong())
                }
                is SessionAction.CancelTimer -> {
                    timers.remove(action.timerId)?.let { main.removeCallbacks(it) }
                }
                is SessionAction.StateChanged -> {
                    stateDirty = true
                }
                is SessionAction.Log -> {
                    Log.i(TAG, action.line)
                    appendLog(action.line)
                }
            }
        }
        if (stateDirty) {
            val prev = _snapshot.value
            val next = SessionSnapshot.fromJson(session.snapshotJson())
            _snapshot.value = next
            if (prev.status == SessionStatus.READY && next.status == SessionStatus.READY) {
                for ((convId, unreadCount) in next.unread) {
                    val oldUnread = prev.unread[convId] ?: 0
                    if (unreadCount > oldUnread && next.focused != convId) {
                        val lastMsg = next.messages[convId]?.lastOrNull()
                        if (lastMsg != null && lastMsg.direction == MessageDirection.IN) {
                            val title = resolveConversationTitle(next, convId)
                            val body = if (!lastMsg.senderName.isNullOrBlank() && convId.startsWith("ch:")) {
                                "${lastMsg.senderName}: ${lastMsg.text}"
                            } else {
                                lastMsg.text
                            }
                            MessageNotifier.notifyMessage(appContext, convId, title, body)
                        }
                    }
                }
            }
        }
    }

    private fun resolveConversationTitle(snap: SessionSnapshot, convId: String): String = when {
        convId.startsWith("ch:") -> {
            val idx = convId.removePrefix("ch:").toIntOrNull()
            snap.channels.find { it.index == idx }?.name?.ifBlank { "Канал $idx" } ?: "Канал"
        }
        convId.startsWith("c:") -> {
            val key = convId.removePrefix("c:")
            snap.contacts.find { it.publicKey.equals(key, ignoreCase = true) }?.name?.ifBlank { key.take(8) }
                ?: key.take(8)
        }
        else -> convId.removePrefix("p:").take(10).uppercase()
    }
}
