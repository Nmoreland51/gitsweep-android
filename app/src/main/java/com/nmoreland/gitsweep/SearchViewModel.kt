package com.nmoreland.gitsweep

import android.app.Application
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch

data class UiState(
    val running: Boolean = false,
    val phase: String = "",
    val plan: SearchPlan? = null,
    val counts: Map<Scope, Int> = emptyMap(),
    val queriesDone: Int = 0,
    val queriesTotal: Int = 0,
    val calls: Int = 0,
    val log: List<String> = emptyList(),
    /** Bumped whenever results change, so the list recomputes. */
    val version: Int = 0,
    val error: String? = null,
)

class SearchViewModel(app: Application) : AndroidViewModel(app) {
    val settings = Settings(app)

    var state by mutableStateOf(UiState())
        private set

    private val results: Map<Scope, LinkedHashMap<String, ResultItem>> =
        Scope.entries.associateWith { LinkedHashMap() }
    private var job: Job? = null
    private var capLogged = mutableSetOf<Scope>()

    fun items(scope: Scope): List<ResultItem> = results.getValue(scope).values.toList()
    fun allItems(): List<ResultItem> = Scope.entries.flatMap { items(it) }
    fun allCount(): Int = results.values.sumOf { it.size }

    private fun log(message: String) {
        state = state.copy(log = (state.log + message).takeLast(400))
    }

    fun start(prompt: String, scopes: Set<Scope>, useClaude: Boolean) {
        if (prompt.isBlank() || scopes.isEmpty()) return
        job?.cancel()
        results.values.forEach { it.clear() }
        capLogged.clear()
        state = UiState(running = true, phase = "Planning searches…")
        job = viewModelScope.launch {
            try {
                val plan = PlanNormalizer.normalize(makePlan(prompt.trim(), scopes, useClaude))
                state = state.copy(plan = plan, queriesTotal = plan.size, phase = "Sweeping GitHub…")
                val github = GitHubClient(settings.githubToken, ::log)
                if (!github.authenticated) {
                    log("No GitHub token: GitHub allows only 10 searches/min and no code search. Add a token in Settings.")
                }
                val sweeper = Sweeper(
                    api = github,
                    maxPerScope = settings.maxPerScope,
                    count = { results.getValue(it).size },
                    onPage = ::onPage,
                    log = ::log,
                )
                // Code search has its own GitHub quota, so it runs alongside everything else.
                val (codeLane, otherLane) = plan.queries.entries.partition { it.key == Scope.CODE }
                coroutineScope {
                    for (lane in listOf(otherLane, codeLane)) {
                        if (lane.isEmpty()) continue
                        launch {
                            for ((scope, queries) in lane) {
                                for (query in queries) {
                                    try {
                                        sweeper.sweep(scope, query)
                                    } catch (e: CancellationException) {
                                        throw e
                                    } catch (e: Exception) {
                                        log("${scope.label}: \"$query\" failed — ${e.message}")
                                    }
                                    state = state.copy(queriesDone = state.queriesDone + 1)
                                }
                            }
                        }
                    }
                }
                state = state.copy(
                    running = false,
                    phase = "Done: ${allCount()} unique results from ${sweeper.callsMade} GitHub calls",
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                state = state.copy(running = false, phase = "Stopped by an error", error = e.message)
            }
        }
    }

    fun cancel() {
        job?.cancel()
        job = null
        state = state.copy(running = false, phase = "Stopped: ${allCount()} results kept")
    }

    private suspend fun makePlan(prompt: String, scopes: Set<Scope>, useClaude: Boolean): SearchPlan {
        val key = settings.anthropicKey
        if (useClaude && key.isNotBlank()) {
            try {
                state = state.copy(phase = "Asking Claude to plan the searches…")
                val plan = ClaudePlanner(key, settings.claudeModel).plan(prompt, scopes)
                log("Claude planned ${plan.size} searches")
                return plan
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                log("Claude planning failed (${e.message}). Using the keyword plan instead.")
            }
        } else if (useClaude) {
            log("No Anthropic API key in Settings. Using the keyword plan.")
        }
        return KeywordPlanner.plan(prompt, scopes)
    }

    private fun onPage(scope: Scope, page: SearchPage) {
        val map = results.getValue(scope)
        val max = settings.maxPerScope
        for (item in page.items) {
            if (max > 0 && map.size >= max) {
                if (capLogged.add(scope)) {
                    log("${scope.label}: reached your max of $max results (change it in Settings)")
                }
                break
            }
            if (item.key !in map) map[item.key] = item
        }
        state = state.copy(
            counts = Scope.entries.associateWith { results.getValue(it).size },
            calls = state.calls + 1, // one page = one GitHub call
            version = state.version + 1,
        )
    }
}
