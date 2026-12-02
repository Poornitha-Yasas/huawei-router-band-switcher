package rbs.ui

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import rbs.router.Settings

class SettingsInputTest {
    @Test
    fun rejectsBlankHostAndOutOfRangeValues() {
        val result = validateSettingsInput(" ", "65536", "0", Settings())

        assertNull(result.settings)
        assertNotNull(result.hostError)
        assertNotNull(result.portError)
        assertNotNull(result.pollError)
    }

    @Test
    fun trimsHostAndAcceptsValidBounds() {
        val result = validateSettingsInput(" 192.168.8.1 ", "1", "60", Settings())

        assertNull(result.hostError)
        assertNull(result.portError)
        assertNull(result.pollError)
        assertEquals(Settings().copy(host = "192.168.8.1", port = 1, pollSec = 60), result.settings)
    }
}
