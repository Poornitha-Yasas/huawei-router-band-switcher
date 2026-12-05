package rbs.router

import rbs.at.AtCommands
import rbs.at.AtParser
import rbs.model.NetMode
import rbs.model.ScanCell

class HuaweiAdbBackend(
    private val client: AtClient,
) : RouterBackend {
    private var lastModel: String? = null
    private var lastFirmware: String? = null

    override val capabilities: RouterCapabilities
        get() {
            val p = client.currentProfile()
            val detail = p?.let { "${it.binary} (${it.atPort})" }.orEmpty()
            val expanded = p != null && (p.binary != "busybox-armv7l" || p.atPort != AtScript.PORT || !p.hasFlock)
            return RouterCapabilities(
                canLockBands = true,
                canSetMode = true,
                canScanCells = true,
                isBeta = expanded,
                backendLabel = "Huawei ADB",
                detail = detail,
            )
        }

    override suspend fun readOnce(prev: RouterStatus): RouterStatus {
        val status = StatusReader.merge(prev, client.query(AtCommands.ONCE))
        lastModel = status.model ?: lastModel
        lastFirmware = status.firmware ?: lastFirmware
        return status
    }

    override suspend fun poll(prev: RouterStatus, includeSlow: Boolean): RouterStatus {
        val cmds = if (includeSlow) AtCommands.POLL + AtCommands.SLOW else AtCommands.POLL
        val status = StatusReader.merge(prev, client.query(cmds))
        lastModel = status.model ?: lastModel
        lastFirmware = status.firmware ?: lastFirmware
        return status
    }

    override suspend fun setLteBands(mask: ULong, prev: RouterStatus): Pair<ActionResult, RouterStatus> =
        RouterOps.write(client, AtCommands.setLteBands(mask), prev)

    override suspend fun setMode(mode: NetMode, prev: RouterStatus): Pair<ActionResult, RouterStatus> =
        RouterOps.write(client, AtCommands.setMode(mode), prev)

    override suspend fun scanCells(): Pair<List<ScanCell>, String> {
        val r = client.query(listOf(AtCommands.SCAN), perCommandSec = 90, totalSec = 100)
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
            appendLine("Model: ${lastModel ?: "--"}")
            append("Firmware: ${lastFirmware ?: "--"}")
        }
    }

    override fun close() = client.close()
}
