package com.runformcoach.runformcoachai

import com.google.gson.Gson
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.time.LocalDate

class RaceCalendarTest {
    @Test
    fun deployedTemplatesProduceDistanceWorkoutsAndOneExactRaceDay() {
        val gson = Gson()
        val dates = RacePlanDates("City road race", LocalDate.of(2027, 3, 3), LocalDate.of(2027, 4, 19))
        assertEquals(8, dates.weeks)
        assertNull(RaceCalendar.planWeeks(dates.race, dates.start))
        assertNull(RaceCalendar.planWeeks(dates.start, dates.race.plusYears(1)))
        for ((target, km) in listOf("5K" to 5.0, "10K" to 10.0, "Half Marathon" to 21.0975)) {
            val template = gson.fromJson(fixture.replace("10K", target), TrainingPlanResponse::class.java)
            val scheduled = RaceCalendar.schedule(template, dates)
            val block = requireNotNull(scheduled.racePlan)
            assertEquals("City road race", block.raceName)
            assertEquals("2027-03-03", block.startDate)
            assertEquals("2027-04-19", block.raceDate)
            val workouts = block.weeks.flatMap { it.workouts }
            assertTrue(
                workouts.any {
                    it.details ==
                        template.racePlan
                            ?.weeks
                            ?.first()
                            ?.keyWorkout
                },
            )
            assertFalse(
                workouts.any {
                    it.category == "Marathon" ||
                        it.coachingFocus?.contains("Advanced Marathoning") == true ||
                        it.details.contains("marathon-pace finish", ignoreCase = true)
                },
            )
            val race = workouts.single { it.category == "Race" }
            assertEquals(km, race.distanceKm)
            assertEquals("2027-04-19", race.scheduledDate)
            assertEquals("Mon", race.day)
            assertEquals(scheduled, gson.fromJson(gson.toJson(scheduled), TrainingPlanResponse::class.java))
        }
    }

    private val fixture =
        """
        {"summary":"Next week: 27 km across 4 running day(s), targeting 10K.","target":"10K","current_weekly_km":27,"planned_weekly_km":27,"running_days":4,"injury_adjusted":false,"workouts":[{"day":"Mon","title":"Easy Run","category":"Easy","intensity":"Zone 2 / easy","details":"Conversational pace. Finish feeling fresh.","purpose":"Build aerobic volume with low fatigue.","distance_km":6,"duration_minutes":null,"coaching_focus":null},{"day":"Tue","title":"Strength / Mobility","category":"Strength","intensity":"Low","details":"Glute bridge, side plank, clamshell, calf raises, hip mobility.","purpose":"Improve running durability and support better form.","distance_km":null,"duration_minutes":15,"coaching_focus":null},{"day":"Wed","title":"Tempo Run","category":"Quality","intensity":"Moderate","details":"Warm up 10 min, then 2 × 8 min comfortably hard with 3 min easy, cool down.","purpose":"Improve speed endurance while keeping the session controlled.","distance_km":6,"duration_minutes":null,"coaching_focus":null},{"day":"Thu","title":"Form Drills + Mobility","category":"Mobility","intensity":"Low","details":"A-skip, wall drill, posture drill, light hip mobility.","purpose":"Reinforce efficient movement without adding much fatigue.","distance_km":null,"duration_minutes":15,"coaching_focus":null},{"day":"Fri","title":"Recovery Run","category":"Recovery","intensity":"Very easy","details":"Short and relaxed. Skip if tired or sore.","purpose":"Add low-stress frequency without accumulating fatigue before the long run.","distance_km":6,"duration_minutes":null,"coaching_focus":null},{"day":"Sun","title":"Long Run","category":"Long","intensity":"Zone 2 / easy","details":"Keep a steady rhythm. Do not turn this into a tempo run.","purpose":"Main endurance stimulus of the week.","distance_km":9.5,"duration_minutes":null,"coaching_focus":null}],"notes":["12-week 10K training block generated with periodized phases (Base → BuildUp → Peak → Taper).","Plan uses a conservative weekly progression from your current volume.","Keep easy runs conversational; do not race the easy days.","Stop or reduce volume if pain changes your stride or gets worse during the run."],"connected_analysis_used":false,"marathon_plan":null,"race_plan":{"target":"10K","total_weeks":12,"level":"Intermediate","weeks":[{"week":4,"phase":"BuildUp","target_km":26,"long_run_km":10,"key_workout":"10K pace reps: 3 × 10 min at goal 10K pace with 3 min easy recovery.","workouts":[{"day":"Mon","title":"Easy Run","category":"Easy","intensity":"Zone 2 / easy","details":"Conversational pace. Focus on smooth form and relaxed shoulders.","purpose":"Add low-stress aerobic volume.","distance_km":4.5,"duration_minutes":null,"coaching_focus":"Advanced Marathoning progression"},{"day":"Wed","title":"Marathon Pace Session","category":"Marathon","intensity":"Moderate to moderately hard","details":"Marathon-pace session: 3 x 4-5 km at MP with 1 km float jog.","purpose":"Build marathon pace durability and economy.","distance_km":6,"duration_minutes":null,"coaching_focus":"Advanced Marathoning progression"},{"day":"Fri","title":"Medium Long Run","category":"Marathon","intensity":"Zone 2 steady","details":"Steady aerobic run at relaxed effort, slightly longer than easy days.","purpose":"Increase aerobic volume without excessive fatigue.","distance_km":5.5,"duration_minutes":null,"coaching_focus":"Advanced Marathoning progression"},{"day":"Sun","title":"Long Run","category":"Marathon","intensity":"Zone 2 / easy-moderate","details":"Include controlled marathon-pace finish in selected weeks.","purpose":"Primary marathon-specific endurance stimulus.","distance_km":10,"duration_minutes":null,"coaching_focus":"Advanced Marathoning progression"}]}]}}
        """.trimIndent()
}
