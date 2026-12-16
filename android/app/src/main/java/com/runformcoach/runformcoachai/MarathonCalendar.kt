package com.runformcoach.runformcoachai

import java.time.DayOfWeek
import java.time.LocalDate
import java.time.temporal.ChronoUnit
import java.time.temporal.TemporalAdjusters
import kotlin.math.roundToInt

enum class MarathonRace(
    val raceName: String,
    date: String?,
    val hasKnownCourse: Boolean = true,
) {
    TOKYO("Tokyo", "2027-03-07"),
    BOSTON("Boston", "2027-04-19"),
    LONDON("London", "2027-04-25"),
    CAPE_TOWN("Cape Town", "2027-05-23", false),
    SYDNEY("Sydney", "2027-08-29"),
    BERLIN("Berlin", "2027-09-26"),
    CHICAGO("Chicago", "2027-10-10"),
    NEW_YORK("New York City", "2027-11-07"),
    CUSTOM("Custom race", null, false),
    ;

    val presetDate: LocalDate? = date?.let(LocalDate::parse)
}

object MarathonCalendar {
    val weekdays = listOf("Mon", "Tue", "Wed", "Thu", "Fri", "Sat", "Sun")
    const val RACE_DISTANCE_KM = 42.195

    fun suggestedStart(
        race: LocalDate,
        weeks: Int,
    ): LocalDate = race.monday().minusWeeks(weeks.toLong() - 1)

    fun valid(
        start: LocalDate?,
        race: LocalDate?,
    ): Boolean = start != null && race != null && ChronoUnit.DAYS.between(start, race) in 1..364

    fun schedule(
        template: TrainingPlanResponse,
        start: LocalDate,
        race: LocalDate,
        raceName: String,
        knownCourse: Boolean,
    ): TrainingPlanResponse {
        require(valid(start, race))
        val block = requireNotNull(template.marathonPlan)
        val source = block.weeks.sortedBy { it.week }
        require(source.isNotEmpty())
        val startMonday = start.monday()
        val count = ChronoUnit.WEEKS.between(startMonday, race.monday()).toInt() + 1

        val weeks =
            (0 until count).map { index ->
                val progress = if (count == 1) 1.0 else index.toDouble() / (count - 1)
                val week = source[(progress * (source.size - 1)).roundToInt()]
                val monday = startMonday.plusWeeks(index.toLong())
                val first = maxOf(monday, start)
                val last = minOf(monday.plusDays(6), race)
                val isRaceWeek = last == race
                val workouts = week.workouts.mapNotNull { workout -> scheduleWorkout(workout, monday, first, last, race) }
                val scheduledWorkouts =
                    if (isRaceWeek) {
                        workouts +
                            PlannedWorkout(
                                day = weekdays[race.dayOfWeek.value - 1],
                                title = "Marathon Race",
                                category = "Race",
                                intensity = "race",
                                details = "",
                                purpose = "",
                                distanceKm = RACE_DISTANCE_KM,
                                durationMinutes = null,
                                coachingFocus = null,
                                scheduledDate = race.toString(),
                            )
                    } else {
                        workouts
                    }
                week
                    .copy(
                        week = index + 1,
                        phase = if (isRaceWeek) "Taper" else week.phase,
                        keyWorkout = if (ChronoUnit.DAYS.between(last, race) <= 6) "" else week.keyWorkout,
                        terrainFocus = if (knownCourse) week.terrainFocus else null,
                        startDate = first.toString(),
                        endDate = last.toString(),
                    ).withScheduledWorkouts(scheduledWorkouts)
            }

        return template.copy(
            marathonPlan =
                block.copy(
                    race = raceName,
                    totalWeeks = count,
                    courseProfile = if (knownCourse) block.courseProfile else null,
                    elevationNote = if (knownCourse) block.elevationNote else null,
                    weeks = weeks,
                    startDate = start.toString(),
                    raceDate = race.toString(),
                ),
        )
    }

    private fun scheduleWorkout(
        workout: PlannedWorkout,
        monday: LocalDate,
        first: LocalDate,
        last: LocalDate,
        race: LocalDate,
    ): PlannedWorkout? {
        val weekday = weekdays.indexOf(workout.day)
        if (weekday < 0) return null
        val day = monday.plusDays(weekday.toLong())
        val daysUntilRace = ChronoUnit.DAYS.between(day, race)
        if (day !in first..last || daysUntilRace < 3) return null
        if (daysUntilRace <= 6 && !workout.category.equals("Easy", ignoreCase = true)) return null
        val distance = workout.distanceKm
        return workout.copy(
            scheduledDate = day.toString(),
            distanceKm = if (daysUntilRace <= 6 && distance != null) minOf(distance, 5.0) else distance,
        )
    }

    private fun LocalDate.monday(): LocalDate = with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
}

fun MarathonPlanWeek.withScheduledWorkouts(workouts: List<PlannedWorkout>): MarathonPlanWeek {
    if (startDate == null) return copy(workouts = workouts)
    return copy(
        workouts = workouts.sortedBy { it.scheduledDate },
        targetKm = workouts.sumOf { it.distanceKm ?: 0.0 },
        longRunKm = workouts.filter { it.title.equals("Long Run", ignoreCase = true) }.maxOfOrNull { it.distanceKm ?: 0.0 } ?: 0.0,
    )
}
