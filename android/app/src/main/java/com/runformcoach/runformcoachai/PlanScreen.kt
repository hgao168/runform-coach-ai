package com.runformcoach.runformcoachai

import android.content.Intent
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.DirectionsRun
import androidx.compose.material.icons.filled.Image
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

data class PlanDay(
    val key: String,
    val labelRes: Int,
)

val PLAN_DAYS =
    listOf(
        PlanDay("Mon", R.string.day_mon),
        PlanDay("Tue", R.string.day_tue),
        PlanDay("Wed", R.string.day_wed),
        PlanDay("Thu", R.string.day_thu),
        PlanDay("Fri", R.string.day_fri),
        PlanDay("Sat", R.string.day_sat),
        PlanDay("Sun", R.string.day_sun),
    )

const val RUN_DAY_TOUCH_TARGET_DP = 48
const val RUN_DAY_SPACING_DP = 0
const val PLAN_DAY_PAGE_HORIZONTAL_PADDING_DP = 12

fun runDayRowWidthDp(dayCount: Int = PLAN_DAYS.size): Int =
    dayCount * RUN_DAY_TOUCH_TARGET_DP + (dayCount - 1).coerceAtLeast(0) * RUN_DAY_SPACING_DP

@Composable
fun planScreen(vm: AppViewModel) {
    val profile = vm.profile

    var activeMode by rememberSaveable { mutableStateOf("weekly") } // "weekly" | "marathon" | "race"

    var weeklyKmText by rememberSaveable { mutableStateOf(profile.weeklyMileageKm.toInt().toString()) }
    var selectedTarget by rememberSaveable { mutableStateOf(profile.target) }
    var targetDropdownOpen by remember { mutableStateOf(false) }
    var injuryFlag by rememberSaveable { mutableStateOf(profile.injuryNote.isNotBlank()) }

    val language = AppLanguageManager.effectiveLanguageCode(LocalContext.current)

    Column(modifier = Modifier.fillMaxSize()) {
        // ── Mode tabs ───────────────────────────────────────────────────────
        planModeTabs(
            activeMode = activeMode,
            onModeChange = { activeMode = it },
        )

        // ── Content area ────────────────────────────────────────────────────
        Box(modifier = Modifier.weight(1f).fillMaxWidth().testTag("plan_content_container")) {
            when (activeMode) {
                "marathon" -> {
                    val account = vm.currentAccountId
                    val activePlan = (vm.planState as? PlanState.Success)?.plan
                    marathonplanScreen(
                        language = language,
                        accountId = account,
                        activePlan = activePlan?.takeIf { it.marathonPlan != null },
                        onSaved = { plan, weeklyKm -> vm.saveGeneratedMarathon(plan, weeklyKm, account) },
                    )
                }
                "race" -> {
                    // Race plan placeholder – delegates to marathonplanScreen-style race view
                    racePlanPlaceholder()
                }
                else -> {
                    weeklyPlanContent(
                        vm,
                        profile,
                        weeklyKmText,
                        selectedTarget,
                        vm.planSelectedDays,
                        injuryFlag,
                        language,
                        onWeeklyKmChange = { weeklyKmText = it },
                        onTargetChange = { selectedTarget = it },
                        onDaysChange = vm::updatePlanSelectedDays,
                        onInjuryChange = { injuryFlag = it },
                    )
                }
            }
        }
    }
}

// ── Mode tabs row ─────────────────────────────────────────────────────────────

@Composable
private fun planModeTabs(
    activeMode: String,
    onModeChange: (String) -> Unit,
) {
    Row(
        modifier =
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 10.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        planTab(
            label = stringResource(R.string.plan_mode_weekly),
            selected = activeMode == "weekly",
            onClick = { onModeChange("weekly") },
            modifier = Modifier.weight(1f),
        )
        planTab(
            label = stringResource(R.string.plan_mode_marathon),
            selected = activeMode == "marathon",
            onClick = { onModeChange("marathon") },
            modifier = Modifier.weight(1f),
        )
        planTab(
            label = stringResource(R.string.plan_mode_race),
            selected = activeMode == "race",
            onClick = { onModeChange("race") },
            modifier = Modifier.weight(1f),
        )
    }
}

@Composable
private fun planTab(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier =
            modifier
                .clip(RoundedCornerShape(10.dp))
                .background(if (selected) AppColors.Mint.copy(alpha = 0.18f) else AppColors.Card)
                .border(1.dp, if (selected) AppColors.Mint.copy(alpha = 0.5f) else AppColors.Border, RoundedCornerShape(10.dp))
                .clickable { onClick() }
                .padding(vertical = 10.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            label,
            color = if (selected) AppColors.Mint else AppColors.TextSecondary,
            fontSize = 13.sp,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
        )
    }
}

// ── Race plan placeholder ─────────────────────────────────────────────────────

@Composable
private fun racePlanPlaceholder() {
    Box(
        modifier = Modifier.fillMaxSize().padding(32.dp),
        contentAlignment = Alignment.Center,
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(
                stringResource(R.string.race_plan_title),
                color = Color.White,
                fontSize = 20.sp,
                fontWeight = FontWeight.Bold,
            )
            Spacer(Modifier.height(8.dp))
            Text(
                stringResource(R.string.race_plan_subtitle),
                color = AppColors.TextSecondary,
                fontSize = 14.sp,
            )
        }
    }
}

// ── Weekly plan content ───────────────────────────────────────────────────────

@Composable
private fun weeklyPlanContent(
    vm: AppViewModel,
    profile: TesterProfile,
    weeklyKmText: String,
    selectedTarget: String,
    selectedDays: Set<String>,
    injuryFlag: Boolean,
    language: String,
    onWeeklyKmChange: (String) -> Unit,
    onTargetChange: (String) -> Unit,
    onDaysChange: (Set<String>) -> Unit,
    onInjuryChange: (Boolean) -> Unit,
) {
    val context = LocalContext.current
    var targetDropdownOpen by remember { mutableStateOf(false) }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = PLAN_DAY_PAGE_HORIZONTAL_PADDING_DP.dp, vertical = 4.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        item {
            Column {
                Text(stringResource(R.string.training_plan), color = Color.White, fontSize = 26.sp, fontWeight = FontWeight.Bold)
                Text(stringResource(R.string.plan_subtitle), color = AppColors.TextSecondary, fontSize = 14.sp)
            }
        }

        // ── P1: Weekly Form Recheck card (Marketing alignment) ───────────────
        item {
            val today =
                java.util.Calendar
                    .getInstance()
                    .get(java.util.Calendar.DAY_OF_WEEK)
            val isMonday = today == java.util.Calendar.MONDAY
            // For demo/minimal: always show
            formRecheckCard(
                lastScore = null, // TODO: wire to actual history data
                thisScore = null,
                onRecheck = {
                    Toast.makeText(context, context.getString(R.string.form_recheck_no_data), Toast.LENGTH_SHORT).show()
                },
            )
        }

        // ── Form card ─────────────────────────────────────────────────────────
        item {
            glassCard(modifier = Modifier.fillMaxWidth()) {
                Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
                    sectionTitle(stringResource(R.string.plan_settings))

                    // Weekly km
                    OutlinedTextField(
                        value = weeklyKmText,
                        onValueChange = { onWeeklyKmChange(it.filter { c -> c.isDigit() }) },
                        label = { Text(stringResource(R.string.current_weekly_km), color = AppColors.TextSecondary) },
                        suffix = { Text(stringResource(R.string.km_unit), color = AppColors.TextMuted) },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                        colors =
                            OutlinedTextFieldDefaults.colors(
                                focusedBorderColor = AppColors.Mint,
                                unfocusedBorderColor = AppColors.Border,
                                focusedTextColor = Color.White,
                                unfocusedTextColor = Color.White,
                                cursorColor = AppColors.Mint,
                            ),
                    )

                    // Goal dropdown
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(stringResource(R.string.training_goal), color = AppColors.TextSecondary, fontSize = 13.sp)
                        Box {
                            Row(
                                modifier =
                                    Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(10.dp))
                                        .background(AppColors.Navy)
                                        .border(1.dp, AppColors.Border, RoundedCornerShape(10.dp))
                                        .clickable { targetDropdownOpen = true }
                                        .padding(horizontal = 14.dp, vertical = 12.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(selectedTarget, color = Color.White, fontSize = 15.sp)
                                Text("▾", color = AppColors.TextMuted, fontSize = 14.sp)
                            }
                            DropdownMenu(
                                expanded = targetDropdownOpen,
                                onDismissRequest = { targetDropdownOpen = false },
                                modifier = Modifier.background(AppColors.Ink),
                            ) {
                                TRAINING_TARGETS.forEach { target ->
                                    DropdownMenuItem(
                                        text = { Text(target, color = if (target == selectedTarget) AppColors.Mint else Color.White) },
                                        onClick = {
                                            onTargetChange(target)
                                            targetDropdownOpen = false
                                        },
                                    )
                                }
                            }
                        }
                    }

                    // Injury toggle
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column {
                            Text(
                                stringResource(R.string.injury_pain_flag),
                                color = Color.White,
                                fontSize = 14.sp,
                                fontWeight = FontWeight.Medium,
                            )
                            Text(stringResource(R.string.injury_pain_desc), color = AppColors.TextMuted, fontSize = 12.sp)
                        }
                        Switch(
                            checked = injuryFlag,
                            onCheckedChange = { onInjuryChange(it) },
                            colors =
                                SwitchDefaults.colors(
                                    checkedThumbColor = Color.Black,
                                    checkedTrackColor = AppColors.Mint,
                                    uncheckedThumbColor = AppColors.TextMuted,
                                    uncheckedTrackColor = AppColors.Border,
                                ),
                        )
                    }
                }
            }
        }

        // Keep the seven 48 dp controls outside the padded settings card. The
        // complete 336 dp row is visible at 360 dp and wider, and remains
        // safely scrollable on narrower devices.
        item {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(stringResource(R.string.available_days), color = AppColors.TextSecondary, fontSize = 13.sp)
                    Text(stringResource(R.string.x_selected, selectedDays.size), color = AppColors.Mint, fontSize = 12.sp)
                }
                runDaySelector(selectedDays, onDaysChange, "plan_day")
            }
        }

        // ── Generate button ───────────────────────────────────────────────────
        item {
            val isLoading = vm.planState is PlanState.Loading
            val weeklyKm = weeklyKmText.toDoubleOrNull() ?: 0.0
            val canGenerate = weeklyKm > 0 && selectedDays.isNotEmpty() && !isLoading

            Button(
                onClick = {
                    vm.generatePlan(
                        weeklyKm = weeklyKm,
                        target = selectedTarget,
                        selectedDays = selectedDays.sortedBy { selected -> PLAN_DAYS.indexOfFirst { it.key == selected } },
                        injuryFlag = injuryFlag,
                        language = language,
                    )
                },
                enabled = canGenerate,
                modifier = Modifier.fillMaxWidth().height(52.dp),
                shape = RoundedCornerShape(14.dp),
                colors =
                    ButtonDefaults.buttonColors(
                        containerColor = AppColors.Mint,
                        contentColor = Color.Black,
                        disabledContainerColor = AppColors.Mint.copy(alpha = 0.3f),
                        disabledContentColor = Color.Black.copy(alpha = 0.5f),
                    ),
            ) {
                if (isLoading) {
                    CircularProgressIndicator(modifier = Modifier.size(20.dp), color = Color.Black, strokeWidth = 2.dp)
                    Spacer(Modifier.width(10.dp))
                    Text(stringResource(R.string.building_plan), fontWeight = FontWeight.Bold)
                } else {
                    Icon(Icons.Default.DirectionsRun, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text(stringResource(R.string.generate_plan), fontWeight = FontWeight.Bold, fontSize = 16.sp)
                }
            }

            if (selectedDays.isEmpty() && vm.planState is PlanState.Idle) {
                Spacer(Modifier.height(4.dp))
                Text(stringResource(R.string.select_at_least_one_day), color = AppColors.Orange, fontSize = 12.sp)
            }
        }

        // ── Error ─────────────────────────────────────────────────────────────
        if (vm.planState is PlanState.Error) {
            item {
                val msg = (vm.planState as PlanState.Error).message
                Box(
                    modifier =
                        Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .background(AppColors.Red.copy(alpha = 0.15f))
                            .border(1.dp, AppColors.Red.copy(alpha = 0.4f), RoundedCornerShape(12.dp))
                            .padding(16.dp),
                ) {
                    Text(stringResource(R.string.error_prefix, msg), color = AppColors.Red, fontSize = 14.sp)
                }
            }
        }

        // ── Plan result ───────────────────────────────────────────────────────
        if (vm.planState is PlanState.Success) {
            val plan = (vm.planState as PlanState.Success).plan

            item {
                glassCard(modifier = Modifier.fillMaxWidth()) {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column {
                                Text(
                                    stringResource(R.string.your_training_plan),
                                    color = Color.White,
                                    fontSize = 18.sp,
                                    fontWeight = FontWeight.Bold,
                                )
                                Text(
                                    stringResource(R.string.x_run_days_y_km_week, plan.runningDays, plan.plannedWeeklyKm.toInt()),
                                    color = AppColors.Mint,
                                    fontSize = 13.sp,
                                )
                            }
                            if (plan.connectedAnalysisUsed) {
                                Box(
                                    modifier =
                                        Modifier
                                            .clip(RoundedCornerShape(8.dp))
                                            .background(AppColors.Violet.copy(alpha = 0.2f))
                                            .padding(horizontal = 8.dp, vertical = 4.dp),
                                ) {
                                    Text(
                                        stringResource(R.string.ai_personalized),
                                        color = AppColors.Violet,
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.SemiBold,
                                    )
                                }
                            }
                        }
                        Text(plan.summary, color = AppColors.TextSecondary, fontSize = 13.sp, lineHeight = 18.sp)
                    }
                }
            }

            items(plan.workouts) { workout ->
                workoutCard(workout)
            }

            if (plan.notes.isNotEmpty()) {
                item {
                    glassCard(modifier = Modifier.fillMaxWidth()) {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            sectionTitle(stringResource(R.string.coach_notes))
                            plan.notes.forEach { note ->
                                Row(verticalAlignment = Alignment.Top) {
                                    Icon(
                                        Icons.Default.CheckCircle,
                                        contentDescription = null,
                                        tint = AppColors.Mint,
                                        modifier = Modifier.size(14.dp).padding(top = 2.dp),
                                    )
                                    Spacer(Modifier.width(8.dp))
                                    Text(note, color = AppColors.TextSecondary, fontSize = 13.sp, lineHeight = 18.sp)
                                }
                            }
                        }
                    }
                }
            }

            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Button(
                        onClick = { vm.resetPlan() },
                        modifier = Modifier.weight(1f),
                        colors = ButtonDefaults.buttonColors(containerColor = AppColors.Card, contentColor = AppColors.TextSecondary),
                    ) { Text(stringResource(R.string.new_plan)) }
                    // RF-1001: Share plan as image card
                    IconButton(onClick = {
                        Toast.makeText(context, context.getString(R.string.share_card_saving), Toast.LENGTH_SHORT).show()
                        CoroutineScope(Dispatchers.IO).launch {
                            val planType = context.getString(R.string.plan_type_weekly_label)
                            val bitmap = ShareCardRenderer.renderPlanCard(context, plan, planType)
                            val uri = ShareCardRenderer.saveToGallery(context, bitmap, "runform_plan")
                            bitmap.recycle()
                            CoroutineScope(Dispatchers.Main).launch {
                                if (uri != null) {
                                    val shareIntent =
                                        Intent(Intent.ACTION_SEND).apply {
                                            type = "image/png"
                                            putExtra(Intent.EXTRA_STREAM, uri)
                                            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                        }
                                    Toast.makeText(context, context.getString(R.string.share_card_saved), Toast.LENGTH_SHORT).show()
                                    context.startActivity(Intent.createChooser(shareIntent, context.getString(R.string.share)))
                                } else {
                                    Toast.makeText(context, context.getString(R.string.share_card_failed), Toast.LENGTH_SHORT).show()
                                }
                            }
                        }
                    }) {
                        Icon(
                            imageVector = Icons.Default.Image,
                            contentDescription = stringResource(R.string.share_card),
                            tint = AppColors.Cyan,
                            modifier = Modifier.size(22.dp),
                        )
                    }
                }
            }
        }
    }
}

@Composable
fun runDaySelector(
    selectedDays: Set<String>,
    onDaysChange: (Set<String>) -> Unit,
    testTagPrefix: String,
) {
    Row(
        modifier =
            Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .testTag("${testTagPrefix}_row"),
        horizontalArrangement = Arrangement.spacedBy(RUN_DAY_SPACING_DP.dp),
    ) {
        PLAN_DAYS.forEach { day ->
            val selected = day.key in selectedDays
            Box(
                modifier =
                    Modifier
                        .size(RUN_DAY_TOUCH_TARGET_DP.dp)
                        .testTag("${testTagPrefix}_${day.key.lowercase()}")
                        .toggleable(
                            value = selected,
                            role = Role.Checkbox,
                            onValueChange = {
                                onDaysChange(if (selected) selectedDays - day.key else selectedDays + day.key)
                            },
                        ),
                contentAlignment = Alignment.Center,
            ) {
                Box(
                    modifier =
                        Modifier
                            .fillMaxWidth()
                            .height(36.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .background(if (selected) AppColors.Mint.copy(alpha = 0.25f) else AppColors.Card)
                            .border(
                                1.dp,
                                if (selected) AppColors.Mint.copy(alpha = 0.6f) else AppColors.Border,
                                RoundedCornerShape(10.dp),
                            ),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        stringResource(day.labelRes),
                        color = if (selected) AppColors.Mint else AppColors.TextSecondary,
                        fontSize = 11.sp,
                        maxLines = 1,
                    )
                }
            }
        }
    }
}

@Composable
private fun workoutCard(workout: PlannedWorkout) {
    val color = categoryColor(workout.category)
    Row(
        modifier =
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(14.dp))
                .background(AppColors.Ink)
                .border(0.5.dp, color.copy(alpha = 0.4f), RoundedCornerShape(14.dp))
                .padding(14.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        // Day badge
        Box(
            modifier =
                Modifier
                    .size(44.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(color.copy(alpha = 0.2f))
                    .border(1.dp, color.copy(alpha = 0.4f), RoundedCornerShape(10.dp)),
            contentAlignment = Alignment.Center,
        ) {
            Text(workout.day.take(3), color = color, fontSize = 12.sp, fontWeight = FontWeight.Bold)
        }

        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(workout.title, color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                categoryPill(workout.category, color)
                intensityPill(workout.intensity)
            }
            Text(workout.details, color = AppColors.TextSecondary, fontSize = 12.sp, lineHeight = 16.sp)
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                workout.distanceKm?.let {
                    Text(
                        "$it ${stringResource(R.string.km_unit)}",
                        color = AppColors.Cyan,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
                workout.durationMinutes?.let {
                    Text(
                        "$it ${stringResource(R.string.min_unit)}",
                        color = AppColors.Violet,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
            }
            workout.coachingFocus?.let {
                Text(stringResource(R.string.focus_prefix, it), color = AppColors.Mint, fontSize = 11.sp, fontWeight = FontWeight.Medium)
            }
            Text(workout.purpose, color = AppColors.TextMuted, fontSize = 11.sp, lineHeight = 15.sp)
        }
    }
}

@Composable
internal fun categoryPill(
    category: String,
    color: Color,
) {
    Box(
        modifier =
            Modifier
                .clip(RoundedCornerShape(6.dp))
                .background(color.copy(alpha = 0.15f))
                .padding(horizontal = 8.dp, vertical = 2.dp),
    ) {
        Text(category, color = color, fontSize = 11.sp, fontWeight = FontWeight.Medium)
    }
}

@Composable
internal fun intensityPill(intensity: String) {
    val color =
        when (intensity.lowercase()) {
            "high", "very high" -> AppColors.Red
            "medium", "moderate" -> AppColors.Orange
            else -> AppColors.Mint
        }
    Box(
        modifier =
            Modifier
                .clip(RoundedCornerShape(6.dp))
                .background(color.copy(alpha = 0.12f))
                .padding(horizontal = 8.dp, vertical = 2.dp),
    ) {
        Text(intensity, color = color, fontSize = 11.sp)
    }
}

// ── P1: Form Recheck Card (Marketing alignment) ────────────────────────────

@Composable
internal fun formRecheckCard(
    lastScore: Int?,
    thisScore: Int?,
    onRecheck: () -> Unit,
) {
    Box(
        modifier =
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(16.dp))
                .background(AppColors.Violet.copy(alpha = 0.12f))
                .border(1.dp, AppColors.Violet.copy(alpha = 0.4f), RoundedCornerShape(16.dp))
                .clickable { onRecheck() }
                .padding(16.dp),
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        stringResource(R.string.form_recheck_title),
                        color = Color.White,
                        fontSize = 16.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Spacer(Modifier.height(4.dp))
                    Text(
                        stringResource(R.string.form_recheck_subtitle),
                        color = AppColors.TextSecondary,
                        fontSize = 12.sp,
                        lineHeight = 16.sp,
                    )
                }
                Icon(
                    imageVector = Icons.Default.DirectionsRun,
                    contentDescription = null,
                    tint = AppColors.Violet,
                    modifier = Modifier.size(28.dp),
                )
            }

            // Score comparison row
            if (lastScore != null) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                    Text(
                        stringResource(R.string.form_recheck_last_score, lastScore),
                        color = AppColors.TextMuted,
                        fontSize = 13.sp,
                    )
                    if (thisScore != null) {
                        val diff = thisScore - lastScore
                        val diffText =
                            if (diff >= 0) {
                                stringResource(R.string.form_recheck_improved, diff)
                            } else {
                                stringResource(R.string.form_recheck_declined, -diff)
                            }
                        Text(
                            diffText,
                            color = if (diff >= 0) AppColors.Mint else AppColors.Red,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                }
            }

            // CTA
            Box(
                modifier =
                    Modifier
                        .clip(RoundedCornerShape(10.dp))
                        .background(AppColors.Violet.copy(alpha = 0.25f))
                        .padding(horizontal = 16.dp, vertical = 8.dp),
            ) {
                Text(
                    stringResource(R.string.form_recheck_cta),
                    color = AppColors.Violet,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                )
            }
        }
    }
}
