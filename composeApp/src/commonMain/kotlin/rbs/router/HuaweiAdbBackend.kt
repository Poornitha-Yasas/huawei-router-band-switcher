package rbs.router

import rbs.at.AtCommands
import rbs.at.AtParser
import rbs.model.CellTarget
import rbs.model.NetMode
import rbs.model.Rat
import rbs.model.ScanCell

class HuaweiAdbBackend(
    private val client: AtClient,
) : RouterBackend {
    private var lastModel: String? = null
    private var lastFirmware: String? = null
    private var lockStyle: AtCommands.LockStyle? = null
    private var nrLock = false
    private var neighbours = false
    private var probed = false

    override val capabilities: RouterCapabilities
        get() {
            val p = client.currentProfile()
            val detail = p?.let { "${it.binary} (${it.atPort})" }.orEmpty()
            val expanded = p != null && (p.binary != "busybox-armv7l" || p.atPort != AtScript.PORT || !p.hasFlock)
            return RouterCapabilities(
                canLockBands = true,
                canSetMode = true,
                canScanCells = true,
                canScanNeighbours = neighbours,
                canLockCell = lockStyle != null,
                canLockNrCell = nrLock,
                isBeta = expanded,
                backendLabel = "Huawei ADB",
                detail = detail,
            )
        }

    override suspend fun readOnce(prev: RouterStatus): RouterStatus {
        val r = client.query(if (probed) AtCommands.ONCE else AtCommands.ONCE + AtCommands.LOCK_PROBES)
        if (!probed) {
            lockStyle = AtCommands.LockStyle.entries.firstOrNull { r[it.probe]?.ok == true }
            nrLock = r[AtCommands.NR_LOCK_PROBE]?.ok == true
            neighbours = r[AtCommands.NEIGHBOURS]?.ok == true
            probed = true
        }
        val status = StatusReader.merge(prev, r)
        lastModel = status.model ?: lastModel
        lastFirmware = status.firmware ?: lastFirmware
        return status
    }

    override suspend fun poll(prev: RouterStatus, includeSlow: Boolean): RouterStatus {
        val base = if (includeSlow) AtCommands.POLL + AtCommands.SLOW else AtCommands.POLL
        val cmds = if (neighbours) base + AtCommands.NEIGHBOURS else base
        val r = client.query(cmds)
        var status = StatusReader.merge(prev, r)
        r[AtCommands.NEIGHBOURS]?.takeIf { it.ok }?.let { status = status.copy(neighbours = AtParser.monnc(it.lines, 0L)) }
        lastModel = status.model ?: lastModel
        lastFirmware = status.firmware ?: lastFirmware
        return status
    }

    override suspend fun setLteBands(mask: ULong, prev: RouterStatus): Pair<ActionResult, RouterStatus> =
        RouterOps.write(client, AtCommands.setLteBands(mask), prev)

    override suspend fun setMode(mode: NetMode, prev: RouterStatus): Pair<ActionResult, RouterStatus> =
        RouterOps.write(client, AtCommands.setMode(mode), prev)

    override suspend fun scanCells(): Pair<List<ScanCell>, String> {
        val r = try {
            client.query(listOf(AtCommands.DETACH, AtCommands.SCAN, AtCommands.ATTACH), perCommandSec = 90, totalSec = 120)
        } catch (e: Throwable) {
            runCatching { client.query(listOf(AtCommands.ATTACH), perCommandSec = 20, totalSec = 25) }
            throw e
        }
        if (r[AtCommands.ATTACH]?.ok != true) runCatching { client.query(listOf(AtCommands.ATTACH), perCommandSec = 20, totalSec = 25) }
        val reply = r[AtCommands.SCAN]
        val list = reply?.lines.orEmpty().map { AtParser.netscan(it) }
        val status = when {
            reply == null -> "No reply"
            reply.ok -> "${list.size} cell(s) found"
            reply.status == null -> "Timed out"
            else -> "Router replied ${reply.status}"
        }
        return list to status
    }

    override suspend fun lockCell(target: CellTarget, prev: RouterStatus): Pair<ActionResult, RouterStatus> {
        val cmd = when (target.rat) {
            Rat.LTE -> lockStyle?.let { AtCommands.lockLte(it, target.band, target.arfcn, target.pci) }
            Rat.NR -> if (nrLock) AtCommands.lockNr(target.band, target.arfcn, target.scs, target.pci) else null
        } ?: return ActionResult(false, "This router doesn't accept tower lock commands") to prev
        return writeAndReattach(cmd, prev)
    }

    override suspend fun unlockCell(prev: RouterStatus): Pair<ActionResult, RouterStatus> {
        val cmds = listOfNotNull(lockStyle?.let { AtCommands.unlockLte(it) }, AtCommands.UNLOCK_NR.takeIf { nrLock })
        if (cmds.isEmpty()) return ActionResult(false, "This router doesn't accept tower lock commands") to prev
        val r = client.query(cmds + AtCommands.DETACH + AtCommands.ATTACH, perCommandSec = 20, totalSec = 70)
        val ok = cmds.all { r[it]?.ok == true }
        return ActionResult(ok, if (ok) "Tower lock removed" else "Router replied ${cmds.firstNotNullOfOrNull { r[it]?.status } ?: "nothing"}") to prev
    }

    private suspend fun writeAndReattach(cmd: String, prev: RouterStatus): Pair<ActionResult, RouterStatus> {
        val r = client.query(listOf(cmd, AtCommands.DETACH, AtCommands.ATTACH), perCommandSec = 20, totalSec = 70)
        val w = r[cmd]
        val result = when {
            w?.ok == true -> ActionResult(true, "Router accepted the tower lock")
            w?.status != null -> ActionResult(false, "Router replied ${w.status}")
            else -> ActionResult(false, "No reply from router")
        }
        return result to prev
    }

    override fun previewCellLock(target: CellTarget): String = when (target.rat) {
        Rat.LTE -> lockStyle?.let { AtCommands.lockLte(it, target.band, target.arfcn, target.pci) } ?: super.previewCellLock(target)
        Rat.NR -> AtCommands.lockNr(target.band, target.arfcn, target.scs, target.pci)
    }

    override fun previewBandSwitch(mask: ULong): String = AtCommands.setLteBands(mask)

    override fun previewModeSwitch(mode: NetMode): String = AtCommands.setMode(mode)

    override fun previewScan(): String = AtCommands.SCAN

    override fun diagnostics(): String {
        val p = client.currentProfile()
        return buildString {
            appendLine("Backend: Huawei ADB")
            appendLine("Shell: ${p?.binary ?: "unprobed"}")
            appendLine("Timeout: ${p?.timeoutStyle ?: "unprobed"}, flock=${p?.hasFlock}, drain=${p?.drainSec}")
            appendLine("AT Port: ${p?.atPort ?: "unprobed"}")
            appendLine("Tower lock: ${lockStyle?.name ?: "none"}, 5G lock=$nrLock, neighbours=$neighbours")
            appendLine("Model: ${lastModel ?: "--"}")
            append("Firmware: ${lastFirmware ?: "--"}")
        }
    }

    override fun close() = client.close()
}
