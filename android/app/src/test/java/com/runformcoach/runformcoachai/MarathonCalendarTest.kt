package com.runformcoach.runformcoachai

import com.google.gson.Gson
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.time.LocalDate

class MarathonCalendarTest {
    @Test
    fun presetsUseEightOfficialDatesAndCustomIsManual() {
        assertEquals(
            listOf(
                "2027-03-07",
                "2027-04-19",
                "2027-04-25",
                "2027-05-23",
                "2027-08-29",
                "2027-09-26",
                "2027-10-10",
                "2027-11-07",
            ),
            MarathonRace.entries.mapNotNull { it.presetDate?.toString() },
        )
        assertEquals("London", MarathonRace.LONDON.raceName)
        assertFalse(MarathonRace.CAPE_TOWN.hasKnownCourse)
        assertNull(MarathonRace.CUSTOM.presetDate)
    }

    @Test
    fun mondayRaceClipsFirstWeekAndKeepsRaceDateInAccountWireFormat() {
        val template = fixturePlan()
        val start = LocalDate.parse("2027-04-07")
        val race = requireNotNull(MarathonRace.BOSTON.presetDate)
        assertFalse(MarathonCalendar.valid(race, race))
        assertFalse(MarathonCalendar.valid(start.minusYears(1), race))
        val response = MarathonCalendar.schedule(template, start, race, "Custom race", false)
        val block = requireNotNull(response.marathonPlan)
        assertEquals(start.toString(), block.startDate)
        assertEquals(race.toString(), block.raceDate)
        assertEquals("Custom race", block.race)
        assertNull(block.courseProfile)
        assertNull(block.elevationNote)
        assertEquals(listOf("2027-04-07", "2027-04-12", "2027-04-19"), block.weeks.map { it.startDate })
        assertTrue(block.weeks[1].workouts.isEmpty())
        val raceWorkout =
            block.weeks
                .last()
                .workouts
                .single()
        assertEquals("Mon", raceWorkout.day)
        assertEquals("2027-04-19", raceWorkout.scheduledDate)
        assertEquals(MarathonCalendar.RACE_DISTANCE_KM, raceWorkout.distanceKm)
        assertEquals(response, Gson().fromJson(Gson().toJson(response), TrainingPlanResponse::class.java))
        assertNull(Gson().fromJson(Gson().toJson(template), TrainingPlanResponse::class.java).marathonPlan?.raceDate)
    }

    private fun fixturePlan(): TrainingPlanResponse {
        val workout = PlannedWorkout("Sun", "Long Run", "Marathon", "", "", "", 20.0, null, null)
        val week = MarathonPlanWeek(1, "BuildUp", 20.0, 20.0, listOf(workout))
        return TrainingPlanResponse(
            summary = "Template",
            plannedWeeklyKm = 20.0,
            runningDays = 1,
            workouts = emptyList(),
            marathonPlan = MarathonPlan("Berlin", "AM", 1, listOf(week), "Flat", "Flat"),
        )
    }
}
