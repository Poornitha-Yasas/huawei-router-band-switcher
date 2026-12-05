package rbs.ui

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import rbs.router.ConnectionMode
import rbs.router.Settings

class SettingsInputTest {
    @Test
    fun rejectsBlankHostAndOutOfRangeValues() {
        val result = validateSettingsInput(" ", "65536", "0", Settings(), httpPort = "70000")

        assertNull(result.settings)
        assertNotNull(result.hostError)
        assertNotNull(result.portError)
        assertNotNull(result.httpPortError)
        assertNotNull(result.pollError)
    }

    @Test
    fun trimsHostAndAcceptsValidBounds() {
        val result = validateSettingsInput(
            " 192.168.8.1 ",
            "1",
            "60",
            Settings(),
            httpPort = "8080",
            mode = ConnectionMode.ZLT_HTTP,
            username = " superadmin ",
            password = "pw",
        )

        assertNull(result.hostError)
        assertNull(result.portError)
        assertNull(result.httpPortError)
        assertNull(result.pollError)
        assertEquals(
            Settings().copy(
                host = "192.168.8.1",
                port = 1,
                httpPort = 8080,
                mode = ConnectionMode.ZLT_HTTP,
                username = "superadmin",
                password = "pw",
                pollSec = 60,
            ),
            result.settings,
        )
    }
}
