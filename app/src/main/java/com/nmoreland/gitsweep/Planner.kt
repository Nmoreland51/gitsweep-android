package com.nmoreland.gitsweep

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.TimeUnit

/**
 * Uses Claude to turn a plain-English request into many GitHub search queries.
 * One Claude call per sweep. No content filtering is added by the app; Claude itself
 * may decline some requests, in which case the app falls back to [KeywordPlanner].
 */
class ClaudePlanner(private val apiKey: String, private val model: String) {

    private val http = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(180, TimeUnit.SECONDS)
        .build()

    suspend fun plan(prompt: String, scopes: Set<Scope>): SearchPlan {
        val userText = "Request: $prompt\nPlan queries for these scopes only: " +
            scopes.joinToString(", ") { it.name }
        val body = JSONObject()
            .put("model", model)
            .put("max_tokens", 4096)
            .put("system", SYSTEM_PROMPT)
            .put("messages", JSONArray().put(JSONObject().put("role", "user").put("content", userText)))
        val request = Request.Builder()
            .url("https://api.anthropic.com/v1/messages")
            .header("x-api-key", apiKey)
            .header("anthropic-version", "2023-06-01")
            .post(body.toString().toRequestBody("application/json".toMediaType()))
            .build()

        val (code, text) = withContext(Dispatchers.IO) {
            http.newCall(request).execute().use { it.code to it.body?.string().orEmpty() }
        }
        if (code !in 200..299) {
            val msg = runCatching { JSONObject(text).getJSONObject("error").optString("message") }
                .getOrNull().orEmpty()
            throw ApiException(code, "Claude API error $code: ${msg.ifBlank { text.take(200) }}")
        }
        val content = JSONObject(text).optJSONArray("content") ?: JSONArray()
        val reply = (0 until content.length())
            .map { content.getJSONObject(it) }
            .filter { it.optString("type") == "text" }
            .joinToString("\n") { it.optString("text") }
        return PlanParser.parse(reply, scopes)
    }

    companion object {
        val SYSTEM_PROMPT = """
            You turn a person's plain-English request into GitHub search API queries so an app can sweep GitHub as completely as possible.
            Reply with ONLY a JSON object and no other text, shaped like:
            {"REPOS": ["..."], "CODE": ["..."], "ISSUES": ["..."], "COMMITS": ["..."], "USERS": ["..."]}
            Include only the scopes you are asked for.
            Rules:
            - Use GitHub search syntax: topic:, language:, in:name,description,topics,readme, user:, org:, stars:, path:, filename:, extension:, quotes for exact phrases.
            - Maximise recall. Cover synonyms, abbreviations, alternate spellings, related platforms and tools, common topic tags, and specific well-known projects in the area. The app runs every query and de-duplicates, so overlap is fine.
            - REPOS: 10 to 40 queries. Put in:name,description,topics,readme on the broad ones so README text is searched.
            - CODE: 3 to 10 queries. Every code query must contain at least one plain search word, not only qualifiers.
            - ISSUES, COMMITS, USERS: 3 to 10 queries each.
            - Do not add sort:, created:, pushed:, author-date: or committer-date: qualifiers. The app slices by date itself.
            - Keep each query under 250 characters with at most 5 AND/OR/NOT operators.
        """.trimIndent()
    }
}

/** Extracts the query lists from Claude's reply, even if it wrapped the JSON in prose or a code fence. */
object PlanParser {
    fun parse(text: String, scopes: Set<Scope>): SearchPlan {
        val start = text.indexOf('{')
        val end = text.lastIndexOf('}')
        require(start >= 0 && end > start) {
            "Claude didn't return a search plan. Its reply began: ${text.take(160)}"
        }
        val json = JSONObject(text.substring(start, end + 1))
        val found = LinkedHashMap<Scope, List<String>>()
        val keys = json.keys()
        while (keys.hasNext()) {
            val key = keys.next()
            val scope = Scope.parse(key) ?: continue
            if (scope !in scopes) continue
            val arr = json.optJSONArray(key) ?: continue
            val queries = (0 until arr.length())
                .map { arr.optString(it).trim() }
                .filter { it.isNotEmpty() && it.length <= 256 }
            found[scope] = (found[scope].orEmpty() + queries).distinct()
        }
        val ordered = Scope.entries.filter { !found[it].isNullOrEmpty() }.associateWith { found.getValue(it) }
        require(ordered.isNotEmpty()) { "Claude's plan had no usable queries." }
        return SearchPlan(ordered)
    }
}

/** Fixes up any plan (Claude's or keyword) so GitHub accepts every query. */
object PlanNormalizer {
    private val issueKind = Regex("\\b(is|type):(issue|pr|pull-request)\\b", RegexOption.IGNORE_CASE)

    fun normalize(plan: SearchPlan): SearchPlan = SearchPlan(
        plan.queries.mapValues { (scope, queries) ->
            if (scope != Scope.ISSUES) {
                queries
            } else {
                // GitHub rejects issue searches that don't say "is:issue" or "is:pull-request".
                queries.flatMap { q ->
                    if (issueKind.containsMatchIn(q)) listOf(q) else listOf("$q is:issue", "$q is:pull-request")
                }.distinct()
            }
        }
    )
}

/** Free, offline planner: strips filler words and builds topic/README variants. */
object KeywordPlanner {
    private val filler = setOf(
        "find", "me", "every", "single", "all", "any", "on", "here", "the", "a", "an", "of", "for",
        "in", "to", "github", "git", "repo", "repos", "repository", "repositories", "list", "show",
        "search", "look", "that", "which", "with", "and", "or", "last", "one", "ones", "please",
        "i", "want", "get", "give", "can", "you", "some", "there", "are", "is", "what", "where",
        "about", "related", "my", "need", "looking",
    )
    private val topicSafe = Regex("^[a-z0-9][a-z0-9-]*$")

    fun terms(prompt: String): List<String> {
        val words = prompt.lowercase()
            .split(Regex("[^a-z0-9+#.\\-]+"))
            .map { it.trim('.', '-') }
            .filter { it.isNotBlank() }
        val kept = words.filter { it !in filler }
        return kept.ifEmpty { words }.distinct()
    }

    fun plan(prompt: String, scopes: Set<Scope>): SearchPlan {
        val t = terms(prompt)
        val phrase = t.joinToString(" ").ifBlank { prompt.trim() }
        val plan = LinkedHashMap<Scope, List<String>>()
        for (scope in Scope.entries) {
            if (scope !in scopes) continue
            plan[scope] = when (scope) {
                Scope.REPOS -> repoQueries(t, phrase)
                else -> variants(t).ifEmpty { listOf(phrase) }
            }
        }
        return SearchPlan(plan)
    }

    /**
     * Every query keeps all the terms (GitHub ANDs them), just matched in different places.
     * Most precise first (topic tags), README matches last, so if the max-results stop is hit
     * early it's the loosest matches that get left out.
     */
    private fun repoQueries(t: List<String>, phrase: String): List<String> {
        val out = LinkedHashSet<String>()
        for (i in t.indices) {
            if (!topicSafe.matches(t[i])) continue
            val rest = t.filterIndexed { j, _ -> j != i }.joinToString(" ")
            out += "topic:${t[i]} $rest".trim()
        }
        for (i in 0 until t.size - 1) {
            val pair = "${t[i]}-${t[i + 1]}"
            if (!topicSafe.matches(pair)) continue
            val rest = t.filterIndexed { j, _ -> j != i && j != i + 1 }.joinToString(" ")
            out += "topic:$pair $rest".trim()
        }
        if (t.size > 2) {
            val all = t.joinToString("-")
            if (topicSafe.matches(all)) out += "topic:$all"
        }
        for (p in variants(t)) out += "$p in:name,description,topics"
        for (p in variants(t)) out += "$p in:name,description,topics,readme"
        if (out.isEmpty()) out += phrase
        return out.toList()
    }

    /** The phrase, plus the same phrase with the last word's plural/singular swapped. */
    fun variants(t: List<String>): List<String> {
        if (t.isEmpty()) return emptyList()
        val last = t.last()
        val swapped = when {
            last.length > 3 && last.endsWith("s") && !last.endsWith("ss") -> last.dropLast(1)
            last.length > 2 && last.all { it.isLetter() } && !last.endsWith("s") -> last + "s"
            else -> null
        }
        val base = t.joinToString(" ")
        return listOfNotNull(base, swapped?.let { (t.dropLast(1) + it).joinToString(" ") }).distinct()
    }
}
