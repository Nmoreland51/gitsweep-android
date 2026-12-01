package com.nmoreland.gitsweep

import android.graphics.Bitmap
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performTextInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.io.FileOutputStream

/**
 * Drives the real app on an emulator in CI: types a prompt, runs a live sweep against GitHub,
 * and saves screenshots of each screen. No mock data — results come from the GitHub API.
 */
@RunWith(AndroidJUnit4::class)
class ScreenshotTour {

    @get:Rule
    val rule = createAndroidComposeRule<MainActivity>()

    private val instrumentation get() = InstrumentationRegistry.getInstrumentation()

    private fun shot(name: String) {
        rule.waitForIdle()
        Thread.sleep(1_000)
        val bitmap = instrumentation.uiAutomation.takeScreenshot() ?: return
        val dir = File(instrumentation.targetContext.getExternalFilesDir(null), "screenshots").apply { mkdirs() }
        FileOutputStream(File(dir, "$name.png")).use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    @Test
    fun tour() {
        // CI passes its own short-lived token so GitHub allows 30 searches/min.
        val token = InstrumentationRegistry.getArguments().getString("ghToken").orEmpty()
        val settings = Settings(instrumentation.targetContext)
        settings.githubToken = token
        settings.maxPerScope = 300 // keeps the CI run short; the app's default is no limit

        // Keyword plan + repos only, so the tour runs without an Anthropic key.
        rule.onNodeWithTag("claudeSwitch").performClick()
        for (label in listOf("Code", "Issues & PRs", "Commits", "Users")) {
            rule.onNodeWithText(label).performClick()
        }
        rule.onNodeWithText("What should I find on GitHub?").performTextInput("every PS4 game mod")
        shot("1-home")

        rule.onNodeWithText("Sweep GitHub").performClick()
        rule.waitUntil(timeoutMillis = 120_000) {
            rule.onAllNodes(hasText("GitHub calls", substring = true)).fetchSemanticsNodes().isNotEmpty() &&
                rule.onAllNodes(hasText("Repos:", substring = true)).fetchSemanticsNodes().isNotEmpty()
        }
        shot("2-sweeping")

        rule.waitUntil(timeoutMillis = 600_000) {
            rule.onAllNodes(hasText("Done:", substring = true)).fetchSemanticsNodes().isNotEmpty()
        }
        rule.onNode(hasScrollToIndexAction()).performScrollToIndex(5)
        shot("3-results")

        rule.onNodeWithContentDescription("Settings").performClick()
        shot("4-settings")
    }
}
