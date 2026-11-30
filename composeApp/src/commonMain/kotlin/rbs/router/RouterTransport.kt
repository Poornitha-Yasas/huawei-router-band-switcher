package rbs.router

import rbs.at.AtParser
import rbs.at.AtReply

interface RouterTransport {
    suspend fun shell(command: String): String
    fun close()
}

class AtClient(private val transport: RouterTransport) {
    suspend fun query(commands: List<String>, perCommandSec: Int = 3, totalSec: Int = 25): Map<String, AtReply> {
        val raw = transport.shell(AtScript.build(commands, perCommandSec, totalSec))
        val replies = AtParser.splitBatch(raw)
        if (replies.isEmpty()) {
            val msg = raw.lineSequence().map { it.trim() }.firstOrNull { it.isNotEmpty() } ?: "empty response"
            throw IllegalStateException(msg)
        }
        return replies
    }

    fun close() = transport.close()
}
