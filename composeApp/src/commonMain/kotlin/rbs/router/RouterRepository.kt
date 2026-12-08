package rbs.router

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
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
import rbs.model.CellSource
import rbs.model.CellTarget
import rbs.model.Rat
import rbs.model.ScanCell
import rbs.model.SeenCell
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
    val telnetUser: String = "root",
    val telnetPassword: String = "",
    val pollSec: Int = 2,
    val presets: List<ULong> = DEFAULT_PRESETS,
    val confirmQuick: Boolean = true,
    val simpleView: Boolean = true,
    val theme: ThemeMode = ThemeMode.SYSTEM,
    val cell: CellPrefs = CellPrefs(),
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

class RepoServices(
    val clock: () -> Long = { MonoClock.now() },
    val internetCheck: (suspend () -> Boolean)? = null,
    val towerLookup: (suspend (SeenCell, CellPrefs) -> TowerFix?)? = null,
    val onGuardEvent: (GuardEvent) -> Unit = {},
    val settleMs: Long = 3_000,
)

private object MonoClock {
    private val start = TimeSource.Monotonic.markNow()
    fun now(): Long = start.elapsedNow().inWholeMilliseconds
}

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
    val cells: List<SeenCell> = emptyList(),
    val sweep: String? = null,
    val guardStatus: String = "Off",
    val guardEvents: List<GuardEvent> = emptyList(),
    val access: String? = null,
    val now: Long = 0L,
) {
    val servingKey: String? get() = cells.firstOrNull { it.serving && it.rat == Rat.LTE }?.key ?: cells.firstOrNull { it.serving }?.key
    val canFindTowers: Boolean get() = capabilities.canLockBands || capabilities.canScanCells || capabilities.canScanNeighbours
    val canLockTower: Boolean get() = capabilities.canLockCell || capabilities.canLockBands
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
    private val services: RepoServices = RepoServices(),
    private val backendFactory: (Settings) -> RouterBackend,
) : BackendSession {
    private val guard = CellGuard()
    private var internetFailures = 0
    private var lastNetCheck = 0L
    private var wasOffline = false
    private var lookupBusy = false
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val _state = MutableStateFlow(UiState(store.load()))
    val state: StateFlow<UiState> = _state.asStateFlow()

    private val gate = Mutex()
    private var backend: RouterBackend? = null
    private var onceDone = false
    private var lastSlow: TimeMark? = null
    private var pollJob: Job? = null

    @kotlin.concurrent.Volatile
    private var generation = 0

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

    fun hasOwners(): Boolean = synchronized(owners) { owners.isNotEmpty() }

    override suspend fun <T> use(block: suspend (RouterBackend) -> T): T {
        val r = withBackend(block)
        refreshConfig()
        return r
    }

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
            old.password == settings.password &&
            old.telnetUser == settings.telnetUser &&
            old.telnetPassword == settings.telnetPassword
        if (sameConnection) {
            _state.update { it.copy(settings = settings) }
            return
        }
        halt()
        scope.launch {
            gate.withLock {
                generation++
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

    fun previewCellLock(target: CellTarget): String =
        backend?.previewCellLock(target) ?: "Lock to cell PCI ${target.pci} on channel ${target.arfcn}"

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
            val now = services.clock()
            _state.update { it.copy(busy = null, scan = cells, scanStatus = status, cells = CellFinder.merge(it.cells, CellFinder.fromScan(cells, now))) }
        }
    }

    private fun act(op: suspend (RouterBackend) -> Pair<ActionResult, RouterStatus>) {
        if (_state.value.busy != null) return
        _state.update { it.copy(busy = Busy.APPLYING, lastAction = null) }
        scope.launch {
            val result = try {
                val gen = generation
                val (res, status) = withBackend { op(it) }
                if (gen == generation) _state.update { it.copy(status = status) }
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
                wasOffline = true
                runCatching { guardTick(services.clock(), online = false) }
                false
            }
            delay(if (!ok) 3.seconds else if (fast) 700.milliseconds else _state.value.settings.pollSec.coerceAtLeast(1).seconds)
        }
    }

    private suspend fun pollOnce() {
        val slowDue = lastSlow?.let { it.elapsedNow() > 30.seconds } ?: true
        val gen = generation
        val (status, caps) = withBackend { b ->
            if (gen != generation) return@withBackend null
            var st = _state.value.status
            if (!onceDone) {
                st = b.readOnce(st)
                if (st.supported != null || st.model != null) onceDone = true
            }
            st = b.poll(st, includeSlow = slowDue)
            if (slowDue && st.cfg != null) lastSlow = TimeSource.Monotonic.markNow()
            st to b.capabilities
        } ?: return
        val now = services.clock()
        _state.update { s ->
            if (gen != generation) return@update s
            val sig = status.snapshot?.signal
            s.copy(
                conn = Conn.Online,
                status = status,
                capabilities = caps,
                history = (s.history + HistoryPoint(sig?.rsrp, sig?.sinr, sig?.rsrq)).takeLast(HISTORY),
                cells = CellFinder.observe(s.cells, status, now),
                now = now,
            )
        }
        afterPoll(now)
    }

    private suspend fun afterPoll(now: Long) {
        val s = _state.value
        val prefs = s.settings.cell
        if (wasOffline) {
            wasOffline = false
            val lock = prefs.lock
            if (lock != null && !prefs.lockSoft && s.capabilities.canLockCell && s.servingKey != lock.key) {
                event(now, "Router came back; setting the tower lock again")
                runCatching { withBackend { it.lockCell(lock, _state.value.status) } }
            }
        }
        val check = services.internetCheck
        if (prefs.guardOn && prefs.checkInternet && check != null && now - lastNetCheck > 15_000) {
            lastNetCheck = now
            val ok = runCatching { check() }.getOrDefault(false)
            internetFailures = if (ok) 0 else internetFailures + 1
        }
        guardTick(now, online = true)
        maybeLookup()
    }

    private suspend fun guardTick(now: Long, online: Boolean) {
        val s = _state.value
        val input = GuardInput(
            now = now,
            online = online,
            hasService = s.snapshot?.sys?.hasService != false,
            servingKey = s.servingKey,
            level = rbs.ui.Quality.overall(s.snapshot?.signal, s.snapshot?.nr)?.level,
            internetFailures = internetFailures,
            cells = s.cells,
            canSeeNeighbours = s.capabilities.canScanNeighbours,
            slowLock = s.capabilities.lockNeedsReboot,
        )
        val action = guard.tick(s.settings.cell, input)
        if (guard.status != s.guardStatus) _state.update { it.copy(guardStatus = guard.status) }
        if (action is GuardAction.Switch) {
            internetFailures = 0
            event(now, "Switching to ${describe(action.target)} · ${action.reason}")
            val res = runCatching { doLock(action.target) }.getOrElse { ActionResult(false, it.message ?: "failed") }
            if (!res.success) event(now, "Switch failed: ${res.message}")
        }
    }

    private fun event(now: Long, text: String) {
        val e = GuardEvent(now, text)
        _state.update { it.copy(guardEvents = (listOf(e) + it.guardEvents).take(40)) }
        services.onGuardEvent(e)
    }

    fun describe(t: CellTarget): String {
        val c = _state.value.cells.firstOrNull { it.key == t.key }
        val band = (t.band ?: c?.band)?.let { if (t.rat == Rat.NR) "n$it" else "B$it" } ?: "channel ${t.arfcn}"
        return "$band tower ${c?.enb?.toString() ?: "PCI ${t.pci}"}"
    }

    private suspend fun doLock(target: CellTarget): ActionResult {
        val s = _state.value
        val caps = s.capabilities
        val prefs = s.settings.cell
        val hard = caps.canLockCell && (target.rat == Rat.LTE || caps.canLockNrCell)
        val res: ActionResult
        var soft = false
        var restore = prefs.restoreMask
        if (hard) {
            val (r, st) = withBackend { it.lockCell(target, _state.value.status) }
            _state.update { it.copy(status = st) }
            res = r
        } else if (caps.canLockBands && target.rat == Rat.LTE && target.band != null) {
            if (!prefs.lockSoft || restore == null) restore = s.cfg?.lteMask ?: s.supportedMask.takeIf { it != 0uL }
            val (r, st) = withBackend { it.setLteBands(BandMask.mask(listOf(target.band)), _state.value.status) }
            _state.update { it.copy(status = st) }
            res = r
            soft = true
        } else {
            return ActionResult(false, "This router can't lock to that tower")
        }
        if (res.success) {
            saveCell(prefs.copy(lock = target, lockSoft = soft, restoreMask = if (soft) restore else prefs.restoreMask))
            guard.adopt(target, services.clock())
            refreshConfig()
        }
        return res
    }

    private fun saveCell(cell: CellPrefs) {
        val st = _state.value.settings.copy(cell = cell)
        store.save(st)
        _state.update { it.copy(settings = st) }
    }

    fun updateCellPrefs(transform: (CellPrefs) -> CellPrefs) {
        val before = _state.value.settings.cell
        val after = transform(before)
        saveCell(after)
        if (before.guardOn != after.guardOn || before.primary != after.primary) {
            guard.reset()
            internetFailures = 0
            if (after.guardOn) guard.adopt(after.lock ?: after.primary, services.clock())
        }
    }

    fun lockTower(target: CellTarget) {
        if (_state.value.busy != null) return
        _state.update { it.copy(busy = Busy.APPLYING, lastAction = null) }
        scope.launch {
            val result = try {
                val r = doLock(target)
                if (r.success) verifyLock(target) else r
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                ActionResult(false, e.message ?: e.toString())
            }
            _state.update { it.copy(busy = null, lastAction = result) }
        }
    }

    private suspend fun verifyLock(target: CellTarget): ActionResult {
        repeat(8) {
            delay(services.settleMs)
            runCatching { pollOnce() }
            val s = _state.value
            val now = s.cells.firstOrNull { it.serving && it.rat == target.rat }
            if (now?.key == target.key) return ActionResult(true, "Locked to ${describe(target)} ✓")
        }
        val soft = _state.value.settings.cell.lockSoft
        return ActionResult(
            false,
            if (soft) "Band set to ${describe(target).substringBefore(' ')}, but the router picked a different tower on it"
            else "The router took the command but stayed on another tower. It may not support tower lock.",
        )
    }

    fun unlockTower() {
        if (_state.value.busy != null) return
        _state.update { it.copy(busy = Busy.APPLYING, lastAction = null) }
        scope.launch {
            val result = try {
                val s = _state.value
                val prefs = s.settings.cell
                val r = if (prefs.lockSoft) {
                    val mask = prefs.restoreMask ?: s.supportedMask.takeIf { it != 0uL } ?: BandMask.ALL
                    val (res, st) = withBackend { it.setLteBands(mask, _state.value.status) }
                    _state.update { it.copy(status = st) }
                    res
                } else {
                    val (res, st) = withBackend { it.unlockCell(_state.value.status) }
                    _state.update { it.copy(status = st) }
                    res
                }
                if (r.success || prefs.lock != null) {
                    saveCell(prefs.copy(lock = null, lockSoft = false, restoreMask = null, guardOn = false))
                    guard.reset()
                }
                refreshConfig()
                if (r.success) ActionResult(true, "Tower lock removed. The router picks towers by itself again.") else r
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                ActionResult(false, e.message ?: e.toString())
            }
            _state.update { it.copy(busy = null, lastAction = result) }
        }
    }

    fun sweepBands() {
        val s0 = _state.value
        if (s0.busy != null) return
        val bands = BandMask.bands(s0.supportedMask.takeIf { it != 0uL } ?: return)
        if (bands.isEmpty()) return
        _state.update { it.copy(busy = Busy.SCANNING, sweep = "Starting band check…", lastAction = null) }
        scope.launch {
            var found = 0
            val result = try {
                withBackend { b ->
                    val original = _state.value.cfg?.lteMask ?: _state.value.supportedMask
                    try {
                        bands.forEachIndexed { i, band ->
                            _state.update { it.copy(sweep = "Checking B$band (${i + 1}/${bands.size})") }
                            var st = b.setLteBands(BandMask.mask(listOf(band)), _state.value.status).second
                            for (t in 0 until 6) {
                                delay(services.settleMs)
                                st = b.poll(st, includeSlow = false)
                                val f = st.snapshot?.freq
                                if (f?.band == band && st.snapshot?.cell != null && st.snapshot?.signal?.rsrp != null) break
                            }
                            val now = services.clock()
                            val got = CellFinder.serving(st, now).filter { it.rat == Rat.LTE && it.band == band }
                                .map { it.copy(source = CellSource.SWEEP, serving = false) }
                            found += got.size
                            _state.update { it.copy(status = st, cells = CellFinder.merge(it.cells, got)) }
                        }
                    } finally {
                        _state.update { it.copy(sweep = "Putting your bands back…") }
                        withContext(NonCancellable) { runCatching { b.setLteBands(original, _state.value.status) } }
                    }
                }
                ActionResult(true, if (found > 0) "Band check done · $found tower(s) found" else "Band check done · no new towers")
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                ActionResult(false, e.message ?: e.toString())
            }
            refreshConfig()
            _state.update { it.copy(busy = null, sweep = null, lastAction = result) }
        }
    }

    fun lookupTower(cell: SeenCell) {
        val f = services.towerLookup ?: return
        val prefs = _state.value.settings.cell
        if (prefs.lookup == LookupMode.OFF || lookupBusy) return
        lookupBusy = true
        scope.launch {
            try {
                val fix = runCatching { f(cell, prefs) }.getOrNull()
                if (fix != null) updateCellPrefs { it.copy(towers = (mapOf(towerKey(cell) to fix) + it.towers).entries.take(CellPrefs.MAX_TOWERS).associate { e -> e.key to e.value }) }
            } finally {
                lookupBusy = false
            }
        }
    }

    private fun maybeLookup() {
        val s = _state.value
        if (s.settings.cell.lookup == LookupMode.OFF) return
        val c = s.cells.firstOrNull { it.serving && it.ci != null } ?: return
        if (towerKey(c) in s.settings.cell.towers) return
        lookupTower(c)
    }

    fun distanceTo(cell: SeenCell): DistanceInfo? {
        val prefs = _state.value.settings.cell
        val fix = prefs.towers[towerKey(cell)]
        if (fix != null && prefs.homeLat != null && prefs.homeLon != null) {
            return DistanceInfo(TowerDistance.haversine(prefs.homeLat, prefs.homeLon, fix.lat, fix.lon), DistanceInfo.Kind.TOWER_DB)
        }
        TowerDistance.fromTa(cell.ta, cell.rat)?.let { return DistanceInfo(it, DistanceInfo.Kind.TIMING) }
        return TowerDistance.estimate(cell.rsrp ?: cell.bestRsrp, cell.band)?.let { DistanceInfo(it, DistanceInfo.Kind.ESTIMATE) }
    }

    fun bearingTo(cell: SeenCell): Double? {
        val prefs = _state.value.settings.cell
        val fix = prefs.towers[towerKey(cell)] ?: return null
        val lat = prefs.homeLat ?: return null
        val lon = prefs.homeLon ?: return null
        return TowerDistance.bearing(lat, lon, fix.lat, fix.lon)
    }

    fun enableAccess() {
        if (_state.value.busy != null) return
        _state.update { it.copy(busy = Busy.APPLYING, access = "Starting…") }
        scope.launch {
            val r = try {
                withBackend { b -> b.enableAdvancedAccess(_state.value.status) { step -> _state.update { it.copy(access = step) } } }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                AccessResult(false, e.message ?: e.toString())
            }
            refreshConfig()
            _state.update { it.copy(busy = null, access = r.message, lastAction = ActionResult(r.opened, r.message)) }
        }
    }

    fun disableAccess() {
        if (_state.value.busy != null) return
        _state.update { it.copy(busy = Busy.APPLYING) }
        scope.launch {
            val r = try {
                withBackend { it.disableAdvancedAccess() }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                ActionResult(false, e.message ?: e.toString())
            }
            _state.update { it.copy(busy = null, access = r.message, lastAction = r) }
        }
    }

    fun clearCells() = _state.update { it.copy(cells = it.cells.filter { c -> c.serving }) }

    companion object {
        const val HISTORY = 150

        fun towerKey(c: SeenCell): String = "${c.plmn ?: "?"}:${c.tac ?: "?"}:${c.ci ?: "${c.arfcn}/${c.pci}"}"
    }
}
