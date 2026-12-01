package com.nmoreland.gitsweep

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.math.max

/**
 * Talks straight to the GitHub REST search API from the phone.
 *
 * Limits below are GitHub's, not the app's:
 *  - 30 searches/min with a token, 10/min without
 *  - code search: token required, its own separate per-minute quota
 *  - at most 1,000 results (10 pages x 100) per search
 *
 * Calls go out back-to-back until GitHub reports the quota is used up, then the client
 * waits only until GitHub's reset time. No artificial spacing.
 */
class GitHubClient(
    private val token: String,
    private val log: (String) -> Unit,
) : SearchApi {

    private val http = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .build()

    /** GitHub keeps separate quotas for code search and for every other search. */
    private class Quota(var remaining: Int = Int.MAX_VALUE, var resetAtMs: Long = 0L)

    private val quotas = HashMap<String, Quota>()

    val authenticated: Boolean get() = token.isNotBlank()

    private fun quota(scope: Scope): Quota =
        quotas.getOrPut(if (scope == Scope.CODE) "code" else "search") { Quota() }

    private suspend fun waitForQuota(scope: Scope) {
        val q = quota(scope)
        val now = System.currentTimeMillis()
        if (q.remaining <= 0 && q.resetAtMs > now) {
            val wait = q.resetAtMs - now + 500
            log("${scope.label}: GitHub's per-minute limit reached, next batch in ${wait / 1000}s")
            delay(wait)
            q.remaining = Int.MAX_VALUE
        }
    }

    override suspend fun search(scope: Scope, query: String, page: Int): SearchPage {
        if (scope == Scope.CODE && !authenticated) {
            throw ApiException(401, "GitHub only allows code search with a token. Add one in Settings.")
        }
        var attempt = 0
        while (true) {
            waitForQuota(scope)
            val url = "https://api.github.com/search/${scope.path}".toHttpUrl().newBuilder()
                .addQueryParameter("q", query)
                .addQueryParameter("per_page", "100")
                .addQueryParameter("page", page.toString())
                .build()
            val builder = Request.Builder().url(url)
                .header("Accept", "application/vnd.github+json")
                .header("X-GitHub-Api-Version", "2022-11-28")
                .header("User-Agent", "GitSweep-Android")
            if (authenticated) builder.header("Authorization", "Bearer $token")

            val result = try {
                withContext(Dispatchers.IO) {
                    http.newCall(builder.build()).execute().use { resp ->
                        HttpResult(
                            code = resp.code,
                            body = resp.body?.string().orEmpty(),
                            remaining = resp.header("x-ratelimit-remaining")?.toIntOrNull(),
                            reset = resp.header("x-ratelimit-reset")?.toLongOrNull(),
                            retryAfter = resp.header("retry-after")?.toLongOrNull(),
                        )
                    }
                }
            } catch (e: IOException) {
                if (attempt < 3) {
                    log("Network error (${e.message}) — retrying")
                    delay(3_000L * (attempt + 1))
                    attempt++
                    continue
                }
                throw e
            }

            quota(scope).let { q ->
                result.remaining?.let { q.remaining = it }
                result.reset?.let { q.resetAtMs = it * 1000 }
            }

            if (result.code in 200..299) {
                val json = JSONObject(result.body)
                val items = json.optJSONArray("items") ?: JSONArray()
                return SearchPage(
                    total = json.optInt("total_count", 0),
                    incomplete = json.optBoolean("incomplete_results", false),
                    items = (0 until items.length()).mapNotNull { i ->
                        ItemParser.parse(scope, items.getJSONObject(i))
                    },
                )
            }

            val rateLimited = result.code == 429 || (result.code == 403 && (
                result.remaining == 0 || result.retryAfter != null ||
                    result.body.contains("rate limit", ignoreCase = true)))
            if (rateLimited && attempt < 8) {
                val retryAfter = result.retryAfter
                val reset = result.reset
                val waitMs = when {
                    retryAfter != null -> retryAfter * 1000
                    result.remaining == 0 && reset != null ->
                        max(2_000L, reset * 1000 - System.currentTimeMillis() + 1_500)
                    else -> 30_000L * (attempt + 1)
                }
                log("GitHub rate limit — waiting ${waitMs / 1000}s")
                delay(waitMs)
                attempt++
                continue
            }
            if (result.code >= 500 && attempt < 3) {
                delay(3_000L * (attempt + 1))
                attempt++
                continue
            }
            val message = runCatching { JSONObject(result.body).optString("message") }
                .getOrNull().orEmpty().ifBlank { "HTTP ${result.code}" }
            throw ApiException(result.code, message)
        }
    }

    private class HttpResult(
        val code: Int,
        val body: String,
        val remaining: Int?,
        val reset: Long?,
        val retryAfter: Long?,
    )
}

/** Turns one GitHub search hit into a [ResultItem]. */
object ItemParser {
    fun parse(scope: Scope, o: JSONObject): ResultItem? {
        val item = when (scope) {
            Scope.REPOS -> {
                val name = o.str("full_name")
                val topics = o.optJSONArray("topics")?.let { a ->
                    (0 until a.length()).joinToString(", ") { a.optString(it) }
                }.orEmpty()
                ResultItem(
                    scope = scope, key = "repo:$name", title = name, repo = name,
                    description = o.str("description"), url = o.str("html_url"),
                    stars = o.optInt("stargazers_count"),
                    updated = o.str("pushed_at").ifBlank { o.str("updated_at") },
                    extra = listOf(o.str("language"), topics).filter { it.isNotBlank() }.joinToString(" · "),
                )
            }
            Scope.CODE -> {
                val url = o.str("html_url")
                ResultItem(
                    scope = scope, key = url, title = o.str("path"),
                    repo = o.optJSONObject("repository")?.str("full_name"),
                    description = o.str("name"), url = url, stars = null, updated = null, extra = "",
                )
            }
            Scope.ISSUES -> {
                val url = o.str("html_url")
                val kind = if (o.has("pull_request")) "PR" else "Issue"
                ResultItem(
                    scope = scope, key = url, title = "#${o.optInt("number")} ${o.str("title")}",
                    repo = o.str("repository_url").substringAfter("/repos/", "").ifBlank { null },
                    description = o.str("body").take(280), url = url, stars = null,
                    updated = o.str("updated_at"), extra = "$kind · ${o.str("state")}",
                )
            }
            Scope.COMMITS -> {
                val url = o.str("html_url")
                val commit = o.optJSONObject("commit")
                val message = commit?.str("message").orEmpty()
                ResultItem(
                    scope = scope, key = url, title = message.lineSequence().firstOrNull().orEmpty(),
                    repo = o.optJSONObject("repository")?.str("full_name"),
                    description = message.take(280), url = url, stars = null,
                    updated = commit?.optJSONObject("author")?.str("date"), extra = o.str("sha").take(7),
                )
            }
            Scope.USERS -> {
                val url = o.str("html_url")
                ResultItem(
                    scope = scope, key = url, title = o.str("login"), repo = null, description = "",
                    url = url, stars = null, updated = null, extra = o.str("type"),
                )
            }
        }
        return item.takeIf { it.url.isNotBlank() }
    }

    /** optString returns the text "null" for JSON nulls; this returns "" instead. */
    private fun JSONObject.str(key: String): String = if (isNull(key)) "" else optString(key)
}
