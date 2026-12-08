package rbs.router

import rbs.model.CellTarget
import rbs.model.NetMode
import rbs.model.ScanCell

class AtModemBackend(private val client: AtClient, private val label: String) : RouterBackend {
    private var delegate: RouterBackend? = null

    private suspend fun resolve(): RouterBackend {
        delegate?.let { return it }
        val r = client.query(listOf("AT+CGMI", "AT+CGMM"))
        val d = if (QuectelCodec.isQuectel(r["AT+CGMI"]?.first, r["AT+CGMM"]?.first)) QuectelAtBackend(client, label) else HuaweiAdbBackend(client)
        delegate = d
        return d
    }

    override val capabilities: RouterCapabilities
        get() = delegate?.capabilities ?: RouterCapabilities(backendLabel = label, canScanCells = false)

    override suspend fun readOnce(prev: RouterStatus) = resolve().readOnce(prev)
    override suspend fun poll(prev: RouterStatus, includeSlow: Boolean) = resolve().poll(prev, includeSlow)
    override suspend fun setLteBands(mask: ULong, prev: RouterStatus) = resolve().setLteBands(mask, prev)
    override suspend fun setNrBands(bands: Set<Int>, prev: RouterStatus) = resolve().setNrBands(bands, prev)
    override suspend fun setMode(mode: NetMode, prev: RouterStatus) = resolve().setMode(mode, prev)
    override suspend fun scanCells(): Pair<List<ScanCell>, String> = resolve().scanCells()
    override suspend fun lockCell(target: CellTarget, prev: RouterStatus) = resolve().lockCell(target, prev)
    override suspend fun unlockCell(prev: RouterStatus) = resolve().unlockCell(prev)
    override fun previewBandSwitch(mask: ULong) = delegate?.previewBandSwitch(mask) ?: rbs.at.AtCommands.setLteBands(mask)
    override fun previewNrBandSwitch(bands: Set<Int>) = delegate?.previewNrBandSwitch(bands) ?: super.previewNrBandSwitch(bands)
    override fun previewModeSwitch(mode: NetMode) = delegate?.previewModeSwitch(mode) ?: rbs.at.AtCommands.setMode(mode)
    override fun previewScan() = delegate?.previewScan() ?: rbs.at.AtCommands.SCAN
    override fun previewCellLock(target: CellTarget) = delegate?.previewCellLock(target) ?: super.previewCellLock(target)
    override fun diagnostics() = delegate?.diagnostics() ?: "Backend: $label (not connected yet)"
    override fun close() = delegate?.close() ?: client.close()
}
