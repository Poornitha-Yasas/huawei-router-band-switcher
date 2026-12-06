package rbs.desktop

import rbs.router.ConnectionMode
import rbs.router.Settings
import rbs.router.SettingsStore
import java.util.prefs.Preferences

import rbs.router.ThemeMode

object DesktopPrefs : SettingsStore {
    private val prefs = Preferences.userRoot().node("router-band-switcher")

    override fun load(): Settings {
        val d = Settings()
        return Settings(
            host = prefs.get("host", d.host),
            port = prefs.getInt("port", d.port),
            httpPort = prefs.getInt("httpPort", d.httpPort),
            mode = ConnectionMode.entries.firstOrNull { it.name == prefs.get("mode", null) } ?: d.mode,
            username = prefs.get("username", d.username),
            password = prefs.get("password", d.password),
            pollSec = prefs.getInt("pollSec", d.pollSec),
            presets = Settings.decodePresets(prefs.get(Settings.PRESETS_KEY, null)),
            confirmQuick = prefs.getBoolean("confirmQuick", d.confirmQuick),
            simpleView = prefs.getBoolean("simpleView", d.simpleView),
            theme = ThemeMode.entries.firstOrNull { it.name == prefs.get("theme", null) } ?: d.theme,
        )
    }

    override fun save(settings: Settings) {
        prefs.put("host", settings.host)
        prefs.putInt("port", settings.port)
        prefs.putInt("httpPort", settings.httpPort)
        prefs.put("mode", settings.mode.name)
        prefs.put("username", settings.username)
        prefs.put("password", settings.password)
        prefs.putInt("pollSec", settings.pollSec)
        prefs.put(Settings.PRESETS_KEY, Settings.encodePresets(settings.presets))
        prefs.putBoolean("confirmQuick", settings.confirmQuick)
        prefs.putBoolean("simpleView", settings.simpleView)
        prefs.put("theme", settings.theme.name)
        prefs.flush()
    }

    fun getString(key: String): String? = prefs.get(key, null)

    fun putString(key: String, value: String) {
        prefs.put(key, value)
        prefs.flush()
    }

    var widgetVisible: Boolean
        get() = prefs.getBoolean("widgetVisible", false)
        set(v) {
            prefs.putBoolean("widgetVisible", v)
            prefs.flush()
        }

    var widgetPos: Pair<Float, Float>?
        get() {
            val x = prefs.getFloat("widgetX", Float.NaN)
            val y = prefs.getFloat("widgetY", Float.NaN)
            return if (x.isNaN() || y.isNaN()) null else x to y
        }
        set(v) {
            if (v == null) return
            prefs.putFloat("widgetX", v.first)
            prefs.putFloat("widgetY", v.second)
            prefs.flush()
        }

    var trayHintShown: Boolean
        get() = prefs.getBoolean("trayHintShown", false)
        set(v) {
            prefs.putBoolean("trayHintShown", v)
            prefs.flush()
        }
}
