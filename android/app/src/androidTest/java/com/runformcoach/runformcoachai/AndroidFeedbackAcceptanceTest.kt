package com.runformcoach.runformcoachai

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test

class AndroidFeedbackAcceptanceTest {
    @get:Rule
    val compose = createComposeRule()

    private val context: Context
        get() = InstrumentationRegistry.getInstrumentation().targetContext

    private lateinit var originalLanguage: AppLanguage

    @Before
    fun rememberLanguage() {
        originalLanguage = AppLanguageManager.selected(context)
    }

    @After
    fun restoreLanguage() {
        AppLanguageManager.set(context, originalLanguage)
    }

    @Test
    fun chineseAnalysisTranslatesMetricNamesBadgesAndEstimates() {
        AppLanguageManager.set(context, AppLanguage.SIMPLIFIED_CHINESE)
        val chinese = AppLanguageManager.wrap(context)
        val result =
            AnalysisResponse(
                summary = "保持轻松自然的步态。",
                confidence = 0.8,
                metrics =
                    listOf(
                        Metric("Trunk lean", 0.9, "Good", "保持轻微前倾。", 5.0, "degrees"),
                        Metric("Vertical oscillation", 0.7, "Moderate", "适当降低上下起伏。"),
                        Metric("Arm crossing (knitting)", 0.65, "Needs work", "手臂沿前后方向摆动。"),
                    ),
                issues = emptyList(),
                videoQualityScore = null,
            )
        compose.setContent {
            CompositionLocalProvider(
                LocalContext provides chinese,
                LocalConfiguration provides chinese.resources.configuration,
            ) {
                runFormTheme { analysisResultScreen(result) }
            }
        }

        listOf("躯干前倾", "垂直振幅", "摆臂横跨中线", "良好", "一般", "需改进", "适当降低上下起伏。")
            .forEach { compose.onNodeWithText(it).assertExists() }
        compose.onAllNodesWithText("躯干前倾", substring = true).assertCountEquals(3)
        listOf("Trunk lean", "Vertical oscillation", "Arm crossing (knitting)", "Good", "Moderate", "Needs work")
            .forEach { compose.onNodeWithText(it).assertDoesNotExist() }
    }

    @Test
    fun checkForUpdatesShowsVersionAndFallsBackToBrowser() {
        AppLanguageManager.set(context, AppLanguage.SIMPLIFIED_CHINESE)
        val requests = mutableListOf<Intent>()
        val chinese =
            object : ContextWrapper(AppLanguageManager.wrap(context)) {
                override fun startActivity(intent: Intent) {
                    requests.add(intent)
                    if (intent.`package` == "com.android.vending") throw ActivityNotFoundException()
                }
            }

        compose.setContent {
            CompositionLocalProvider(
                LocalContext provides chinese,
                LocalConfiguration provides chinese.resources.configuration,
            ) {
                runFormTheme { appUpdateCard() }
            }
        }

        compose.onNodeWithText("当前版本 ${BuildConfig.VERSION_NAME}").assertExists()
        compose.onNodeWithText("检查更新").assertExists()
        compose.onNodeWithTag("profile_check_for_updates").performClick()
        compose.runOnIdle {
            assertEquals(listOf("com.android.vending", null), requests.map { it.`package` })
            requests.forEach { request ->
                assertEquals(Intent.ACTION_VIEW, request.action)
                assertEquals("https://play.google.com/store/apps/details?id=ai.movenova", request.dataString)
            }
        }
    }
}
