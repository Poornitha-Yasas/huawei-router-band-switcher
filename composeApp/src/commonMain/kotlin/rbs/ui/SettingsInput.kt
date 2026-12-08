package rbs.ui

import rbs.router.ConnectionMode
import rbs.router.Settings

internal data class SettingsInputResult(
    val settings: Settings?,
    val hostError: String?,
    val portError: String?,
    val httpPortError: String?,
    val pollError: String?,
)

internal fun validateSettingsInput(
    host: String,
    port: String,
    poll: String,
    current: Settings,
    httpPort: String = current.httpPort.toString(),
    mode: ConnectionMode = current.mode,
    username: String = current.username,
    password: String = current.password,
    telnetUser: String = current.telnetUser,
    telnetPassword: String = current.telnetPassword,
): SettingsInputResult {
    val normalizedHost = host.trim()
    val hostError = if (normalizedHost.isEmpty()) "Enter a router address." else null

    val portValue = port.toIntOrNull()
    val portError = when {
        port.isBlank() -> "Enter a port."
        portValue == null || portValue !in 1..65535 -> "Port must be between 1 and 65535."
        else -> null
    }

    val httpPortValue = httpPort.toIntOrNull()
    val httpPortError = when {
        httpPort.isBlank() -> "Enter an HTTP port."
        httpPortValue == null || httpPortValue !in 1..65535 -> "Port must be between 1 and 65535."
        else -> null
    }

    val pollValue = poll.toIntOrNull()
    val pollError = when {
        poll.isBlank() -> "Enter a refresh interval."
        pollValue == null || pollValue !in 1..60 -> "Refresh must be between 1 and 60 seconds."
        else -> null
    }

    val settings = if (hostError == null && portError == null && httpPortError == null && pollError == null) {
        portValue?.let { validPort ->
            httpPortValue?.let { validHttpPort ->
                pollValue?.let { validPoll ->
                    current.copy(
                        host = normalizedHost,
                        port = validPort,
                        httpPort = validHttpPort,
                        mode = mode,
                        username = username.trim().ifEmpty { "admin" },
                        password = password,
                        telnetUser = telnetUser.trim().ifEmpty { "root" },
                        telnetPassword = telnetPassword,
                        pollSec = validPoll,
                    )
                }
            }
        }
    } else {
        null
    }
    return SettingsInputResult(settings, hostError, portError, httpPortError, pollError)
}
