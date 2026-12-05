package rbs.widget

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import rbs.at.BandMask
import rbs.AndroidSettings
import rbs.router.RouterOps
import rbs.ui.AppTheme
import rbs.ui.ConfirmSheet

class QuickSwitchActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val mask = intent.getStringExtra(EXTRA_MASK)?.let { BandMask.parse(it) }
        if (mask == null) {
            finish()
            return
        }
        val settings = AndroidSettings(this).load()
        val data = WidgetCache.read(this)
        setContent {
            AppTheme(settings.theme) {
                ConfirmSheet(
                    title = "Switch LTE bands?",
                    body = "${data.lockText}  →  ${BandMask.describe(mask, data.supportedMask)}\n\n" +
                        "The router drops the mobile connection for a few seconds while it re-registers.",
                    command = RouterOps.previewBandSwitch(settings.mode, mask),
                    confirm = "Switch",
                    onConfirm = {
                        WidgetWork.switch(this, mask)
                        finish()
                    },
                    onDismiss = { finish() },
                )
            }
        }
    }

    companion object {
        const val EXTRA_MASK = "mask"
    }
}
