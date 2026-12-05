package rbs

import android.content.Context
import rbs.router.Settings
import rbs.router.SettingsStore

import rbs.router.ThemeMode

class AndroidSettings(context: Context) : SettingsStore {
    private val prefs = context.applicationContext.getSharedPreferences("rbs", Context.MODE_PRIVATE)

    override fun load(): Settings {
        val d = Settings()
        return Settings(
            host = prefs.getString("host", null) ?: d.host,
            port = prefs.getInt("port", d.port),
            pollSec = prefs.getInt("pollSec", d.pollSec),
            presets = Settings.decodePresets(prefs.getString(Settings.PRESETS_KEY, null)),
            confirmQuick = prefs.getBoolean("confirmQuick", d.confirmQuick),
            simpleView = prefs.getBoolean("simpleView", d.simpleView),
            theme = ThemeMode.entries.firstOrNull { it.name == prefs.getString("theme", null) } ?: d.theme,
        )
    }

    override fun save(settings: Settings) {
        prefs.edit()
            .putString("host", settings.host)
            .putInt("port", settings.port)
            .putInt("pollSec", settings.pollSec)
            .putString(Settings.PRESETS_KEY, Settings.encodePresets(settings.presets))
            .putBoolean("confirmQuick", settings.confirmQuick)
            .putBoolean("simpleView", settings.simpleView)
            .putString("theme", settings.theme.name)
            .apply()
    }
}
