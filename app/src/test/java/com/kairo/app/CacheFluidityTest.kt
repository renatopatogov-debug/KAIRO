package com.kairo.app

import com.kairo.app.core.SingleFlightCache
import com.kairo.app.core.TtlMemoryCache
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.util.concurrent.atomic.AtomicInteger

class CacheFluidityTest {

    @Test
    fun `full cache evicts the least recently used entry, not a random one`() {
        val cache = TtlMemoryCache(maxEntries = 3)
        cache.put("a", "A", 60_000L)
        cache.put("b", "B", 60_000L)
        cache.put("c", "C", 60_000L)
        // "a" acabou de ser usado: o menos usado agora é "b".
        assertEquals("A", cache.get<String>("a"))
        cache.put("d", "D", 60_000L)
        assertNull(cache.get<String>("b"))
        assertNotNull(cache.get<String>("a"))
        assertNotNull(cache.get<String>("c"))
        assertNotNull(cache.get<String>("d"))
        assertEquals(3, cache.size)
    }

    @Test
    fun `expired entries go before live ones`() {
        val cache = TtlMemoryCache(maxEntries = 2)
        cache.put("old", "x", -1L)
        cache.put("live", "y", 60_000L)
        cache.put("new", "z", 60_000L)
        assertEquals("y", cache.get<String>("live"))
        assertEquals("z", cache.get<String>("new"))
    }

    @Test
    fun `overwriting an existing key never evicts another one`() {
        val cache = TtlMemoryCache(maxEntries = 2)
        cache.put("a", "1", 60_000L)
        cache.put("b", "2", 60_000L)
        cache.put("a", "3", 60_000L)
        assertEquals("3", cache.get<String>("a"))
        assertEquals("2", cache.get<String>("b"))
    }

    @Test
    fun `concurrent requests for the same key hit the network once`() = runTest {
        val flight = SingleFlightCache(TtlMemoryCache())
        val calls = AtomicInteger(0)
        val gate = CompletableDeferred<Unit>()
        val results = (1..5).map {
            async {
                flight.cached("cine:cat:all", 60_000L) {
                    calls.incrementAndGet()
                    gate.await()
                    listOf("Duna", "Coringa")
                }
            }
        }
        yield()
        gate.complete(Unit)
        val all = results.awaitAll()
        assertEquals(1, calls.get())
        assertTrue(all.all { it == listOf("Duna", "Coringa") })
    }

    @Test
    fun `a failure is shared and the next call tries again`() = runTest {
        val flight = SingleFlightCache(TtlMemoryCache())
        val calls = AtomicInteger(0)
        try {
            flight.cached<String>("k", 60_000L) {
                calls.incrementAndGet()
                throw IllegalStateException("fora do ar")
            }
            fail("devia ter lançado")
        } catch (e: IllegalStateException) {
            assertEquals("fora do ar", e.message)
        }
        assertEquals("ok", flight.cached("k", 60_000L) { calls.incrementAndGet(); "ok" })
        assertEquals(2, calls.get())
    }

    @Test
    fun `empty lists are returned but not cached`() = runTest {
        val flight = SingleFlightCache(TtlMemoryCache())
        val calls = AtomicInteger(0)
        repeat(2) { flight.cached("busca", 60_000L) { calls.incrementAndGet(); emptyList<String>() } }
        assertEquals(2, calls.get())
    }
}
