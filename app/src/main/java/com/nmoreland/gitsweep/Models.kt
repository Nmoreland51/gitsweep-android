package com.nmoreland.gitsweep

/** The GitHub search endpoints the app can sweep. */
enum class Scope(
    val label: String,
    /** Path segment under https://api.github.com/search/ */
    val path: String,
    /** Date qualifier used to split a big search into slices; null = GitHub offers none. */
    val dateField: String?,
) {
    REPOS("Repos", "repositories", "created"),
    CODE("Code", "code", null),
    ISSUES("Issues & PRs", "issues", "created"),
    COMMITS("Commits", "commits", "author-date"),
    USERS("Users", "users", "created");

    companion object {
        fun parse(name: String): Scope? {
            val n = name.uppercase().filter { it.isLetter() }
            return entries.firstOrNull { it.name == n } ?: when (n) {
                "REPO", "REPOSITORY", "REPOSITORIES" -> REPOS
                "ISSUE", "PRS", "PULLREQUESTS", "ISSUESPRS", "ISSUESANDPRS" -> ISSUES
                "COMMIT" -> COMMITS
                "USER" -> USERS
                else -> null
            }
        }
    }
}

data class ResultItem(
    val scope: Scope,
    /** Unique key used to de-duplicate results across overlapping searches. */
    val key: String,
    val title: String,
    val repo: String?,
    val description: String,
    val url: String,
    val stars: Int?,
    val updated: String?,
    val extra: String,
)

data class SearchPage(val total: Int, val incomplete: Boolean, val items: List<ResultItem>)

data class SearchPlan(val queries: Map<Scope, List<String>>) {
    val size: Int get() = queries.values.sumOf { it.size }
}

/** One page of one GitHub search. Abstracted so the sweep logic can be unit-tested offline. */
interface SearchApi {
    suspend fun search(scope: Scope, query: String, page: Int): SearchPage
}

class ApiException(val code: Int, message: String) : Exception(message)
