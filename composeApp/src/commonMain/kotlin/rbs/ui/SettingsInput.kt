package rbs.ui

import rbs.router.Settings

internal data class SettingsInputResult(
    val settings: Settings?,
    val hostError: String?,
    val portError: String?,
    val pollError: String?,
)

internal fun validateSettingsInput(
    host: String,
    port: String,
    poll: String,
    current: Settings,
): SettingsInputResult {
    val normalizedHost = host.trim()
    val hostError = if (normalizedHost.isEmpty()) "Enter a router address." else null

    val portValue = port.toIntOrNull()
    val portError = when {
        port.isBlank() -> "Enter an ADB port."
        portValue == null || portValue !in 1..65535 -> "Port must be between 1 and 65535."
        else -> null
    }

    val pollValue = poll.toIntOrNull()
    val pollError = when {
        poll.isBlank() -> "Enter a refresh interval."
        pollValue == null || pollValue !in 1..60 -> "Refresh must be between 1 and 60 seconds."
        else -> null
    }

    val settings = if (hostError == null && portError == null && pollError == null) {
        portValue?.let { validPort ->
            pollValue?.let { validPoll -> current.copy(host = normalizedHost, port = validPort, pollSec = validPoll) }
        }
    } else {
        null
    }
    return SettingsInputResult(settings, hostError, portError, pollError)
}
