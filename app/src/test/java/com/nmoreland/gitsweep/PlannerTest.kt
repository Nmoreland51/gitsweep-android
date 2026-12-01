package com.nmoreland.gitsweep

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PlannerTest {

    @Test
    fun keywordTermsDropFillerWords() {
        assertEquals(
            listOf("ps4", "game", "mod"),
            KeywordPlanner.terms("Find me every single PS4 game mod on here"),
        )
    }

    @Test
    fun keywordRepoQueriesKeepEveryTerm() {
        val plan = KeywordPlanner.plan("every ps4 game mod", setOf(Scope.REPOS))
        val queries = plan.queries.getValue(Scope.REPOS)
        assertEquals("topic:ps4 game mod", queries.first())
        assertEquals("ps4 game mods in:name,description,topics,readme", queries.last())
        assertTrue("ps4 game mod in:name,description,topics" in queries)
        assertTrue("topic:ps4-game-mod" in queries)
        for (q in queries) {
            val text = q.replace("topic:", "").replace("-", " ")
            for (term in listOf("ps4", "game", "mod")) assertTrue("$q is missing $term", text.contains(term))
        }
    }

    @Test
    fun keywordPlanOnlyIncludesChosenScopes() {
        val plan = KeywordPlanner.plan("goldhen plugin", setOf(Scope.CODE, Scope.ISSUES))
        assertEquals(setOf(Scope.CODE, Scope.ISSUES), plan.queries.keys)
    }

    @Test
    fun parsesClaudeJsonWrappedInProse() {
        val reply = "Here you go:\n```json\n{\"REPOS\": [\"ps4 mod\", \"topic:goldhen\", \"ps4 mod\"], " +
            "\"code\": [\"goldhen plugin\"], \"USERS\": [\"x\"]}\n```"
        val plan = PlanParser.parse(reply, setOf(Scope.REPOS, Scope.CODE))
        assertEquals(listOf("ps4 mod", "topic:goldhen"), plan.queries[Scope.REPOS])
        assertEquals(listOf("goldhen plugin"), plan.queries[Scope.CODE])
        assertFalse(plan.queries.containsKey(Scope.USERS))
    }

    @Test(expected = IllegalArgumentException::class)
    fun replyWithoutJsonIsAnError() {
        PlanParser.parse("Sorry, I can't help with that.", setOf(Scope.REPOS))
    }

    @Test
    fun issueQueriesGetIssueAndPrVariants() {
        val plan = PlanNormalizer.normalize(
            SearchPlan(
                mapOf(
                    Scope.ISSUES to listOf("ps4 mod", "goldhen is:issue", "crash type:pr"),
                    Scope.REPOS to listOf("ps4 mod"),
                )
            )
        )
        assertEquals(
            listOf("ps4 mod is:issue", "ps4 mod is:pull-request", "goldhen is:issue", "crash type:pr"),
            plan.queries[Scope.ISSUES],
        )
        assertEquals(listOf("ps4 mod"), plan.queries[Scope.REPOS])
    }

    @Test
    fun csvEscapesCommasQuotesAndNewlines() {
        assertEquals("plain", Csv.escape("plain"))
        assertEquals("\"a, b\"", Csv.escape("a, b"))
        assertEquals("\"say \"\"hi\"\"\"", Csv.escape("say \"hi\""))
        assertEquals("line one line two", Csv.escape("line one\nline two"))
    }
}
