package rbs.router

import kotlinx.coroutines.CancellationException
import rbs.at.AtParser
import rbs.at.AtReply

interface RouterTransport {
    val cacheKey: String? get() = null
    suspend fun shell(command: String): String
    fun close()
}

object RouterProfileCache {
    private val map = HashMap<String, ShellProfile>()

    fun get(key: String): ShellProfile? = synchronized(this) { map[key] }

    fun put(key: String, profile: ShellProfile) {
        synchronized(this) { map[key] = profile }
    }

    fun invalidate(key: String?) {
        if (key != null) synchronized(this) { map.remove(key) }
    }

    fun clear() {
        synchronized(this) { map.clear() }
    }
}

class AtClient(
    private val transport: RouterTransport,
    private val cacheKey: String? = transport.cacheKey,
    initialProfile: ShellProfile? = null,
) {
    private var profile: ShellProfile? = initialProfile

    fun currentProfile(): ShellProfile? = profile ?: cacheKey?.let { RouterProfileCache.get(it) }

    private suspend fun resolveProfile(): Pair<ShellProfile, Boolean> {
        profile?.let { return it to false }
        cacheKey?.let { RouterProfileCache.get(it) }?.let {
            profile = it
            return it to true
        }
        val probed = AtScript.parseProbe(transport.shell(AtScript.PROBE_COMMAND))
        profile = probed
        cacheKey?.let { RouterProfileCache.put(it, probed) }
        return probed to false
    }

    suspend fun query(commands: List<String>, perCommandSec: Int = 3, totalSec: Int = 25): Map<String, AtReply> {
        try {
            val (resolved, fromSharedCache) = resolveProfile()
            var raw = transport.shell(AtScript.build(commands, perCommandSec, totalSec, resolved))
            var replies = AtParser.splitBatch(raw)
            if (replies.isEmpty() && fromSharedCache) {
                profile = null
                RouterProfileCache.invalidate(cacheKey)
                val (reprobed, _) = resolveProfile()
                raw = transport.shell(AtScript.build(commands, perCommandSec, totalSec, reprobed))
                replies = AtParser.splitBatch(raw)
            }
            if (replies.isEmpty()) {
                val msg = raw.lineSequence().map { it.trim() }.firstOrNull { it.isNotEmpty() } ?: "empty response"
                throw IllegalStateException(msg)
            }
            return replies
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            profile = null
            RouterProfileCache.invalidate(cacheKey)
            throw e
        }
    }

    fun close() = transport.close()
}
