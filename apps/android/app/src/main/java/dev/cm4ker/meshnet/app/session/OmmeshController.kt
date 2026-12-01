package dev.cm4ker.meshnet.app.session

import android.content.Context
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import dev.cm4ker.meshnet.app.model.ChunkedMessageList
import dev.cm4ker.meshnet.app.model.MessageDirection
import dev.cm4ker.meshnet.app.model.MessageRecord
import dev.cm4ker.meshnet.app.model.PeerDataDelivery
import dev.cm4ker.meshnet.app.model.PeerDataPacket
import dev.cm4ker.meshnet.app.model.PeerDataRouteStatus
import dev.cm4ker.meshnet.app.model.PeerDataSendOptions
import dev.cm4ker.meshnet.app.model.PeerDataSendOutcome
import dev.cm4ker.meshnet.app.model.SessionSnapshot
import dev.cm4ker.meshnet.app.model.SessionStatus
import dev.cm4ker.meshnet.app.radio.BleDeviceInfo
import dev.cm4ker.meshnet.app.radio.BleScanner
import dev.cm4ker.meshnet.app.radio.BleTransport
import dev.cm4ker.meshnet.app.radio.DemoTransport
import dev.cm4ker.meshnet.app.radio.RadioTransport
import dev.cm4ker.meshnet.app.radio.TcpTransport
import dev.cm4ker.meshnet.app.routing.RoutingBackend
import dev.cm4ker.meshnet.app.routing.RoutingEngine
import dev.cm4ker.meshnet.app.service.MeshRelayService
import dev.cm4ker.meshnet.app.service.MessageNotifier
import dev.cm4ker.meshnet.app.text.CliCatalog
import dev.cm4ker.meshnet.app.text.SharedDomainText
import dev.cm4ker.meshnet.core.Session
import dev.cm4ker.meshnet.core.SessionAction
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.atomic.AtomicBoolean

data class LogEntry(
    val id: Long,
    val timestampMs: Long,
    val line: String
)

/**
 * Bridges the Rust UniFFI [Session] state machine with Android transports and Compose UI state.
 *
 * All Rust UniFFI calls and SQLite persistence run strictly single-threaded on a dedicated
 * background [HandlerThread] (`OmmeshSession`), keeping the Android UI main thread completely
 * free for locked 120fps Compose rendering even during 20K–50K message bursts.
 *
 * Updates apply O(1) incremental deltas to persistent [ChunkedMessageList]s and coalesce UI
 * snapshot emissions to 8ms (120Hz frame cadence).
 */
class OmmeshController(private val appContext: Context) : RoutingBackend {
    companion object {
        private const val TAG = "OmmeshNative"
        private const val BENCH_TAG = "OmmeshBench"
        private const val MAX_LOGS = 400
        private const val FRAME_BATCH_MAX = 256
        private const val UI_PUBLISH_INTERVAL_MS = 8L
        private const val UI_BURST_PUBLISH_INTERVAL_MS = 32L
        private const val NOTIFY_MIN_INTERVAL_MS = 1_000L
        private const val INIT_PAGE_SIZE = 4_000u
    }

    private val main = Handler(Looper.getMainLooper())
    private val sessionThread = HandlerThread("OmmeshSession").apply { start() }
    private val sessionHandler = Handler(sessionThread.looper)

    private val dbPath = File(appContext.filesDir, "ommesh_session.db").absolutePath
    @Volatile private var sessionRef: Session? = null

    private var transport: RadioTransport? = null
    private val timers = mutableMapOf<ULong, Runnable>()
    private var bleScanStopRunnable: Runnable? = null
    private var nextLogId = 1L

    // Owned exclusively by sessionHandler:
    private val messagesByConv = HashMap<String, ChunkedMessageList>()
    private val unreadByConv = HashMap<String, Int>()
    private var cachedMeta = SessionSnapshot()
    private var metaDirty = false
    private var uiDirty = false
    private val dirtyConversations = HashSet<String>()
    private var uiPublishScheduled = false
    private var lastUiPublishElapsed = 0L
    private val lastNotifyByConv = HashMap<String, Long>()
    private val pendingNotifyByConv = HashMap<String, MessageRecord>()

    private val pendingFrames = ConcurrentLinkedQueue<ByteArray>()
    private val drainScheduled = AtomicBoolean(false)

    private val convFlows = ConcurrentHashMap<String, MutableStateFlow<ChunkedMessageList>>()

    private val _snapshot = MutableStateFlow(SessionSnapshot())
    val snapshot: StateFlow<SessionSnapshot> = _snapshot.asStateFlow()

    val routing: RoutingEngine = RoutingEngine(this)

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

    private val _peerDataPackets = MutableSharedFlow<PeerDataPacket>(extraBufferCapacity = 64)
    val peerDataPackets: SharedFlow<PeerDataPacket> = _peerDataPackets.asSharedFlow()

    private val _peerDataDeliveries = MutableSharedFlow<PeerDataDelivery>(extraBufferCapacity = 64)
    val peerDataDeliveries: SharedFlow<PeerDataDelivery> = _peerDataDeliveries.asSharedFlow()

    init {
        sessionHandler.post { initSessionOnWorker() }
    }

    /**
     * Returns a per-conversation [StateFlow] of immutable [ChunkedMessageList] so an open chat
     * only recomposes when its own messages change (never on bursts in other conversations).
     */
    fun messagesFlow(conversationId: String): StateFlow<ChunkedMessageList> {
        return convFlows.computeIfAbsent(conversationId) { id ->
            val current = _snapshot.value.messages[id]
            MutableStateFlow(
                if (current is ChunkedMessageList) current
                else if (current != null) ChunkedMessageList.fromList(current)
                else ChunkedMessageList.EMPTY
            )
        }.asStateFlow()
    }

    private fun initSessionOnWorker() {
        val t0 = SystemClock.elapsedRealtime()
        val s = Session(dbPath, "Ommesh Android")
        sessionRef = s

        val metaJson = s.metaSnapshotJson()
        val restoredCount = reloadAllMessagesFromSession(s)
        val meta = SessionSnapshot.fromMetaJson(metaJson, emptyMap())
        cachedMeta = meta
        unreadByConv.clear()
        unreadByConv.putAll(meta.unread)
        publishUiNow()
        val elapsed = SystemClock.elapsedRealtime() - t0
        Log.i(BENCH_TAG, "Session opened in ${elapsed}ms ($restoredCount messages restored)")
    }

    private fun reloadAllMessagesFromSession(s: Session): Int {
        val grouped = HashMap<String, ArrayList<MessageRecord>>()
        var offset = 0u
        while (true) {
            val page = s.allMessagesPage(offset, INIT_PAGE_SIZE)
            if (page.isEmpty()) break
            for (ffi in page) {
                val rec = MessageRecord.fromFfi(ffi)
                grouped.getOrPut(rec.conversation) { ArrayList(64) }.add(rec)
            }
            offset += page.size.toUInt()
            if (page.size.toUInt() < INIT_PAGE_SIZE) break
        }
        val prevKeys = messagesByConv.keys.toList()
        messagesByConv.clear()
        for (k in prevKeys) dirtyConversations.add(k)
        for ((conv, list) in grouped) {
            messagesByConv[conv] = ChunkedMessageList.fromList(list)
            dirtyConversations.add(conv)
        }
        return offset.toInt()
    }

    private fun requireSession(): Session {
        return sessionRef ?: Session(dbPath, "Ommesh Android").also { sessionRef = it }
    }

    private fun appendLog(line: String) {
        main.post {
            val entry = LogEntry(nextLogId++, System.currentTimeMillis(), line)
            val current = _logs.value
            val next = if (current.size >= MAX_LOGS) {
                current.subList(current.size - MAX_LOGS + 1, current.size) + entry
            } else {
                current + entry
            }
            _logs.value = next
        }
    }

    fun clearLogs() {
        main.post { _logs.value = emptyList() }
    }

    fun startBleScan() {
        main.post {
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
    }

    fun stopBleScan() {
        main.post {
            bleScanStopRunnable?.let { main.removeCallbacks(it) }
            bleScanStopRunnable = null
            BleScanner.stopScan(appContext)
            _scanning.value = false
        }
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
        sessionHandler.post {
            disconnectOnWorker(null)
            transport = next
            _transportLabel.value = next.label
            _connecting.value = true
            appendLog("Подключение: ${next.label}")
            next.start(
                onConnected = {
                    sessionHandler.post {
                        if (transport !== next) return@post
                        _connecting.value = false
                        appendLog("Транспорт подключён: ${next.label}")
                        if (next !is DemoTransport) {
                            MeshRelayService.start(appContext, next.label)
                        }
                        executeOnWorker(requireSession().connect(System.currentTimeMillis()))
                    }
                },
                onFrame = { frame ->
                    pendingFrames.add(frame)
                    if (drainScheduled.compareAndSet(false, true)) {
                        sessionHandler.post { drainFramesOnWorker(next) }
                    }
                },
                onClosed = { reason ->
                    sessionHandler.post {
                        if (transport !== next) return@post
                        transport = null
                        pendingFrames.clear()
                        _transportLabel.value = null
                        _connecting.value = false
                        clearTimersOnWorker()
                        MeshRelayService.stop(appContext)
                        appendLog("Соединение закрыто${reason?.let { ": $it" } ?: ""}")
                        executeOnWorker(requireSession().disconnect(reason, System.currentTimeMillis()))
                    }
                }
            )
        }
    }

    private fun drainFramesOnWorker(expectedTransport: RadioTransport) {
        drainScheduled.set(false)
        if (transport !== expectedTransport) {
            pendingFrames.clear()
            return
        }
        val first = pendingFrames.poll() ?: return
        val second = pendingFrames.poll()
        val now = System.currentTimeMillis()
        val s = requireSession()
        if (second == null) {
            executeOnWorker(s.fromRadioBuffered(first, now))
        } else {
            val batch = ArrayList<ByteArray>(32)
            batch.add(first)
            batch.add(second)
            while (batch.size < FRAME_BATCH_MAX) {
                val next = pendingFrames.poll() ?: break
                batch.add(next)
            }
            executeOnWorker(s.fromRadioBatch(batch, now))
        }
        if (pendingFrames.isNotEmpty() && drainScheduled.compareAndSet(false, true)) {
            sessionHandler.post { drainFramesOnWorker(expectedTransport) }
        }
    }

    fun disconnect(reason: String? = null) {
        sessionHandler.post { disconnectOnWorker(reason) }
    }

    private fun disconnectOnWorker(reason: String?) {
        val current = transport
        transport = null
        pendingFrames.clear()
        _transportLabel.value = null
        _connecting.value = false
        clearTimersOnWorker()
        MeshRelayService.stop(appContext)
        current?.close()
        executeOnWorker(requireSession().disconnect(reason, System.currentTimeMillis()))
    }

    fun focus(conversationId: String?) {
        sessionHandler.post {
            executeOnWorker(requireSession().focus(conversationId))
        }
    }

    fun sendDirect(contactPubKeyHex: String, text: String) {
        sessionHandler.post {
            executeOnWorker(requireSession().sendDirect(contactPubKeyHex, text, System.currentTimeMillis()))
        }
    }

    fun sendChannel(channelIndex: Int, text: String) {
        sessionHandler.post {
            executeOnWorker(requireSession().sendChannel(channelIndex.toUByte(), text, System.currentTimeMillis()))
        }
    }

    fun sendReaction(conversationId: String, messageId: String, emoji: String) {
        sessionHandler.post {
            executeOnWorker(
                requireSession().sendReaction(
                    conversationId,
                    messageId,
                    emoji,
                    System.currentTimeMillis()
                )
            )
        }
    }

    fun clearUnreadReactions(conversationId: String) {
        sessionHandler.post {
            executeOnWorker(requireSession().clearUnreadReactions(conversationId))
        }
    }

    fun deleteMessage(conversationId: String, messageId: String) {
        sessionHandler.post {
            executeOnWorker(requireSession().deleteMessage(conversationId, messageId))
        }
    }

    fun retryMessage(conversationId: String, messageId: String, flood: Boolean = false) {
        sessionHandler.post {
            executeOnWorker(
                requireSession().retryMessage(conversationId, messageId, flood, System.currentTimeMillis())
            )
        }
    }

    fun addContactByKey(publicKeyHex: String, name: String, kind: Int = 1) {
        appendLog("Добавлен контакт: ${name.ifBlank { publicKeyHex.take(8) }}")
        sessionHandler.post {
            executeOnWorker(
                requireSession().addContactByKey(
                    publicKeyHex,
                    name,
                    kind.coerceIn(0, 255).toUByte(),
                    System.currentTimeMillis()
                )
            )
        }
    }

    fun addHeardContact(publicKeyHex: String, kind: Int = 1) {
        appendLog("Добавлен услышанный узел: ${publicKeyHex.take(8)}")
        sessionHandler.post {
            executeOnWorker(
                requireSession().addHeardContact(
                    publicKeyHex,
                    kind.coerceIn(0, 255).toUByte(),
                    System.currentTimeMillis()
                )
            )
        }
    }

    fun setContactFavourite(publicKeyHex: String, favourite: Boolean) {
        sessionHandler.post {
            executeOnWorker(
                requireSession().setContactFavourite(publicKeyHex, favourite, System.currentTimeMillis())
            )
        }
    }

    fun renameContact(publicKeyHex: String, name: String) {
        appendLog("Переименование узла ${publicKeyHex.take(8)}: $name")
        sessionHandler.post {
            executeOnWorker(
                requireSession().renameContact(publicKeyHex, name, System.currentTimeMillis())
            )
        }
    }

    fun shareContact(publicKeyHex: String) {
        appendLog("Отправка контакта в эфир: ${publicKeyHex.take(8)}")
        sessionHandler.post {
            executeOnWorker(requireSession().shareContact(publicKeyHex, System.currentTimeMillis()))
        }
    }

    fun resync() {
        appendLog("Повторная синхронизация с радио…")
        sessionHandler.post {
            executeOnWorker(requireSession().resync(System.currentTimeMillis()))
        }
    }

    fun setDevicePin(pin: Int) {
        appendLog(if (pin == 0) "Bluetooth PIN сброшен" else "Обновление Bluetooth PIN…")
        sessionHandler.post {
            executeOnWorker(
                requireSession().setDevicePin(pin.coerceIn(0, 999_999).toUInt(), System.currentTimeMillis())
            )
        }
    }

    fun sendTelemetryReq(publicKeyHex: String? = null) {
        sessionHandler.post {
            executeOnWorker(requireSession().sendTelemetryReq(publicKeyHex, System.currentTimeMillis()))
        }
    }

    fun sendStatusReq(publicKeyHex: String) {
        appendLog("Запрос статуса узла: ${publicKeyHex.take(8)}")
        sessionHandler.post {
            executeOnWorker(requireSession().sendStatusReq(publicKeyHex, System.currentTimeMillis()))
        }
    }

    fun sendNodeDiscover(filter: Int = 0x0F) {
        appendLog("Поиск узлов рядом…")
        sessionHandler.post {
            executeOnWorker(
                requireSession().sendNodeDiscover(filter.coerceIn(0, 255).toUByte(), System.currentTimeMillis())
            )
        }
    }

    fun stopNodeDiscover() {
        sessionHandler.post {
            executeOnWorker(requireSession().stopNodeDiscover())
        }
    }

    fun logout(publicKeyHex: String) {
        appendLog("Выход из узла: ${publicKeyHex.take(8)}")
        sessionHandler.post {
            executeOnWorker(requireSession().logout(publicKeyHex, System.currentTimeMillis()))
        }
    }

    fun exportHistoryJson(onResult: (String?) -> Unit) {
        sessionHandler.post {
            val json = requireSession().exportHistoryJson("Ommesh Android", System.currentTimeMillis())
            main.post { onResult(json) }
        }
    }

    fun restoreBackupJson(json: String, onDone: (Boolean) -> Unit = {}) {
        sessionHandler.post {
            val actions = requireSession().restoreBackupJson(json)
            val ok = actions.any { it is SessionAction.MessagesReloaded }
            executeOnWorker(actions)
            publishUiNow()
            main.post { onDone(ok) }
        }
    }

    fun cancelPeerData(peerPrefixHex: String, appId: Int, replaceKey: String? = null) {
        sessionHandler.post {
            executeOnWorker(
                requireSession().cancelPeerData(
                    peerPrefixHex,
                    appId.coerceIn(0, 65535).toUShort(),
                    replaceKey,
                    System.currentTimeMillis()
                )
            )
        }
    }

    fun sendAdvert(flood: Boolean) {
        appendLog(if (flood) "Анонс: на всю сеть (flood)" else "Анонс: рядом (zero-hop)")
        sessionHandler.post {
            executeOnWorker(requireSession().sendAdvert(flood, System.currentTimeMillis()))
        }
    }

    fun refreshBattery() {
        sessionHandler.post {
            executeOnWorker(requireSession().refreshBattery(System.currentTimeMillis()))
        }
    }

    fun refreshOwnReadings() {
        sessionHandler.post {
            val now = System.currentTimeMillis()
            val s = requireSession()
            executeOnWorker(s.refreshBattery(now))
            executeOnWorker(s.requestOwnStats(now))
            executeOnWorker(s.sendTelemetryReq(null, now))
        }
    }

    fun setAdvertName(name: String) {
        appendLog("Смена имени узла: $name")
        sessionHandler.post {
            executeOnWorker(requireSession().setAdvertName(name, System.currentTimeMillis()))
        }
    }

    fun setRadioParams(frequencyKhz: Int, bandwidthHz: Int, sf: Int, cr: Int, repeat: Boolean? = null) {
        appendLog("Параметры LoRa: ${frequencyKhz / 1000.0} МГц, SF$sf")
        sessionHandler.post {
            executeOnWorker(
                requireSession().setRadioParamsExt(
                    frequencyKhz.toUInt(),
                    bandwidthHz.toUInt(),
                    sf.toUByte(),
                    cr.toUByte(),
                    repeat,
                    System.currentTimeMillis()
                )
            )
        }
    }

    fun setPathHashMode(mode: Int) {
        appendLog("Хеш маршрута: ${mode + 1} Б")
        sessionHandler.post {
            executeOnWorker(requireSession().setPathHashMode(mode.toUByte(), System.currentTimeMillis()))
        }
    }

    fun setDefaultFloodScope(region: String?) {
        appendLog(if (region.isNullOrBlank()) "Регион радио сброшен" else "Регион радио: #$region")
        sessionHandler.post {
            executeOnWorker(
                requireSession().setDefaultFloodScope(
                    region?.trim()?.ifBlank { null },
                    System.currentTimeMillis()
                )
            )
        }
    }

    fun setTxPower(dbm: Int) {
        appendLog("Мощность передатчика: $dbm дБм")
        sessionHandler.post {
            executeOnWorker(requireSession().setTxPower(dbm.toByte(), System.currentTimeMillis()))
        }
    }

    fun setAdvertLatLon(lat: Double, lon: Double) {
        appendLog("Координаты радио: $lat, $lon")
        sessionHandler.post {
            executeOnWorker(requireSession().setAdvertLatLon(lat, lon, System.currentTimeMillis()))
        }
    }

    fun resetContactPath(publicKeyHex: String) {
        appendLog("Сброс маршрута: ${publicKeyHex.take(8)}")
        sessionHandler.post {
            executeOnWorker(requireSession().resetContactPath(publicKeyHex, System.currentTimeMillis()))
        }
    }

    override fun setFloodPinned(publicKeyHex: String, flood: Boolean) {
        appendLog(if (flood) "Закреплён flood: ${publicKeyHex.take(8)}" else "Снят flood: ${publicKeyHex.take(8)}")
        sessionHandler.post {
            executeOnWorker(
                requireSession().setFloodPinned(publicKeyHex, flood, System.currentTimeMillis())
            )
        }
    }

    override fun useLearnedRoutes(publicKeyHex: String) {
        appendLog("Автомаршрут: ${publicKeyHex.take(8)}")
        sessionHandler.post {
            executeOnWorker(
                requireSession().useLearnedRoutes(publicKeyHex, System.currentTimeMillis())
            )
        }
    }

    override fun setRouteReset(publicKeyHex: String, minutes: Int?, followDefault: Boolean) {
        sessionHandler.post {
            executeOnWorker(
                requireSession().setRouteReset(
                    publicKeyHex,
                    minutes?.toUInt(),
                    followDefault,
                    System.currentTimeMillis()
                )
            )
        }
    }

    override fun setRoutingDefaults(resetAfterMin: Int?, nodesToo: Boolean) {
        sessionHandler.post {
            executeOnWorker(
                requireSession().setRoutingDefaults(
                    resetAfterMin?.toUInt(),
                    nodesToo,
                    System.currentTimeMillis()
                )
            )
        }
    }

    fun sweepStaleRoutes() {
        sessionHandler.post {
            executeOnWorker(requireSession().sweepStaleRoutes(System.currentTimeMillis()))
        }
    }

    // ---- Rust RoutingEngine UniFFI Backend ----

    override fun routingOpenRoute(key: String, draft: List<String>?) {
        sessionHandler.post {
            executeOnWorker(requireSession().routingOpenRoute(key, draft, System.currentTimeMillis()))
        }
    }

    override fun routingEditRoute(key: String, draft: List<String>) {
        sessionHandler.post {
            executeOnWorker(requireSession().routingEditRoute(key, draft, System.currentTimeMillis()))
        }
    }

    override fun routingCancelRouteEdit() {
        sessionHandler.post {
            executeOnWorker(requireSession().routingCancelRouteEdit(System.currentTimeMillis()))
        }
    }

    override fun routingOpenSpan(from: String, to: String?) {
        sessionHandler.post {
            executeOnWorker(requireSession().routingOpenSpan(from, to, System.currentTimeMillis()))
        }
    }

    override fun routingOpenNeighbours(key: String, link: String?) {
        sessionHandler.post {
            executeOnWorker(requireSession().routingOpenNeighbours(key, link, System.currentTimeMillis()))
        }
    }

    override fun routingSetNeighbourLink(link: String?) {
        sessionHandler.post {
            executeOnWorker(requireSession().routingSetNeighbourLink(link, System.currentTimeMillis()))
        }
    }

    override fun routingSetNeighbourFilterJson(filterJson: String) {
        sessionHandler.post {
            executeOnWorker(requireSession().routingSetNeighbourFilterJson(filterJson, System.currentTimeMillis()))
        }
    }

    override fun routingSetNeighbourSort(order: String) {
        sessionHandler.post {
            executeOnWorker(requireSession().routingSetNeighbourSort(order, System.currentTimeMillis()))
        }
    }

    override fun routingCloseTool() {
        sessionHandler.post {
            executeOnWorker(requireSession().routingCloseTool(System.currentTimeMillis()))
        }
    }

    override fun routingCloseAllTools() {
        sessionHandler.post {
            executeOnWorker(requireSession().routingCloseAllTools(System.currentTimeMillis()))
        }
    }

    override fun routingSetRoute(key: String, hashes: List<String>, learnedAt: Long?) {
        sessionHandler.post {
            executeOnWorker(requireSession().routingSetRoute(key, hashes, learnedAt, System.currentTimeMillis()))
        }
    }

    override fun routingForgetRoute(key: String) {
        sessionHandler.post {
            executeOnWorker(requireSession().routingForgetRoute(key, System.currentTimeMillis()))
        }
    }

    override fun routingSetWay(key: String, way: String) {
        sessionHandler.post {
            executeOnWorker(requireSession().routingSetWay(key, way, System.currentTimeMillis()))
        }
    }

    override fun routingForgetWay(key: String) {
        sessionHandler.post {
            executeOnWorker(requireSession().routingForgetWay(key, System.currentTimeMillis()))
        }
    }

    override fun routingStopPing(key: String) {
        sessionHandler.post {
            executeOnWorker(requireSession().routingStopPing(key, System.currentTimeMillis()))
        }
    }

    override fun routingClearPing(key: String) {
        sessionHandler.post {
            executeOnWorker(requireSession().routingClearPing(key, System.currentTimeMillis()))
        }
    }

    override fun routingSettlePing(key: String, relays: List<String>) {
        sessionHandler.post {
            executeOnWorker(requireSession().routingSettlePing(key, relays, System.currentTimeMillis()))
        }
    }

    override fun routingSettleDirect(key: String) {
        sessionHandler.post {
            executeOnWorker(requireSession().routingSettleDirect(key, System.currentTimeMillis()))
        }
    }

    override fun routingPingOnce(key: String, direct: Boolean) {
        sessionHandler.post {
            executeOnWorker(requireSession().routingPingOnce(key, direct, System.currentTimeMillis()))
        }
    }

    override fun routingPing(key: String, via: List<String>?) {
        sessionHandler.post {
            executeOnWorker(requireSession().routingPing(key, via, System.currentTimeMillis()))
        }
    }

    override fun routingFindWayRound(key: String) {
        sessionHandler.post {
            executeOnWorker(requireSession().routingFindWayRound(key, System.currentTimeMillis()))
        }
    }

    override fun routingKeepLooking(key: String) {
        sessionHandler.post {
            executeOnWorker(requireSession().routingKeepLooking(key, System.currentTimeMillis()))
        }
    }

    override fun routingUndoFound(key: String) {
        sessionHandler.post {
            executeOnWorker(requireSession().routingUndoFound(key, System.currentTimeMillis()))
        }
    }

    override fun routingDiscover(key: String) {
        sessionHandler.post {
            executeOnWorker(requireSession().routingDiscover(key, System.currentTimeMillis()))
        }
    }

    override fun routingUndoDiscovery(key: String) {
        sessionHandler.post {
            executeOnWorker(requireSession().routingUndoDiscovery(key, System.currentTimeMillis()))
        }
    }

    override fun routingForgetDiscovery(key: String) {
        sessionHandler.post {
            executeOnWorker(requireSession().routingForgetDiscovery(key, System.currentTimeMillis()))
        }
    }

    override fun routingPingByMessage(key: String) {
        sessionHandler.post {
            executeOnWorker(requireSession().routingPingByMessage(key, System.currentTimeMillis()))
        }
    }

    override fun routingFetchAllNeighbours(key: String, force: Boolean) {
        sessionHandler.post {
            executeOnWorker(requireSession().routingFetchAllNeighbours(key, force, System.currentTimeMillis()))
        }
    }

    override fun routingOverlayJson(selectedProfileKey: String?, nowMs: Long, ru: Boolean): String {
        val s = sessionRef ?: return "{}"
        return s.routingOverlayJson(selectedProfileKey, nowMs, ru)
    }

    override fun routingRelayChoicesJson(
        prev: String,
        target: String,
        taken: List<String>,
        query: String,
        sizeBytes: Int,
        nowMs: Long
    ): String {
        val s = sessionRef ?: return "{}"
        return s.routingRelayChoicesJson(prev, target, taken, query, sizeBytes.toUInt(), nowMs)
    }

    override fun routingNeighbourRowsJson(hubKey: String, nowMs: Long, order: String): String {
        val s = sessionRef ?: return "[]"
        return s.routingNeighbourRowsJson(hubKey, nowMs, order)
    }

    fun removeContact(publicKeyHex: String) {
        appendLog("Удаление контакта: ${publicKeyHex.take(8)}")
        sessionHandler.post {
            executeOnWorker(requireSession().removeContact(publicKeyHex, System.currentTimeMillis()))
        }
    }

    fun setChannel(index: Int, name: String, secretHex: String? = null) {
        appendLog("Сохранение канала #$index: $name")
        sessionHandler.post {
            executeOnWorker(requireSession().setChannel(index.toUByte(), name, secretHex, System.currentTimeMillis()))
        }
    }

    fun rebootRadio() {
        appendLog("Перезагрузка радио…")
        sessionHandler.post {
            executeOnWorker(requireSession().rebootRadio(System.currentTimeMillis()))
        }
    }

    fun deleteConversation(conversationId: String) {
        sessionHandler.post {
            executeOnWorker(requireSession().deleteConversation(conversationId))
        }
    }

    fun sendLogin(publicKeyHex: String, password: String) {
        appendLog("Вход в узел: ${publicKeyHex.take(8)}")
        sessionHandler.post {
            executeOnWorker(requireSession().sendLogin(publicKeyHex, password, System.currentTimeMillis()))
        }
    }

    fun sendCli(publicKeyHex: String, command: String) {
        appendLog("CLI ${publicKeyHex.take(8)}: ${CliCatalog.maskSensitive(command)}")
        sessionHandler.post {
            executeOnWorker(requireSession().sendCli(publicKeyHex, command, System.currentTimeMillis()))
        }
    }

    fun runOwnCli(command: String) {
        appendLog("Radio CLI: ${CliCatalog.maskSensitive(command)}")
        sessionHandler.post {
            executeOnWorker(requireSession().runOwnCli(command, System.currentTimeMillis()))
        }
    }

    fun clearConsole(publicKeyHex: String) {
        sessionHandler.post {
            executeOnWorker(requireSession().clearConsole(publicKeyHex))
        }
    }

    fun sendPeerData(
        peerPrefixHex: String,
        appId: Int,
        payload: ByteArray,
        options: PeerDataSendOptions = PeerDataSendOptions(),
        onResult: (Result<PeerDataSendOutcome>) -> Unit = {}
    ) {
        sessionHandler.post {
            val res = requireSession().sendPeerData(
                peerPrefixHex = peerPrefixHex,
                appId = appId.toUShort(),
                payload = payload,
                retry = options.retry,
                maxAttempts = options.maxAttempts?.coerceIn(1, 255)?.toUByte(),
                replaceKey = options.replaceKey,
                directOnly = options.directOnly,
                nowMs = System.currentTimeMillis()
            )
            if (res.actions.isNotEmpty()) {
                executeOnWorker(res.actions)
            }
            val pktId = res.packetId
            val err = res.error
            main.post {
                if (pktId != null && err == null) {
                    onResult(
                        Result.success(
                            PeerDataSendOutcome(
                                packetId = pktId,
                                flood = res.flood,
                                estTimeoutMs = res.estTimeoutMs.toLong(),
                                queued = res.queued,
                                coalesced = res.coalesced
                            )
                        )
                    )
                } else {
                    onResult(Result.failure(IllegalStateException(err ?: "peerData send failed")))
                }
            }
        }
    }

    fun peerDataRouteStatus(peerPrefixHex: String): PeerDataRouteStatus? {
        val s = sessionRef ?: return null
        val r = s.peerDataRouteStatus(peerPrefixHex, System.currentTimeMillis()) ?: return null
        return PeerDataRouteStatus(
            contactKey = r.contactKey,
            peerPrefix = r.peerPrefix,
            mode = r.mode,
            hops = r.hops?.toInt(),
            manual = r.manual,
            healthy = r.healthy,
            floodCooldownRemainingMs = r.floodCooldownRemainingMs.toLong(),
            queuedCount = r.queuedCount.toInt(),
            airtimeWaitMs = r.airtimeWaitMs.toLong(),
            channelBusy = r.channelBusy
        )
    }

    /**
     * Stress-tests the full production binary protocol -> Rust MeshSession -> SQLite -> UniFFI ->
     * ChunkedMessageList -> Compose pipeline with [count] messages in [burstSize] waves.
     * Logs per-5K timings under [BENCH_TAG] to prove O(1) linear scaling (no quadratic slowdown).
     */
    fun injectStressBurst(count: Int, channelIndex: Int = 0, burstSize: Int = 250) {
        sessionHandler.post {
            val s = requireSession()
            if (cachedMeta.status != SessionStatus.READY) {
                sessionHandler.postDelayed({ injectStressBurst(count, channelIndex, burstSize) }, 150)
                return@post
            }
            val senders = arrayOf("Alice", "Bob (bike)", "Marksa", "PMK-3", "Dmitry", "Elena")
            dev.cm4ker.meshnet.app.text.LinkPreviewStore.seedStressRichPreviews()
            val samples = arrayOf(
                // 0: plain EN
                "Signal report from the ridge: SNR +7.5 dB, clear copy on 869.525",
                // 1: image preview (PICTURE card with 480x300 bitmap)
                "Снял мачту ретранслятора на гребне https://img.ommesh.ru/tower-ridge.jpg",
                // 2: exact geotag with OSM mini-map + pin + distance/bearing
                "55.0110, 73.3820 Точка ретранслятора на холме",
                // 3: formatted markdown + code + mention + spoiler
                "@[Alice] перешёл на **SF11 CR5**, проверь `get radio` и ||резервный канал||",
                // 4: web link with PAGE preview + thumbnail
                "Описание модуляции LoRa для новичков: https://en.wikipedia.org/wiki/LoRa",
                // 5: approximate geotag (~) with OSM mini-map + dashed 1km circle
                "~54.9880, 73.3510 В районе парка, слышно отлично",
                // 6: second image preview (480x320 bitmap)
                "Антенна 869 МГц на закате https://img.ommesh.ru/antenna-sunset.webp",
                // 7: quote / reply
                ">Signal report from the ridge\nПринято! У меня +9.2 дБ и 0 потерь",
                // 8: video PAGE preview (large bitmap + duration badge)
                "Записал полевой тест на 28 км https://video.ommesh.ru/field-test-sf11",
                // 9: file attachment preview card (GPX)
                "Актуальная карта ретрансляторов https://files.ommesh.ru/omsk-repeaters-2026.gpx",
                // 10: third geotag coordinate
                "54.9350, 73.3890 Маркса, питание 4.12 В",
                // 11: solo jumbo emoji
                "📡"
            )
            val baseSec = (System.currentTimeMillis() / 1000L).toInt() - count
            val totalStart = SystemClock.elapsedRealtime()
            var windowStart = totalStart
            var sent = 0

            // Kick SyncNextMessage via PUSH_MSG_WAITING if idle; if initial sync is still draining, retry shortly
            val kickActions = s.fromRadio(byteArrayOf(0x83.toByte()), System.currentTimeMillis())
            if (kickActions.none { it is SessionAction.SendFrame }) {
                sessionHandler.postDelayed({ injectStressBurst(count, channelIndex, burstSize) }, 150)
                return@post
            }
            ackWritesSync(s, kickActions)

            while (sent < count) {
                val wave = minOf(burstSize, count - sent)
                val nowMs = System.currentTimeMillis()
                val addedBatch = ArrayList<MessageRecord>(wave)
                var latestUnread: Pair<String, Int>? = null
                for (i in 0 until wave) {
                    val idx = sent + i
                    val sender = senders[idx % senders.size]
                    val rawSample = samples[idx % samples.size]
                    // Keep solo emoji & geotag wire-lines cleanly parseable while tagging sequence #
                    val body = if (rawSample == "📡") rawSample else "$rawSample (#${idx + 1})"
                    val frame = buildChannelMsgFrame(
                        channelIndex = channelIndex,
                        hops = idx % 3,
                        snrQuarter = 20 + (idx % 16),
                        tsSec = baseSec + idx,
                        text = "$sender: $body"
                    )
                    val actions = s.fromRadioBuffered(frame, nowMs + i)
                    for (action in actions) {
                        when (action) {
                            is SessionAction.SendFrame -> {
                                s.writeDone(action.writeId, true, null, nowMs + i)
                            }
                            is SessionAction.MessageAdded -> {
                                addedBatch.add(MessageRecord.fromFfi(action.message))
                            }
                            is SessionAction.UnreadChanged -> {
                                latestUnread = action.conversation to action.count.toInt()
                            }
                            else -> {}
                        }
                    }
                }
                if (addedBatch.isNotEmpty()) {
                    val conv = "ch:$channelIndex"
                    val cur = messagesByConv[conv] ?: ChunkedMessageList.EMPTY
                    messagesByConv[conv] = cur.appendAll(addedBatch)
                    dirtyConversations.add(conv)
                    uiDirty = true
                }
                latestUnread?.let { (conv, cnt) ->
                    if (cnt <= 0) unreadByConv.remove(conv) else unreadByConv[conv] = cnt
                    uiDirty = true
                }
                scheduleUiPublishOnWorker(burst = true)

                sent += wave
                if (sent % 5_000 == 0 || sent == count) {
                    val now = SystemClock.elapsedRealtime()
                    val stepMs = now - windowStart
                    val totalMs = now - totalStart
                    Log.i(
                        BENCH_TAG,
                        "BURST progress: $sent/$count msgs | last_step=${stepMs}ms | total=${totalMs}ms | avg=${String.format("%.2f", totalMs.toDouble() / sent)}ms/msg"
                    )
                    windowStart = now
                }
            }
            // Flush any buffered SQLite writes and terminate SyncNextMessage loop cleanly
            s.flushDb()
            val endActions = s.fromRadio(byteArrayOf(0x0A), System.currentTimeMillis())
            executeOnWorker(endActions)
            publishUiNow()
            val totalElapsed = SystemClock.elapsedRealtime() - totalStart
            val convTotal = messagesByConv["ch:$channelIndex"]?.size ?: 0
            Log.i(
                BENCH_TAG,
                "BURST DONE: injected=$count in ${totalElapsed}ms (conv ch:$channelIndex total=$convTotal msgs)"
            )
        }
    }

    private fun ackWritesSync(s: Session, actions: List<SessionAction>) {
        val now = System.currentTimeMillis()
        for (a in actions) {
            if (a is SessionAction.SendFrame) {
                s.writeDone(a.writeId, true, null, now)
            }
        }
    }

    private fun buildChannelMsgFrame(
        channelIndex: Int,
        hops: Int,
        snrQuarter: Int,
        tsSec: Int,
        text: String
    ): ByteArray {
        val out = ByteArrayOutputStream(text.length + 16)
        out.write(0x11) // RESP_CHANNEL_MSG_RECV_V3
        out.write(snrQuarter)
        out.write(0)
        out.write(0)
        out.write(channelIndex)
        out.write(hops)
        out.write(0) // TXT_TYPE_PLAIN
        val tsBuf = ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(tsSec).array()
        out.write(tsBuf)
        out.write(text.toByteArray(Charsets.UTF_8))
        return out.toByteArray()
    }

    fun shutdown() {
        stopBleScan()
        disconnect(null)
    }

    private fun clearTimersOnWorker() {
        for (r in timers.values) sessionHandler.removeCallbacks(r)
        timers.clear()
    }

    private fun executeOnWorker(actions: List<SessionAction>) {
        var addedByConv: HashMap<String, ArrayList<MessageRecord>>? = null
        var anyStateDirty = false

        for (action in actions) {
            when (action) {
                is SessionAction.SendFrame -> {
                    val active = transport
                    val writeId = action.writeId
                    if (active == null) {
                        executeOnWorker(
                            requireSession().writeDone(
                                writeId,
                                false,
                                "No active transport",
                                System.currentTimeMillis()
                            )
                        )
                    } else {
                        active.writeFrame(action.frame) { ok, err ->
                            sessionHandler.post {
                                if (transport !== active) return@post
                                executeOnWorker(
                                    requireSession().writeDone(
                                        writeId,
                                        ok,
                                        err,
                                        System.currentTimeMillis()
                                    )
                                )
                            }
                        }
                    }
                }
                is SessionAction.SetTimer -> {
                    val timerId = action.timerId
                    timers.remove(timerId)?.let { sessionHandler.removeCallbacks(it) }
                    val runnable = Runnable {
                        timers.remove(timerId)
                        executeOnWorker(requireSession().timeout(timerId, System.currentTimeMillis()))
                    }
                    timers[timerId] = runnable
                    sessionHandler.postDelayed(runnable, action.millis.toLong())
                }
                is SessionAction.CancelTimer -> {
                    timers.remove(action.timerId)?.let { sessionHandler.removeCallbacks(it) }
                }
                is SessionAction.MetaChanged -> {
                    metaDirty = true
                    anyStateDirty = true
                }
                is SessionAction.RoutingChanged -> {
                    routing.publishFromRustJson(requireSession().routingSnapshotJson())
                }
                is SessionAction.StateChanged -> {
                    anyStateDirty = true
                }
                is SessionAction.MessageAdded -> {
                    val rec = MessageRecord.fromFfi(action.message)
                    val map = addedByConv ?: HashMap<String, ArrayList<MessageRecord>>(4).also {
                        addedByConv = it
                    }
                    map.getOrPut(rec.conversation) { ArrayList(4) }.add(rec)
                    if (rec.direction == MessageDirection.IN && cachedMeta.status == SessionStatus.READY) {
                        pendingNotifyByConv[rec.conversation] = rec
                    }
                    anyStateDirty = true
                }
                is SessionAction.MessageUpdated -> {
                    val rec = MessageRecord.fromFfi(action.message)
                    // Flush pending adds for this conv first if any
                    addedByConv?.remove(rec.conversation)?.let { pending ->
                        val cur = messagesByConv[rec.conversation] ?: ChunkedMessageList.EMPTY
                        messagesByConv[rec.conversation] = cur.appendAll(pending)
                    }
                    val cur = messagesByConv[rec.conversation] ?: ChunkedMessageList.EMPTY
                    messagesByConv[rec.conversation] = cur.updateByIdFromEnd(rec)
                    dirtyConversations.add(rec.conversation)
                    anyStateDirty = true
                }
                is SessionAction.MessageDeleted -> {
                    addedByConv?.get(action.conversation)?.removeAll { it.id == action.messageId }
                    val cur = messagesByConv[action.conversation]
                    if (cur != null) {
                        val next = cur.removeById(action.messageId)
                        if (next.isEmpty()) messagesByConv.remove(action.conversation) else messagesByConv[action.conversation] = next
                        dirtyConversations.add(action.conversation)
                    }
                    anyStateDirty = true
                }
                is SessionAction.MessagesReloaded -> {
                    addedByConv?.clear()
                    reloadAllMessagesFromSession(requireSession())
                    metaDirty = true
                    anyStateDirty = true
                }
                is SessionAction.ConversationCleared -> {
                    addedByConv?.remove(action.conversation)
                    messagesByConv.remove(action.conversation)
                    dirtyConversations.add(action.conversation)
                    anyStateDirty = true
                }
                is SessionAction.UnreadChanged -> {
                    val count = action.count.toInt()
                    if (count <= 0) {
                        unreadByConv.remove(action.conversation)
                        pendingNotifyByConv.remove(action.conversation)
                    } else {
                        unreadByConv[action.conversation] = count
                    }
                    anyStateDirty = true
                }
                is SessionAction.PeerDataReceived -> {
                    val p = action.packet
                    _peerDataPackets.tryEmit(
                        PeerDataPacket(
                            senderPrefix = p.senderPrefix,
                            appId = p.appId.toInt(),
                            payload = p.payload,
                            timestamp = p.timestamp.toLong(),
                            snr = p.snr,
                            hops = p.hops?.toInt()
                        )
                    )
                }
                is SessionAction.PeerDataDelivery -> {
                    val u = action.update
                    _peerDataDeliveries.tryEmit(
                        PeerDataDelivery(
                            packetId = u.packetId,
                            appId = u.appId.toInt(),
                            peerPrefix = u.peerPrefix,
                            status = u.status,
                            attempt = u.attempt.toInt(),
                            flood = u.flood,
                            estTimeoutMs = u.estTimeoutMs?.toLong(),
                            rttMs = u.rttMs?.toLong(),
                            retryAfterMs = u.retryAfterMs?.toLong(),
                            reason = u.reason,
                            error = u.error
                        )
                    )
                }
                is SessionAction.Log -> {
                    Log.i(TAG, action.line)
                    appendLog(action.line)
                }
            }
        }

        addedByConv?.forEach { (conv, list) ->
            val cur = messagesByConv[conv] ?: ChunkedMessageList.EMPTY
            messagesByConv[conv] = cur.appendAll(list)
            dirtyConversations.add(conv)
        }

        if (anyStateDirty) {
            uiDirty = true
            scheduleUiPublishOnWorker()
        }
    }

    private fun scheduleUiPublishOnWorker(burst: Boolean = false) {
        if (uiPublishScheduled) return
        val interval = if (burst) UI_BURST_PUBLISH_INTERVAL_MS else UI_PUBLISH_INTERVAL_MS
        val now = SystemClock.elapsedRealtime()
        val elapsed = now - lastUiPublishElapsed
        if (elapsed >= interval) {
            publishUiNow()
        } else {
            uiPublishScheduled = true
            sessionHandler.postDelayed(publishUiRunnable, interval - elapsed)
        }
    }

    private val publishUiRunnable = Runnable {
        uiPublishScheduled = false
        if (uiDirty) publishUiNow()
    }

    private fun publishUiNow() {
        uiDirty = false
        lastUiPublishElapsed = SystemClock.elapsedRealtime()

        // Ensure any buffered SQLite writes are committed within <= 8-32ms
        sessionRef?.flushDb()

        val prevStatus = cachedMeta.status
        if (metaDirty) {
            metaDirty = false
            val s = sessionRef
            if (s != null) {
                cachedMeta = SessionSnapshot.fromMetaJson(s.metaSnapshotJson(), emptyMap())
                unreadByConv.clear()
                unreadByConv.putAll(cachedMeta.unread)
            }
        }

        // Shallow-copy map of conversation keys (~10 entries) referencing immutable ChunkedMessageLists
        val messagesSnapshot = HashMap<String, List<MessageRecord>>(messagesByConv.size)
        for ((k, v) in messagesByConv) {
            messagesSnapshot[k] = v
        }
        val unreadSnapshot = HashMap<String, Int>(unreadByConv)

        val next = cachedMeta.copy(
            messages = messagesSnapshot,
            unread = unreadSnapshot
        )

        // Update only changed per-conversation flows
        for (conv in dirtyConversations) {
            val flow = convFlows[conv]
            if (flow != null) {
                flow.value = messagesByConv[conv] ?: ChunkedMessageList.EMPTY
            }
        }
        dirtyConversations.clear()

        _snapshot.value = next

        // Rate-limited, burst-coalesced notifications
        if (prevStatus == SessionStatus.READY && next.status == SessionStatus.READY && pendingNotifyByConv.isNotEmpty()) {
            val now = SystemClock.elapsedRealtime()
            val it = pendingNotifyByConv.entries.iterator()
            while (it.hasNext()) {
                val (convId, lastMsg) = it.next()
                it.remove()
                if (next.focused == convId) continue
                if ((unreadSnapshot[convId] ?: 0) <= 0) continue
                val lastAt = lastNotifyByConv[convId] ?: 0L
                if (now - lastAt < NOTIFY_MIN_INTERVAL_MS) continue
                lastNotifyByConv[convId] = now
                val title = resolveConversationTitle(next, convId)
                val decodedText = SharedDomainText.decodeLookalikes(lastMsg.text)
                val body = if (!lastMsg.senderName.isNullOrBlank() && convId.startsWith("ch:")) {
                    "${lastMsg.senderName}: $decodedText"
                } else {
                    decodedText
                }
                MessageNotifier.notifyMessage(
                    context = appContext,
                    conversationId = convId,
                    title = title,
                    body = body,
                    selfName = next.selfInfo?.name
                )
            }
        } else {
            pendingNotifyByConv.clear()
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
