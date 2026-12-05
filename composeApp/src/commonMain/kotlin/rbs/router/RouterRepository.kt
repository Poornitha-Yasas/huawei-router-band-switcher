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
    val httpPort: Int = 80,
    val mode: ConnectionMode = ConnectionMode.AUTO,
    val username: String = "admin",
    val password: String = "",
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
    val capabilities: RouterCapabilities = RouterCapabilities(),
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
    private val routerDetector: (suspend (Int, Int) -> Pair<String, ConnectionMode>?)? = null,
    private val backendFactory: (Settings) -> RouterBackend,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val _state = MutableStateFlow(UiState(store.load()))
    val state: StateFlow<UiState> = _state.asStateFlow()

    private val gate = Mutex()
    private var backend: RouterBackend? = null
    private var onceDone = false
    private var lastSlow: TimeMark? = null
    private var pollJob: Job? = null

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
        val sameConnection = old.host == settings.host &&
            old.port == settings.port &&
            old.httpPort == settings.httpPort &&
            old.mode == settings.mode &&
            old.username == settings.username &&
            old.password == settings.password
        if (sameConnection) {
            _state.update { it.copy(settings = settings) }
            return
        }
        halt()
        scope.launch {
            gate.withLock {
                backend?.close()
                backend = null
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

    val canDetectRouter: Boolean get() = routerDetector != null

    suspend fun detectRouter(): Pair<String, ConnectionMode>? {
        val s = _state.value.settings
        return routerDetector?.invoke(s.port, s.httpPort)
    }

    fun applyBands(mask: ULong) = act { b -> b.setLteBands(mask, _state.value.status) }

    fun applyNrBands(bands: Set<Int>) = act { b -> b.setNrBands(bands, _state.value.status) }

    fun applyMode(mode: NetMode) = act { b -> b.setMode(mode, _state.value.status) }

    fun previewBandSwitch(mask: ULong): String =
        backend?.previewBandSwitch(mask) ?: RouterOps.previewBandSwitch(_state.value.settings.mode, mask)

    fun previewNrBandSwitch(bands: Set<Int>): String =
        backend?.previewNrBandSwitch(bands) ?: "Set 5G NR bands (${bands.sorted().joinToString("+") { "n$it" }})"

    fun previewModeSwitch(mode: NetMode): String =
        backend?.previewModeSwitch(mode) ?: RouterOps.previewModeSwitch(_state.value.settings.mode, mode)

    fun previewScan(): String =
        backend?.previewScan() ?: RouterOps.previewScan(_state.value.settings.mode)

    fun diagnostics(): String {
        val s = _state.value
        val st = s.status
        return buildString {
            appendLine("Host: ${s.settings.host} (mode=${s.settings.mode.name}, adbPort=${s.settings.port}, httpPort=${s.settings.httpPort})")
            appendLine("Connection: ${s.conn}")
            appendLine("Capabilities: ${s.capabilities}")
            appendLine("Model: ${st.model ?: "--"} | Firmware: ${st.firmware ?: "--"} | Cat: ${st.lteCat ?: "--"}")
            append(backend?.diagnostics() ?: "Backend: not connected")
        }
    }

    fun dismissAction() = _state.update { it.copy(lastAction = null) }

    fun scan() {
        if (_state.value.busy != null) return
        _state.update { it.copy(busy = Busy.SCANNING, scan = null, scanStatus = "Scanning…") }
        scope.launch {
            val (cells, status) = try {
                withBackend { it.scanCells() }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                emptyList<ScanCell>() to (e.message ?: e.toString())
            }
            _state.update { it.copy(busy = null, scan = cells, scanStatus = status) }
        }
    }

    private fun act(op: suspend (RouterBackend) -> Pair<ActionResult, RouterStatus>) {
        if (_state.value.busy != null) return
        _state.update { it.copy(busy = Busy.APPLYING, lastAction = null) }
        scope.launch {
            val result = try {
                val (res, status) = withBackend { op(it) }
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

    private suspend fun <T> withBackend(block: suspend (RouterBackend) -> T): T = gate.withLock {
        val b = backend ?: backendFactory(_state.value.settings).also { backend = it }
        try {
            block(b)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            b.close()
            backend = null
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
        val (status, caps) = withBackend { b ->
            var st = _state.value.status
            if (!onceDone) {
                st = b.readOnce(st)
                if (st.supported != null || st.model != null) onceDone = true
            }
            st = b.poll(st, includeSlow = slowDue)
            if (slowDue && st.cfg != null) lastSlow = TimeSource.Monotonic.markNow()
            st to b.capabilities
        }
        _state.update { s ->
            val sig = status.snapshot?.signal
            s.copy(
                conn = Conn.Online,
                status = status,
                capabilities = caps,
                history = (s.history + HistoryPoint(sig?.rsrp, sig?.sinr, sig?.rsrq)).takeLast(HISTORY),
            )
        }
    }

    companion object {
        const val HISTORY = 150
    }
}
