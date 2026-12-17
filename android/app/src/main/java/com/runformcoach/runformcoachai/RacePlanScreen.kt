package com.runformcoach.runformcoachai

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import java.time.LocalDate

@Composable
internal fun racePlanScreen(
    vm: AppViewModel,
    weeklyKmText: String,
    injuryFlag: Boolean,
    language: String,
) {
    val state = vm.planState
    racePlanContent(
        account = vm.currentAccountId,
        days = vm.planSelectedDays,
        initialWeeklyKm = weeklyKmText,
        plan = (state as? PlanState.Success)?.plan?.racePlan,
        loading = state == PlanState.Loading,
        error = (state as? PlanState.Error)?.message,
        onDaysChange = vm::updatePlanSelectedDays,
        onGenerate = { target, km, dates ->
            val days = PLAN_DAYS.map { it.key }.filter { it in vm.planSelectedDays }
            vm.generatePlan(km, target, days, injuryFlag, language, dates)
        },
    )
}

@Composable
internal fun racePlanContent(
    account: String?,
    days: Set<String>,
    initialWeeklyKm: String,
    plan: RacePlan?,
    loading: Boolean,
    error: String?,
    onDaysChange: (Set<String>) -> Unit,
    onGenerate: (String, Double, RacePlanDates) -> Unit,
) {
    var name by rememberSaveable(account) { mutableStateOf("") }
    var weeklyKmText by rememberSaveable(account) { mutableStateOf(initialWeeklyKm) }
    val weeklyKm = weeklyKmText.replace(',', '.').toDoubleOrNull()
    var target by rememberSaveable(account) { mutableStateOf(RaceCalendar.targets.first()) }
    var startIso by rememberSaveable(account) { mutableStateOf<String?>(null) }
    var raceIso by rememberSaveable(account) { mutableStateOf<String?>(null) }
    var expandedWeek by rememberSaveable(account, plan) { mutableStateOf<Int?>(null) }
    val start = startIso?.let(LocalDate::parse)
    val race = raceIso?.let(LocalDate::parse)
    val dates = if (start != null && race != null) RacePlanDates(name, start, race) else null

    LazyColumn(
        modifier = Modifier.fillMaxSize().testTag("race_setup_list"),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            glassCard(modifier = Modifier.fillMaxWidth()) {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(stringResource(R.string.race_plan_title), color = Color.White, fontWeight = FontWeight.Bold)
                    OutlinedTextField(
                        value = name,
                        onValueChange = { name = it.take(100) },
                        singleLine = true,
                        label = { Text(stringResource(R.string.race_calendar_name)) },
                        modifier = Modifier.fillMaxWidth().testTag("race_name"),
                    )
                    Text(stringResource(R.string.race_calendar_distance), color = Color.White)
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        RaceCalendar.targets.forEachIndexed { index, distance ->
                            FilterChip(
                                selected = target == distance,
                                onClick = { target = distance },
                                label = { Text(raceTargetLabel(distance)) },
                                modifier = Modifier.testTag("race_distance_$index"),
                            )
                        }
                    }
                    marathonDateButton(stringResource(R.string.marathon_start_date), start, "race_start_date") {
                        startIso = it.toString()
                    }
                    marathonDateButton(stringResource(R.string.marathon_race_date), race, "race_date") {
                        raceIso = it.toString()
                    }
                    if (dates != null && dates.weeks == null) {
                        Text(stringResource(R.string.race_calendar_invalid_dates), color = AppColors.Orange)
                    }
                    OutlinedTextField(
                        value = weeklyKmText,
                        onValueChange = { weeklyKmText = it },
                        singleLine = true,
                        label = { Text(stringResource(R.string.race_calendar_weekly_km)) },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                        modifier = Modifier.fillMaxWidth().testTag("race_weekly_km"),
                    )
                    runDaySelector(days, onDaysChange, "race_day")
                    Button(
                        onClick = { if (dates != null && weeklyKm != null) onGenerate(target, weeklyKm, dates) },
                        enabled =
                            account != null &&
                                !loading &&
                                !name.isBlank() &&
                                dates?.weeks != null &&
                                weeklyKm != null &&
                                weeklyKm.isFinite() &&
                                weeklyKm > 0 &&
                                days.isNotEmpty(),
                        modifier = Modifier.fillMaxWidth().testTag("race_generate"),
                    ) {
                        Text(stringResource(if (loading) R.string.building_plan else R.string.race_calendar_generate))
                    }
                    if (error != null) Text(stringResource(R.string.error_prefix, error), color = AppColors.Red)
                }
            }
        }
        if (plan != null) {
            item {
                glassCard(modifier = Modifier.fillMaxWidth().testTag("race_schedule")) {
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(plan.raceName ?: raceTargetLabel(plan.target), color = Color.White, fontWeight = FontWeight.Bold)
                        Text(raceTargetLabel(plan.target), color = AppColors.Mint)
                        marathonDateRange(plan.startDate, plan.raceDate)?.let {
                            Text(it, color = AppColors.Mint, modifier = Modifier.testTag("race_schedule_dates"))
                        }
                        Text(stringResource(R.string.total_weeks, plan.totalWeeks), color = AppColors.TextSecondary)
                    }
                }
            }
            items(plan.weeks.sortedBy { it.week }, key = { it.week }) { week ->
                glassCard(modifier = Modifier.fillMaxWidth()) {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Button(
                            onClick = { expandedWeek = if (expandedWeek == week.week) null else week.week },
                            modifier = Modifier.testTag("race_week_${week.week}"),
                        ) { Text(stringResource(R.string.week_label, week.week)) }
                        marathonDateRange(week.startDate, week.endDate)?.let { Text(it, color = AppColors.Mint) }
                        Text(stringResource(R.string.marathon_distance, week.targetKm), color = Color.White)
                        if (expandedWeek == week.week) {
                            week.keyWorkout?.takeIf { it.isNotBlank() }?.let { Text(it, color = Color.White) }
                            week.workouts.forEach { marathonworkoutCard(it) }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun raceTargetLabel(target: String): String = if (target == "Half Marathon") stringResource(R.string.race_calendar_half) else target
