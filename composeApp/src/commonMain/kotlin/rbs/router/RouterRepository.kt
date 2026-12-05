package rbs.router

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import rbs.at.AtCommands
import rbs.at.AtParser
import rbs.at.BandMask
import rbs.model.HistoryPoint
import rbs.model.NetMode
import rbs.model.ScanCell
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeMark
import kotlin.time.TimeSource

enum class ThemeMode(val label: String) { SYSTEM("System"), LIGHT("Light"), DARK("Dark") }

data class Settings(
    val host: String = "192.168.9.1",
    val port: Int = 5555,
    val pollSec: Int = 2,
    val presets: List<ULong> = DEFAULT_PRESETS,
    val confirmQuick: Boolean = true,
    val simpleView: Boolean = true,
    val theme: ThemeMode = ThemeMode.SYSTEM,
) {
    companion object {
        const val PRESETS_KEY = "presets_v2"
        val DEFAULT_PRESETS: List<ULong> = listOf(1, 3, 5, 38, 40).map { BandMask.mask(listOf(it)) }

        fun encodePresets(list: List<ULong>): String = list.joinToString(",") { BandMask.hex(it) }

        fun decodePresets(s: String?): List<ULong> =
            s?.split(',')?.mapNotNull { BandMask.parse(it) }?.filter { it != 0uL }?.distinct() ?: DEFAULT_PRESETS
    }
}

interface SettingsStore {
    fun load(): Settings
    fun save(settings: Settings)
}

sealed interface Conn {
    data object Connecting : Conn
    data object Online : Conn
    data class Failed(val message: String) : Conn
}

enum class Busy { APPLYING, SCANNING }

data class UiState(
    val settings: Settings,
    val conn: Conn = Conn.Connecting,
    val status: RouterStatus = RouterStatus(),
    val history: List<HistoryPoint> = emptyList(),
    val busy: Busy? = null,
    val lastAction: ActionResult? = null,
    val scan: List<ScanCell>? = null,
    val scanStatus: String? = null,
) {
    val snapshot get() = status.snapshot
    val operator get() = status.operator
    val cfg get() = status.cfg
    val supported get() = status.supported
    val lteCat get() = status.lteCat
    val supportedMask: ULong get() = status.supported?.lteMask ?: 0uL
}

class RouterRepository(
    private val store: SettingsStore,
    private val transportFactory: (Settings) -> RouterTransport,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val _state = MutableStateFlow(UiState(store.load()))
    val state: StateFlow<UiState> = _state.asStateFlow()

    private val gate = Mutex()
    private var client: AtClient? = null
    private var pollJob: Job? = null
    private var onceDone = false
    private var lastSlow: TimeMark? = null

    private val owners = mutableSetOf<String>()

    @kotlin.concurrent.Volatile
    private var fast = false

    fun setFast(on: Boolean) {
        fast = on
    }

    fun start(owner: String = "main") {
        synchronized(owners) { owners += owner }
        ensurePolling()
    }

    fun stop(owner: String = "main") {
        val halt = synchronized(owners) {
            owners -= owner
            owners.isEmpty()
        }
        if (halt) halt()
    }

    private fun hasOwners(): Boolean = synchronized(owners) { owners.isNotEmpty() }

    private fun ensurePolling() {
        if (pollJob?.isActive == true) return
        pollJob = scope.launch { loop() }
    }

    private fun halt() {
        pollJob?.cancel()
        pollJob = null
    }

    fun updateSettings(settings: Settings) {
        val old = _state.value.settings
        store.save(settings)
        if (old.host == settings.host && old.port == settings.port) {
            _state.update { it.copy(settings = settings) }
            return
        }
        halt()
        scope.launch {
            gate.withLock {
                client?.close()
                client = null
                RouterProfileCache.invalidate("${old.host.trim()}:${old.port}")
                RouterProfileCache.invalidate("${settings.host.trim()}:${settings.port}")
                onceDone = false
                lastSlow = null
            }
            _state.update { UiState(settings = settings) }
            if (hasOwners()) ensurePolling()
        }
    }

    fun updatePresets(presets: List<ULong>) = updateSettings(_state.value.settings.copy(presets = presets.distinct()))

    fun setConfirmQuick(value: Boolean) = updateSettings(_state.value.settings.copy(confirmQuick = value))

    fun setSimpleView(value: Boolean) = updateSettings(_state.value.settings.copy(simpleView = value))

    fun setTheme(value: ThemeMode) = updateSettings(_state.value.settings.copy(theme = value))

    fun refreshConfig() {
        lastSlow = null
        onceDone = false
    }

    fun applyBands(mask: ULong) = act(AtCommands.setLteBands(mask))

    fun applyMode(mode: NetMode) = act(AtCommands.setMode(mode))

    fun dismissAction() = _state.update { it.copy(lastAction = null) }

    fun scan() {
        if (_state.value.busy != null) return
        _state.update { it.copy(busy = Busy.SCANNING, scan = null, scanStatus = "Scanning…") }
        scope.launch {
            val (cells, status) = try {
                val r = withClient { it.query(listOf(AtCommands.SCAN), perCommandSec = 90, totalSec = 100) }
                val reply = r[AtCommands.SCAN]
                val list = reply?.lines.orEmpty().map { AtParser.netscan(it) }
                list to when {
                    reply == null -> "No reply"
                    reply.ok -> "${list.size} cell(s) found"
                    reply.status == null -> "Timed out"
                    else -> "Router replied ${reply.status}"
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                emptyList<ScanCell>() to (e.message ?: e.toString())
            }
            _state.update { it.copy(busy = null, scan = cells, scanStatus = status) }
        }
    }

    private fun act(command: String) {
        if (_state.value.busy != null) return
        _state.update { it.copy(busy = Busy.APPLYING, lastAction = null) }
        scope.launch {
            val result = try {
                val (res, status) = withClient { RouterOps.write(it, command, _state.value.status) }
                _state.update { it.copy(status = status) }
                res
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                ActionResult(false, e.message ?: e.toString())
            }
            _state.update { it.copy(busy = null, lastAction = result) }
        }
    }

    private suspend fun <T> withClient(block: suspend (AtClient) -> T): T = gate.withLock {
        val c = client ?: AtClient(transportFactory(_state.value.settings)).also { client = it }
        try {
            block(c)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            c.close()
            client = null
            throw e
        }
    }

    private suspend fun loop() {
        while (scope.isActive) {
            val ok = try {
                pollOnce()
                true
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                _state.update { it.copy(conn = Conn.Failed(e.message ?: e::class.simpleName ?: "error")) }
                false
            }
            delay(if (!ok) 3.seconds else if (fast) 700.milliseconds else _state.value.settings.pollSec.coerceAtLeast(1).seconds)
        }
    }

    private suspend fun pollOnce() {
        val slowDue = lastSlow?.let { it.elapsedNow() > 30.seconds } ?: true
        val commands = buildList {
            if (!onceDone) addAll(AtCommands.ONCE)
            addAll(AtCommands.POLL)
            if (slowDue) addAll(AtCommands.SLOW)
        }
        val r = withClient { it.query(commands) }
        if (!onceDone && r[AtCommands.ONCE.first()]?.ok == true) onceDone = true
        if (slowDue && r[AtCommands.READ_CFG]?.ok == true) lastSlow = TimeSource.Monotonic.markNow()
        _state.update { s ->
            val status = StatusReader.merge(s.status, r)
            val sig = status.snapshot?.signal
            s.copy(
                conn = Conn.Online,
                status = status,
                history = (s.history + HistoryPoint(sig?.rsrp, sig?.sinr, sig?.rsrq)).takeLast(HISTORY),
            )
        }
    }

    companion object {
        const val HISTORY = 150
    }
}
