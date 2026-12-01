package com.nmoreland.gitsweep

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

/** Simulates GitHub's search API, including the 10-page / 1,000-result cap and date qualifiers. */
private class FakeGitHub(private val dates: List<LocalDate>) : SearchApi {
    val calls = mutableListOf<String>()
    private val range = Regex("(?:created|author-date):(\\d{4}-\\d{2}-\\d{2})\\.\\.(\\d{4}-\\d{2}-\\d{2})")

    override suspend fun search(scope: Scope, query: String, page: Int): SearchPage {
        require(page in 1..10) { "GitHub only serves pages 1-10, got $page" }
        calls += "$query#$page"
        val m = range.find(query)
        val matching = dates.withIndex().filter { (_, d) ->
            m == null || (d >= LocalDate.parse(m.groupValues[1]) && d <= LocalDate.parse(m.groupValues[2]))
        }
        val pageItems = matching.drop((page - 1) * 100).take(100).map { (i, d) ->
            ResultItem(scope, "k$i", "repo$i", null, "", "https://x/$i", null, d.toString(), "")
        }
        return SearchPage(matching.size, false, pageItems)
    }
}

class SweeperTest {
    private val today = LocalDate.of(2026, 11, 30)

    private fun run(
        dates: List<LocalDate>,
        scope: Scope,
        max: Int = 0,
        query: String = "ps4 mod",
    ): Triple<Set<String>, FakeGitHub, List<String>> {
        val api = FakeGitHub(dates)
        val found = LinkedHashSet<String>()
        val logs = mutableListOf<String>()
        val sweeper = Sweeper(
            api = api,
            maxPerScope = max,
            count = { found.size },
            onPage = { _, p -> p.items.forEach { found += it.key } },
            log = { logs += it },
            today = today,
        )
        runBlocking { sweeper.sweep(scope, query) }
        return Triple(found, api, logs)
    }

    @Test
    fun smallSearchIsFetchedCompletely() {
        val dates = List(250) { LocalDate.of(2020, 1, 1).plusDays(it.toLong()) }
        val (found, api, _) = run(dates, Scope.REPOS)
        assertEquals(250, found.size)
        assertEquals(3, api.calls.size)
    }

    @Test
    fun sweepsPastTheThousandCapBySlicingDates() {
        val dates = List(5000) { LocalDate.of(2012, 1, 1).plusDays((it % 3000).toLong()) }
        val (found, _, _) = run(dates, Scope.REPOS)
        assertEquals("every one of the 5,000 matches should be collected", 5000, found.size)
    }

    @Test
    fun commitsSliceOnAuthorDate() {
        val dates = List(2500) { LocalDate.of(2018, 1, 1).plusDays((it % 900).toLong()) }
        val (found, api, _) = run(dates, Scope.COMMITS)
        assertEquals(2500, found.size)
        assertTrue(api.calls.any { it.contains("author-date:") })
    }

    @Test
    fun codeSearchStopsAtThousandAndSaysSo() {
        val dates = List(2500) { LocalDate.of(2019, 1, 1) }
        val (found, _, logs) = run(dates, Scope.CODE)
        assertEquals(1000, found.size)
        assertTrue(logs.any { it.contains("stopped at 1,000") })
    }

    @Test
    fun maxPerScopeStopsEarly() {
        val dates = List(5000) { LocalDate.of(2012, 1, 1).plusDays((it % 3000).toLong()) }
        val (found, api, _) = run(dates, Scope.REPOS, max = 300)
        assertTrue("found ${found.size}", found.size in 300..399)
        assertTrue("made ${api.calls.size} calls", api.calls.size < 20)
    }

    @Test
    fun singleDayOverThousandIsCappedNotLooped() {
        val dates = List(1500) { LocalDate.of(2021, 6, 1) }
        val (found, _, logs) = run(dates, Scope.REPOS)
        assertEquals(1000, found.size)
        assertTrue(logs.any { it.contains("2021-06-01 alone") })
    }
}
