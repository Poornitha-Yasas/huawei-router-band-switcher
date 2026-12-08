package rbs.router

interface BackendSession {
    suspend fun <T> use(block: suspend (RouterBackend) -> T): T
}

class FreshSession(private val create: () -> RouterBackend) : BackendSession {
    override suspend fun <T> use(block: suspend (RouterBackend) -> T): T {
        val b = create()
        try {
            return block(b)
        } finally {
            runCatching { b.close() }
        }
    }
}
