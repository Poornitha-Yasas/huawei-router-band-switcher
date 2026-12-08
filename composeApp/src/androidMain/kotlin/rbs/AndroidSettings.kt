package rbs

import android.content.Context
import rbs.router.CellPrefs
import rbs.router.ConnectionMode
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
            httpPort = prefs.getInt("httpPort", d.httpPort),
            mode = ConnectionMode.entries.firstOrNull { it.name == prefs.getString("mode", null) } ?: d.mode,
            username = prefs.getString("username", null) ?: d.username,
            password = prefs.getString("password", null) ?: d.password,
            telnetUser = prefs.getString("telnetUser", null) ?: d.telnetUser,
            telnetPassword = prefs.getString("telnetPassword", null) ?: d.telnetPassword,
            pollSec = prefs.getInt("pollSec", d.pollSec),
            presets = Settings.decodePresets(prefs.getString(Settings.PRESETS_KEY, null)),
            confirmQuick = prefs.getBoolean("confirmQuick", d.confirmQuick),
            simpleView = prefs.getBoolean("simpleView", d.simpleView),
            theme = ThemeMode.entries.firstOrNull { it.name == prefs.getString("theme", null) } ?: d.theme,
            cell = CellPrefs.decode(prefs.getString(CellPrefs.KEY, null)),
        )
    }

    override fun save(settings: Settings) {
        prefs.edit()
            .putString("host", settings.host)
            .putInt("port", settings.port)
            .putInt("httpPort", settings.httpPort)
            .putString("mode", settings.mode.name)
            .putString("username", settings.username)
            .putString("password", settings.password)
            .putString("telnetUser", settings.telnetUser)
            .putString("telnetPassword", settings.telnetPassword)
            .putInt("pollSec", settings.pollSec)
            .putString(Settings.PRESETS_KEY, Settings.encodePresets(settings.presets))
            .putBoolean("confirmQuick", settings.confirmQuick)
            .putBoolean("simpleView", settings.simpleView)
            .putString("theme", settings.theme.name)
            .putString(CellPrefs.KEY, settings.cell.encode())
            .apply()
    }
}
