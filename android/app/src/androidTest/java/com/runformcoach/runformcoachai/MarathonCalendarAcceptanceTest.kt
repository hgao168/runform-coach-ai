package com.runformcoach.runformcoachai

import android.content.res.Configuration
import android.view.View
import android.widget.DatePicker
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import androidx.test.espresso.Espresso.onView
import androidx.test.espresso.UiController
import androidx.test.espresso.ViewAction
import androidx.test.espresso.action.ViewActions.click
import androidx.test.espresso.matcher.ViewMatchers.isAssignableFrom
import androidx.test.espresso.matcher.ViewMatchers.withId
import androidx.test.platform.app.InstrumentationRegistry
import org.hamcrest.Matcher
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import java.lang.reflect.Proxy
import java.time.LocalDate
import java.util.Locale

class MarathonCalendarAcceptanceTest {
    @get:Rule
    val compose = createComposeRule()

    @Test
    fun switchesOfficialPresetPreservesManualStartAndAllowsCustomRaceDate() {
        val api =
            Proxy.newProxyInstance(RunFormApi::class.java.classLoader, arrayOf(RunFormApi::class.java)) { _, _, _ ->
                error("The date controls do not call the network")
            } as RunFormApi
        val vm = MarathonPlanViewModel(api)
        compose.setContent {
            runFormTheme { marathonplanScreen(vm = vm) }
        }
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val list = compose.onNodeWithTag("marathon_setup_list")
        list.performScrollToNode(hasTestTag("marathon_major"))
        compose.onNodeWithTag("marathon_major").performClick()
        compose.onNodeWithText(context.getString(R.string.marathon_london)).performClick()
        compose.runOnIdle { assertEquals(LocalDate.of(2027, 4, 25), vm.raceDay) }

        list.performScrollToNode(hasTestTag("marathon_start_date"))
        compose.onNodeWithTag("marathon_start_date").performClick()
        selectDate(2027, 3, 10)
        compose.runOnIdle { assertEquals(LocalDate.of(2027, 3, 10), vm.startDay) }

        list.performScrollToNode(hasTestTag("marathon_major"))
        compose.onNodeWithTag("marathon_major").performClick()
        compose.onNodeWithText(context.getString(R.string.marathon_custom)).performClick()
        list.performScrollToNode(hasTestTag("marathon_generate"))
        compose.onNodeWithTag("marathon_generate").assertIsNotEnabled()

        list.performScrollToNode(hasTestTag("marathon_race_date"))
        compose.onNodeWithTag("marathon_race_date").performClick()
        selectDate(2027, 5, 23)
        compose.runOnIdle {
            assertEquals(LocalDate.of(2027, 3, 10), vm.startDay)
            assertEquals(LocalDate.of(2027, 5, 23), vm.raceDay)
        }
    }

    @Test
    fun datedRaceMenuSubmitsNameDistanceAndExplicitDates() {
        var request: Triple<String, Double, RacePlanDates>? = null
        compose.setContent {
            runFormTheme {
                racePlanContent(
                    account = "test-runner",
                    days = setOf("Wed", "Sun"),
                    initialWeeklyKm = "",
                    plan = null,
                    loading = false,
                    error = null,
                    onDaysChange = {},
                    onGenerate = { target, km, dates -> request = Triple(target, km, dates) },
                )
            }
        }

        val list = compose.onNodeWithTag("race_setup_list")
        list.performScrollToNode(hasTestTag("race_name"))
        compose.onNodeWithTag("race_name").performTextInput("Spring Road Race")
        list.performScrollToNode(hasTestTag("race_distance_2"))
        compose.onNodeWithTag("race_distance_2").performClick()
        list.performScrollToNode(hasTestTag("race_generate"))
        compose.onNodeWithTag("race_generate").assertIsNotEnabled()

        list.performScrollToNode(hasTestTag("race_start_date"))
        compose.onNodeWithTag("race_start_date").performClick()
        selectDate(2027, 3, 10)
        list.performScrollToNode(hasTestTag("race_date"))
        compose.onNodeWithTag("race_date").performClick()
        selectDate(2027, 4, 19)
        list.performScrollToNode(hasTestTag("race_generate"))
        compose.onNodeWithTag("race_generate").assertIsNotEnabled()
        list.performScrollToNode(hasTestTag("race_weekly_km"))
        compose.onNodeWithTag("race_weekly_km").performTextInput("0")
        list.performScrollToNode(hasTestTag("race_generate"))
        compose.onNodeWithTag("race_generate").assertIsNotEnabled()
        list.performScrollToNode(hasTestTag("race_weekly_km"))
        compose.onNodeWithTag("race_weekly_km").performTextClearance()
        compose.onNodeWithTag("race_weekly_km").performTextInput("30")
        list.performScrollToNode(hasTestTag("race_generate"))
        compose.onNodeWithTag("race_generate").performClick()
        compose.runOnIdle {
            assertEquals(
                Triple("Half Marathon", 30.0, RacePlanDates("Spring Road Race", LocalDate.of(2027, 3, 10), LocalDate.of(2027, 4, 19))),
                request,
            )
        }
    }

    @Test
    fun datedRaceNameIsPreservedWhenTitleAlsoMatchesWorkoutCopy() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val chinese = context.createConfigurationContext(Configuration(context.resources.configuration).apply { setLocale(Locale.CHINA) })
        val workout =
            PlannedWorkout(
                day = "Mon",
                title = "Race-pace session",
                category = "Race",
                intensity = "race",
                details = "",
                purpose = "",
                distanceKm = 10.0,
                durationMinutes = null,
                coachingFocus = null,
                scheduledDate = "2027-04-19",
            )
        compose.setContent {
            CompositionLocalProvider(
                LocalContext provides chinese,
                LocalConfiguration provides chinese.resources.configuration,
            ) {
                runFormTheme { marathonworkoutCard(workout) }
            }
        }
        compose.onNodeWithText("Race-pace session").assertExists()
        compose.onNodeWithText(chinese.getString(R.string.race_calendar_quality)).assertDoesNotExist()
    }

    private fun selectDate(
        year: Int,
        month: Int,
        day: Int,
    ) {
        onView(isAssignableFrom(DatePicker::class.java)).perform(
            object : ViewAction {
                override fun getConstraints(): Matcher<View> = isAssignableFrom(DatePicker::class.java)

                override fun getDescription(): String = "Set the date"

                override fun perform(
                    uiController: UiController,
                    view: View,
                ) {
                    (view as DatePicker).updateDate(year, month - 1, day)
                    uiController.loopMainThreadUntilIdle()
                }
            },
        )
        onView(withId(android.R.id.button1)).perform(click())
    }
}
