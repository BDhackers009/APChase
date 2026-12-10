package com.bdhackers.aputui

import com.bdhackers.aputui.auth.HttpStatusException
import com.bdhackers.aputui.auth.HttpTransport
import com.bdhackers.aputui.schedule.ShuttleRepository
import java.time.LocalDate
import java.time.LocalTime
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ShuttleRepositoryTest {
    @Test
    fun successfulFetchParsesAndCachesWholesaleWithoutAuthHeaders() = runTest {
        val transport = FakeShuttleTransport(body = VALID_JSON)
        val repository = ShuttleRepository(transport)

        val set = repository.refreshSchedule()

        assertEquals("https://api.apiit.edu.my/transix-v2/schedule/active", transport.url)
        assertTrue(transport.headers.isEmpty())
        assertEquals(1, transport.getCalls)
        assertEquals(LocalDate.of(2026, 12, 1), set?.applicableFrom)
        assertEquals(2, set?.trips?.size)
        assertEquals(LocalTime.of(10, 35), set?.trips?.firstOrNull()?.time)
        assertEquals(set, repository.cachedSchedule())
    }

    @Test
    fun secondSuccessfulFetchReplacesCacheWholesale() = runTest {
        val transport = FakeShuttleTransport(body = VALID_JSON)
        val repository = ShuttleRepository(transport)
        val first = repository.refreshSchedule()

        transport.body = REPLACEMENT_JSON
        val second = repository.refreshSchedule()

        assertEquals(2, transport.getCalls)
        assertEquals(1, second?.trips?.size)
        assertEquals("Bayu Jalil", second?.trips?.firstOrNull()?.to)
        assertEquals(second, repository.cachedSchedule())
        assertTrue(first != second)
    }

    @Test
    fun malformedJsonReturnsNullAndKeepsPreviousCache() = runTest {
        val transport = FakeShuttleTransport(body = VALID_JSON)
        val repository = ShuttleRepository(transport)
        val first = repository.refreshSchedule()

        transport.body = "{not json"
        assertNull(repository.refreshSchedule())
        assertEquals(first, repository.cachedSchedule())
    }

    @Test
    fun transportFailureReturnsNullAndKeepsPreviousCache() = runTest {
        val transport = FakeShuttleTransport(body = VALID_JSON)
        val repository = ShuttleRepository(transport)
        val first = repository.refreshSchedule()

        transport.fail = true
        assertNull(repository.refreshSchedule())
        assertEquals(first, repository.cachedSchedule())
    }

    @Test
    fun zeroUsableTripsIsAFailure() = runTest {
        val transport = FakeShuttleTransport(body = ZERO_USABLE_JSON)
        val repository = ShuttleRepository(transport)

        assertNull(repository.refreshSchedule())
        assertNull(repository.cachedSchedule())
    }

    @Test
    fun cancellationPropagatesInsteadOfBecomingHidden() = runTest {
        val transport = FakeShuttleTransport(body = VALID_JSON, cancel = true)
        val repository = ShuttleRepository(transport)

        val thrown = runCatching { repository.refreshSchedule() }.exceptionOrNull()
        assertTrue(thrown is CancellationException)
    }

    private companion object {
        const val VALID_JSON =
            """{"id":175,"name":"WEF 01 December 2026","active":true,"default":true,""" +
                """"applicable_from":"2026-12-01T00:00:00","applicable_to":null,"trips":[""" +
                """{"day":"mon-fri","time":"2026-12-10T10:35:00+08:00","bus_assigned":"NA",""" +
                """"trip_from":{"name":"APU"},"trip_to":{"name":"LRT - Bukit Jalil"}},""" +
                """{"day":"mon-fri","time":"2026-12-10T14:30:00+08:00","bus_assigned":"NA",""" +
                """"trip_from":{"name":"APU"},"trip_to":{"name":"LRT - Bukit Jalil"}}]}"""
        const val REPLACEMENT_JSON =
            """{"applicable_from":"2026-12-01T00:00:00","applicable_to":null,"trips":[""" +
                """{"day":"mon-fri","time":"2026-12-10T09:00:00+08:00",""" +
                """"trip_from":{"name":"APU"},"trip_to":{"name":"Bayu Jalil"}}]}"""
        const val ZERO_USABLE_JSON =
            """{"applicable_from":"2026-12-01T00:00:00","applicable_to":null,"trips":[""" +
                """{"day":"mon-fri","time":"bad","trip_from":{"name":"APU"},""" +
                """"trip_to":{"name":"LRT - Bukit Jalil"}}]}"""
    }
}

private class FakeShuttleTransport(
    var body: String,
    var fail: Boolean = false,
    private val cancel: Boolean = false,
) : HttpTransport {
    var url: String = ""
        private set
    var headers: Map<String, String> = emptyMap()
        private set
    var getCalls = 0
        private set

    override suspend fun get(url: String, headers: Map<String, String>): String {
        getCalls += 1
        this.url = url
        this.headers = headers
        if (cancel) throw CancellationException("cancelled")
        if (fail) throw HttpStatusException(500)
        return body
    }

    override suspend fun post(url: String, body: String, headers: Map<String, String>): String =
        error("not used")
}
