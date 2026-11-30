package rbs.widget

import android.content.Context
import android.content.Intent
import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.dp
import androidx.glance.GlanceId
import androidx.glance.GlanceModifier
import androidx.glance.Image
import androidx.glance.ImageProvider
import androidx.glance.LocalContext
import androidx.glance.LocalSize
import androidx.glance.action.Action
import androidx.glance.action.ActionParameters
import androidx.glance.action.actionParametersOf
import androidx.glance.action.actionStartActivity
import androidx.glance.action.clickable
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.GlanceAppWidgetReceiver
import androidx.glance.appwidget.SizeMode
import androidx.glance.appwidget.action.ActionCallback
import androidx.glance.appwidget.action.actionRunCallback
import androidx.glance.appwidget.action.actionStartActivity
import androidx.glance.appwidget.provideContent
import androidx.glance.layout.Box
import androidx.glance.layout.Column
import androidx.glance.layout.ContentScale
import androidx.glance.layout.Row
import androidx.glance.layout.Spacer
import androidx.glance.layout.fillMaxHeight
import androidx.glance.layout.fillMaxSize
import androidx.glance.layout.fillMaxWidth
import androidx.glance.layout.height
import androidx.glance.layout.padding
import androidx.glance.layout.width
import rbs.AndroidSettings
import rbs.MainActivity
import rbs.at.BandMask
import rbs.router.RouterOps

class RbsWidget : GlanceAppWidget() {
    override val sizeMode: SizeMode = SizeMode.Exact

    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val settings = AndroidSettings(context).load()
        val data = WidgetCache.read(context)
        provideContent {
            Content(data, settings.presets, settings.confirmQuick)
        }
    }
}

class RbsWidgetReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = RbsWidget()

    override fun onEnabled(context: Context) {
        super.onEnabled(context)
        WidgetWork.schedulePeriodic(context)
        WidgetWork.refresh(context)
    }

    override fun onDisabled(context: Context) {
        WidgetWork.cancelPeriodic(context)
        LiveWidget.stop(context)
        super.onDisabled(context)
    }
}

class RefreshAction : ActionCallback {
    override suspend fun onAction(context: Context, glanceId: GlanceId, parameters: ActionParameters) {
        WidgetWork.refresh(context)
    }
}

class SwitchAction : ActionCallback {
    override suspend fun onAction(context: Context, glanceId: GlanceId, parameters: ActionParameters) {
        parameters[MaskKey]?.let { BandMask.parse(it) }?.let { WidgetWork.switch(context, it) }
    }
}

val MaskKey = ActionParameters.Key<String>("mask")

@Composable
private fun Content(d: WidgetData, presets: List<ULong>, confirm: Boolean) {
    val context = LocalContext.current
    val size = LocalSize.current
    val bitmap = WidgetRenderer.render(context, d, presets, size.width.value, size.height.value, context.resources.displayMetrics.density)
    val pad = WidgetRenderer.PAD.dp
    Box(GlanceModifier.fillMaxSize()) {
        Image(
            provider = ImageProvider(bitmap),
            contentDescription = "LTE ${d.title}, RSRP ${d.rsrp ?: "--"}, SINR ${d.sinrText ?: "--"}",
            modifier = GlanceModifier.fillMaxSize(),
            contentScale = ContentScale.FillBounds,
        )
        Column(GlanceModifier.fillMaxSize()) {
            Row(GlanceModifier.fillMaxWidth().height(pad + WidgetRenderer.HEADER.dp)) {
                Box(GlanceModifier.defaultWeight().fillMaxHeight().clickable(actionStartActivity<MainActivity>())) {}
                Box(GlanceModifier.width(52.dp).fillMaxHeight().clickable(actionRunCallback<RefreshAction>())) {}
            }
            Box(GlanceModifier.fillMaxWidth().defaultWeight().clickable(actionStartActivity<MainActivity>())) {}
            Row(GlanceModifier.fillMaxWidth().height(WidgetRenderer.KEYS.dp).padding(horizontal = pad)) {
                presets.forEachIndexed { i, m ->
                    if (i > 0) Spacer(GlanceModifier.width(WidgetRenderer.GAP.dp))
                    val active = RouterOps.sameLock(d.lockMask, m, d.supportedMask)
                    val action: Action? = when {
                        active || d.busy != null -> null
                        confirm -> actionStartActivity(
                            Intent(context, QuickSwitchActivity::class.java)
                                .putExtra(QuickSwitchActivity.EXTRA_MASK, BandMask.hex(m))
                                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK),
                        )
                        else -> actionRunCallback<SwitchAction>(actionParametersOf(MaskKey to BandMask.hex(m)))
                    }
                    var mod = GlanceModifier.defaultWeight().fillMaxHeight()
                    if (action != null) mod = mod.clickable(action)
                    Box(mod) {}
                }
            }
            Spacer(GlanceModifier.height(pad))
        }
    }
}
