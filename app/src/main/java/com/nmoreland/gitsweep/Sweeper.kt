package com.nmoreland.gitsweep

import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.time.LocalDate
import java.time.ZoneOffset
import java.time.temporal.ChronoUnit

/**
 * Runs one query as completely as GitHub allows.
 *
 * GitHub returns at most 1,000 results per search. When a query matches more than that and
 * the search type supports a date qualifier, the date range is split in half again and again
 * until every slice is under 1,000, and each slice is paged through. Code search has no date
 * qualifier, so it stays capped at 1,000 per query; the log says so when that happens.
 */
class Sweeper(
    private val api: SearchApi,
    /** Stop a result type once it has this many results; 0 = no limit. */
    private val maxPerScope: Int,
    private val count: (Scope) -> Int,
    private val onPage: (Scope, SearchPage) -> Unit,
    private val log: (String) -> Unit,
    /** GitHub dates are UTC; +1 day so nothing created "tomorrow" in UTC is skipped. */
    private val today: LocalDate = LocalDate.now(ZoneOffset.UTC).plusDays(1),
) {
    var callsMade = 0
        private set

    private fun full(scope: Scope): Boolean = maxPerScope > 0 && count(scope) >= maxPerScope

    private suspend fun fetch(scope: Scope, query: String, page: Int): SearchPage {
        currentCoroutineContext().ensureActive()
        callsMade++
        val result = api.search(scope, query, page)
        onPage(scope, result)
        if (result.incomplete) {
            log("GitHub timed out on part of \"$query\" (page $page) — some matches may be missing")
        }
        return result
    }

    suspend fun sweep(scope: Scope, query: String) {
        if (full(scope)) return
        val first = fetch(scope, query, 1)
        log("${scope.label}: \"$query\" → ${first.total} matches")
        if (first.total <= first.items.size) return

        val field = scope.dateField
        if (first.total <= MAX_PER_SEARCH || field == null || query.contains("$field:")) {
            paginate(scope, query, first.total)
            if (first.total > MAX_PER_SEARCH) {
                log("${scope.label}: \"$query\" stopped at 1,000 of ${first.total} — GitHub can't split this search type")
            }
            return
        }
        slice(scope, query, field, EPOCH, today)
    }

    /** Pages 2..10; page 1 has already been fetched by the caller. */
    private suspend fun paginate(scope: Scope, query: String, total: Int) {
        val pages = minOf(MAX_PER_SEARCH / PAGE_SIZE, (total + PAGE_SIZE - 1) / PAGE_SIZE)
        for (page in 2..pages) {
            if (full(scope)) return
            if (fetch(scope, query, page).items.isEmpty()) return
        }
    }

    private suspend fun slice(scope: Scope, base: String, field: String, from: LocalDate, to: LocalDate) {
        if (full(scope)) return
        val query = "$base $field:$from..$to"
        val first = fetch(scope, query, 1)
        if (first.total <= first.items.size) return
        if (first.total <= MAX_PER_SEARCH || from == to) {
            paginate(scope, query, first.total)
            if (first.total > MAX_PER_SEARCH) {
                log("${scope.label}: $from alone has ${first.total} matches — got the first 1,000")
            }
            return
        }
        val mid = from.plusDays(ChronoUnit.DAYS.between(from, to) / 2)
        slice(scope, base, field, from, mid)
        slice(scope, base, field, mid.plusDays(1), to)
    }

    companion object {
        const val PAGE_SIZE = 100
        const val MAX_PER_SEARCH = 1000
        /** GitHub launched in 2008; nothing is older than this. */
        val EPOCH: LocalDate = LocalDate.of(2007, 10, 1)
    }
}
