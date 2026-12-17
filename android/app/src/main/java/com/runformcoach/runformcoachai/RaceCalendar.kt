package com.runformcoach.runformcoachai

import java.time.DayOfWeek
import java.time.LocalDate
import java.time.temporal.ChronoUnit
import java.time.temporal.TemporalAdjusters
import kotlin.math.roundToInt

data class RacePlanDates(
    val name: String,
    val start: LocalDate,
    val race: LocalDate,
) {
    val weeks: Int?
        get() = RaceCalendar.planWeeks(start, race)
}

object RaceCalendar {
    val targets = listOf("5K", "10K", "Half Marathon")

    fun distance(target: String): Double? =
        when (target) {
            "5K" -> 5.0
            "10K" -> 10.0
            "Half Marathon" -> 21.0975
            else -> null
        }

    fun planWeeks(
        start: LocalDate,
        race: LocalDate,
    ): Int? {
        if (start >= race) return null
        val count = calendarWeeks(start, race)
        return if (count <= 24) maxOf(4, count) else null
    }

    private fun LocalDate.monday(): LocalDate = with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))

    private fun calendarWeeks(
        start: LocalDate,
        race: LocalDate,
    ): Int = ChronoUnit.WEEKS.between(start.monday(), race.monday()).toInt() + 1

    fun schedule(
        template: TrainingPlanResponse,
        dates: RacePlanDates,
    ): TrainingPlanResponse {
        val name = dates.name.trim()
        require(dates.weeks != null && name.isNotEmpty())
        val block = requireNotNull(template.racePlan)
        val distance = requireNotNull(distance(block.target))
        val source = block.weeks.sortedBy { it.week }
        require(source.isNotEmpty())
        val count = calendarWeeks(dates.start, dates.race)
        val startMonday = dates.start.monday()
        val weeks =
            (0 until count).map { index ->
                val progress = if (count == 1) 1.0 else index.toDouble() / (count - 1)
                val week = source[(progress * (source.size - 1)).roundToInt()]
                val monday = startMonday.plusWeeks(index.toLong())
                val first = maxOf(monday, dates.start)
                val last = minOf(monday.plusDays(6), dates.race)
                val isRaceWeek = last == dates.race
                val workouts =
                    week.workouts.mapNotNull { workout ->
                        scheduleWorkout(workout, week.keyWorkout, monday, first, last, dates.race)
                    }
                val scheduledWorkouts =
                    if (isRaceWeek) {
                        workouts +
                            PlannedWorkout(
                                day = MarathonCalendar.weekdays[dates.race.dayOfWeek.value - 1],
                                title = name,
                                category = "Race",
                                intensity = "race",
                                details = "",
                                purpose = "",
                                distanceKm = distance,
                                durationMinutes = null,
                                coachingFocus = null,
                                scheduledDate = dates.race.toString(),
                            )
                    } else {
                        workouts
                    }
                week
                    .copy(
                        week = index + 1,
                        phase = if (isRaceWeek) "Taper" else week.phase,
                        keyWorkout = if (ChronoUnit.DAYS.between(last, dates.race) <= 5) "" else week.keyWorkout,
                        startDate = first.toString(),
                        endDate = last.toString(),
                    ).withScheduledWorkouts(scheduledWorkouts)
            }
        return template.copy(
            notes =
                if (count !=
                    block.totalWeeks
                ) {
                    template.notes.filterNot { it.startsWith("${block.totalWeeks}-week ") }
                } else {
                    template.notes
                },
            racePlan =
                block.copy(
                    totalWeeks = count,
                    weeks = weeks,
                    raceName = name,
                    startDate = dates.start.toString(),
                    raceDate = dates.race.toString(),
                ),
        )
    }

    private fun scheduleWorkout(
        original: PlannedWorkout,
        keyWorkout: String?,
        monday: LocalDate,
        first: LocalDate,
        last: LocalDate,
        race: LocalDate,
    ): PlannedWorkout? {
        val weekday = MarathonCalendar.weekdays.indexOf(original.day)
        if (weekday < 0 || original.category == "Race") return null
        val day = monday.plusDays(weekday.toLong())
        val remaining = ChronoUnit.DAYS.between(day, race)
        if (day !in first..last || remaining < 2) return null
        if (remaining <= 5 && !original.category.equals("Easy", ignoreCase = true)) return null

        val inherited = original.category == "Marathon"
        val long = original.title == "Long Run" || original.title == "Medium Long Run"
        val quality = inherited && !long
        val km = original.distanceKm
        return original.copy(
            title = if (quality) "Race-pace session" else original.title,
            category = if (inherited) (if (long) "Long" else "Quality") else original.category,
            details =
                if (quality) {
                    keyWorkout.orEmpty()
                } else if (inherited) {
                    ""
                } else {
                    original.details
                },
            purpose = if (inherited) "" else original.purpose,
            coachingFocus = null,
            distanceKm = if (remaining <= 5 && km != null) minOf(km, 5.0) else km,
            scheduledDate = day.toString(),
        )
    }
}

fun RacePlanWeek.withScheduledWorkouts(workouts: List<PlannedWorkout>): RacePlanWeek {
    if (startDate == null) return copy(workouts = workouts)
    return copy(
        workouts = workouts.sortedBy { it.scheduledDate },
        targetKm = workouts.sumOf { it.distanceKm ?: 0.0 },
        longRunKm = workouts.filter { it.category == "Long" }.maxOfOrNull { it.distanceKm ?: 0.0 } ?: 0.0,
    )
}
