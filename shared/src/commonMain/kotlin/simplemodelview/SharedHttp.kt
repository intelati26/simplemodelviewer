package simplemodelview

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * What every request of the app goes through on its way to [inner]:
 *  - the same request asked for twice at once is one download (stepping onto the frame that is being preloaded waits for that download);
 *  - a request nobody waits for any more is stopped, [GRACE_MS] after the last one left, so the page that cancels its preload and asks for the same frame finds it still going;
 *  - a failure that may pass (no answer, too many requests, a server error) is tried again after a short wait.
 * The requests run in [scope], which needs a SupervisorJob: one that fails must not end the others.
 */
class SharedHttp(private val inner: Http, private val scope: CoroutineScope) : Http {
    private class Flight(val job: Deferred<HttpResult>) { var waiters = 0 }

    private val lock = Mutex()
    private val flights = HashMap<String, Flight>()

    override suspend fun get(url: String): HttpResult = shared(url) { inner.get(url) }
    override suspend fun getRange(url: String, first: Long, lastInclusive: Long): HttpResult = shared("$url|$first-$lastInclusive") { inner.getRange(url, first, lastInclusive) }
    override suspend fun getTail(url: String, count: Int): HttpResult = shared("$url|-$count") { inner.getTail(url, count) }

    private suspend fun shared(key: String, ask: suspend () -> HttpResult): HttpResult {
        val flight = lock.withLock {
            val going = flights[key]?.takeIf { !it.job.isCompleted } ?: Flight(scope.async { tried(ask) }).also { flights[key] = it }
            going.also { it.waiters++ }
        }
        try {
            return flight.job.await()
        } finally {
            withContext(NonCancellable) { leave(key, flight) }
        }
    }

    private suspend fun leave(key: String, flight: Flight) {
        val abandoned = lock.withLock {
            flight.waiters--
            if (flight.job.isCompleted && flights[key] === flight) flights.remove(key)
            flight.waiters == 0 && !flight.job.isCompleted
        }
        if (!abandoned) return
        scope.launch {
            delay(GRACE_MS)
            lock.withLock {
                if (flight.waiters == 0 && flights[key] === flight) { flights.remove(key); flight.job.cancel() }
            }
        }
    }

    private suspend fun tried(ask: suspend () -> HttpResult): HttpResult {
        var result = ask()
        var tries = 1
        // no answer at all is most often a phone with no network: asked once more only, so a page says so soon
        while (mayPass(result.status) && tries < if (result.status == 0) 2 else 3) {
            delay(FIRST_WAIT_MS shl (tries - 1))
            result = ask()
            tries++
        }
        return result
    }

    companion object {
        const val GRACE_MS = 1500L
        const val FIRST_WAIT_MS = 600L
        fun mayPass(status: Int) = status == 0 || status == 429 || status in listOf(500, 502, 503, 504)
    }
}
