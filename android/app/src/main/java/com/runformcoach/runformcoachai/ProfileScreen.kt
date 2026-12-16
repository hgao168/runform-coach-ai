package com.runformcoach.runformcoachai

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTagsAsResourceId
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.roundToInt

@OptIn(ExperimentalMaterial3Api::class, ExperimentalComposeUiApi::class)
@Composable
fun profileScreen(vm: AppViewModel) {
    val context = LocalContext.current
    val profile = vm.profile
    val account = vm.currentAccountId
    var baseline by remember(account) { mutableStateOf(profile) }
    var previousSaveState by remember(account) { mutableStateOf(vm.profileSaveState) }
    var submittedDraft by remember(account) { mutableStateOf<TesterProfile?>(null) }
    var firstName by rememberSaveable(account) { mutableStateOf(profile.firstName) }
    var lastName by rememberSaveable(account) { mutableStateOf(profile.lastName) }
    var nickname by rememberSaveable(account) { mutableStateOf(profile.nickname) }
    var level by rememberSaveable(account) { mutableStateOf(profile.level) }
    var levelDropdownOpen by remember { mutableStateOf(false) }
    var target by rememberSaveable(account) { mutableStateOf(profile.target) }
    var targetDropdownOpen by remember { mutableStateOf(false) }
    var weeklyKm by rememberSaveable(account) { mutableStateOf(profile.weeklyMileageKm.toFloat()) }
    var selectedRunDays by rememberSaveable(account) { mutableStateOf(resolvedRunDays(profile)) }
    var heightCm by rememberSaveable(account) { mutableStateOf(profile.heightCm.toFloat()) }
    var weightKg by rememberSaveable(account) { mutableStateOf(profile.weightKg.toFloat()) }
    var exerciseHours by rememberSaveable(account) { mutableStateOf(profile.weeklyExerciseHours.toFloat()) }
    var injuryNote by rememberSaveable(account) { mutableStateOf(profile.injuryNote) }
    var showLogoutDialog by remember { mutableStateOf(false) }

    // ── RF-208: Gear & Fit fields ─────────────────────────────────────────
    var shoeSizeEU by rememberSaveable(account) { mutableStateOf(profile.shoeSizeEU) }
    var shoeSizeUnit by rememberSaveable { mutableStateOf("EU") } // EU / US / UK
    var legLengthCm by rememberSaveable(account) { mutableStateOf(profile.legLengthCm.toFloat()) }
    var shoeBrand by rememberSaveable(account) { mutableStateOf(profile.shoeBrand) }
    var shoeModel by rememberSaveable(account) { mutableStateOf(profile.shoeModel) }

    fun draft() =
        baseline.copy(
            firstName = firstName,
            lastName = lastName,
            nickname = nickname,
            level = level,
            weeklyMileageKm = weeklyKm.toDouble(),
            runningDaysPerWeek = selectedRunDays.size,
            selectedRunDays = RUN_DAY_KEYS.filter { it in selectedRunDays },
            heightCm = heightCm.toDouble(),
            weightKg = weightKg.toDouble(),
            target = target,
            injuryNote = injuryNote,
            weeklyExerciseHours = exerciseHours.toDouble(),
        )

    fun displayedBaseline() =
        baseline.copy(
            runningDaysPerWeek = resolvedRunDays(baseline).size,
            selectedRunDays = RUN_DAY_KEYS.filter { it in resolvedRunDays(baseline) },
        )

    LaunchedEffect(account) { vm.refreshProfile() }
    LaunchedEffect(profile, vm.profileSaveState) {
        val confirmed = vm.profileSaveState == ProfileSaveState.Saved && previousSaveState != ProfileSaveState.Saved
        val old = if (confirmed) submittedDraft ?: baseline else baseline
        previousSaveState = vm.profileSaveState
        if (firstName == old.firstName) firstName = profile.firstName
        if (lastName == old.lastName) lastName = profile.lastName
        if (nickname == old.nickname) nickname = profile.nickname
        if (level == old.level) level = profile.level
        if (target == old.target) target = profile.target
        if (injuryNote == old.injuryNote) injuryNote = profile.injuryNote
        if (weeklyKm == old.weeklyMileageKm.toFloat()) weeklyKm = profile.weeklyMileageKm.toFloat()
        if (heightCm == old.heightCm.toFloat()) heightCm = profile.heightCm.toFloat()
        if (weightKg == old.weightKg.toFloat()) weightKg = profile.weightKg.toFloat()
        if (exerciseHours == old.weeklyExerciseHours.toFloat()) exerciseHours = profile.weeklyExerciseHours.toFloat()
        if (selectedRunDays == resolvedRunDays(old)) selectedRunDays = resolvedRunDays(profile)
        baseline = profile
        if (confirmed) submittedDraft = null
    }
    val textFieldColors =
        OutlinedTextFieldDefaults.colors(
            focusedBorderColor = AppColors.Mint,
            unfocusedBorderColor = AppColors.Border,
            focusedTextColor = Color.White,
            unfocusedTextColor = Color.White,
            cursorColor = AppColors.Mint,
            focusedLabelColor = AppColors.Mint,
            unfocusedLabelColor = AppColors.TextSecondary,
        )
    val sliderColors =
        SliderDefaults.colors(
            thumbColor = AppColors.Mint,
            activeTrackColor = AppColors.Mint,
            inactiveTrackColor = AppColors.Border,
        )

    LazyColumn(
        modifier = Modifier.fillMaxSize().testTag("profile_list"),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        item {
            Column {
                Text(stringResource(R.string.profile_title), color = Color.White, fontSize = 26.sp, fontWeight = FontWeight.Bold)
                Text(stringResource(R.string.profile_subtitle), color = AppColors.TextSecondary, fontSize = 14.sp)
            }
        }

        item {
            languageSelector(
                selected = AppLanguageManager.selected(context),
                onSelected = { language ->
                    AppLanguageManager.setAndRecreate(context, language)
                },
            )
        }

        item { appUpdateCard() }

        // ── Name ──────────────────────────────────────────────────────────────
        item {
            glassCard(modifier = Modifier.fillMaxWidth()) {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    sectionTitle(stringResource(R.string.identity))
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        OutlinedTextField(
                            value = firstName,
                            onValueChange = { firstName = it },
                            label = { Text(stringResource(R.string.first_name)) },
                            singleLine = true,
                            modifier = Modifier.weight(1f),
                            colors = textFieldColors,
                            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Words),
                        )
                        OutlinedTextField(
                            value = lastName,
                            onValueChange = { lastName = it },
                            label = { Text(stringResource(R.string.last_name)) },
                            singleLine = true,
                            modifier = Modifier.weight(1f),
                            colors = textFieldColors,
                            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Words),
                        )
                    }
                    OutlinedTextField(
                        value = nickname,
                        onValueChange = { nickname = it },
                        label = { Text(stringResource(R.string.nickname_optional)) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                        colors = textFieldColors,
                    )
                }
            }
        }

        // ── Level & Goal ──────────────────────────────────────────────────────
        item {
            glassCard(modifier = Modifier.fillMaxWidth()) {
                Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                    sectionTitle(stringResource(R.string.runner_profile))

                    // Level
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(stringResource(R.string.experience_level), color = AppColors.TextSecondary, fontSize = 13.sp)
                        dropdownField(
                            value = level,
                            options = RUNNER_LEVELS,
                            expanded = levelDropdownOpen,
                            onExpandedChange = { levelDropdownOpen = it },
                            onSelect = {
                                level = it
                                levelDropdownOpen = false
                            },
                        )
                    }

                    // Target
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(stringResource(R.string.training_target), color = AppColors.TextSecondary, fontSize = 13.sp)
                        dropdownField(
                            value = target,
                            options = TRAINING_TARGETS,
                            expanded = targetDropdownOpen,
                            onExpandedChange = { targetDropdownOpen = it },
                            onSelect = {
                                target = it
                                targetDropdownOpen = false
                            },
                        )
                    }
                }
            }
        }

        // ── Running stats ─────────────────────────────────────────────────────
        item {
            glassCard(modifier = Modifier.fillMaxWidth()) {
                Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
                    sectionTitle(stringResource(R.string.running_stats))

                    sliderRow(
                        label = stringResource(R.string.weekly_mileage),
                        value = weeklyKm,
                        displayValue = stringResource(R.string.profile_km_value, weeklyKm.roundToInt()),
                        range = 0f..120f,
                        onValueChange = { weeklyKm = it },
                        sliderColors = sliderColors,
                    )

                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(
                            stringResource(R.string.running_days_week),
                            color = AppColors.TextSecondary,
                            fontSize = 13.sp,
                        )
                        runDaySelector(
                            selectedRunDays,
                            { updatedDays -> if (updatedDays.isNotEmpty()) selectedRunDays = updatedDays },
                            "profile_day",
                        )
                    }

                    sliderRow(
                        label = stringResource(R.string.weekly_exercise_hours),
                        value = exerciseHours,
                        displayValue = stringResource(R.string.profile_hours_value, exerciseHours.roundToInt()),
                        range = 0f..20f,
                        onValueChange = { exerciseHours = it },
                        sliderColors = sliderColors,
                    )
                }
            }
        }

        // ── Body stats ────────────────────────────────────────────────────────
        item {
            glassCard(modifier = Modifier.fillMaxWidth()) {
                Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
                    sectionTitle(stringResource(R.string.body_stats))

                    sliderRow(
                        label = stringResource(R.string.height),
                        value = heightCm,
                        displayValue = stringResource(R.string.profile_cm_value, heightCm.roundToInt()),
                        range = 140f..220f,
                        onValueChange = { heightCm = it },
                        sliderColors = sliderColors,
                    )

                    sliderRow(
                        label = stringResource(R.string.weight),
                        value = weightKg,
                        displayValue = stringResource(R.string.profile_kg_value, weightKg.roundToInt()),
                        range = 35f..160f,
                        onValueChange = { weightKg = it },
                        sliderColors = sliderColors,
                    )
                }
            }
        }

        // ── Injury note ───────────────────────────────────────────────────────
        item {
            glassCard(modifier = Modifier.fillMaxWidth()) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    sectionTitle(stringResource(R.string.injury_medical_note))
                    OutlinedTextField(
                        value = injuryNote,
                        onValueChange = { injuryNote = it },
                        placeholder = { Text(stringResource(R.string.injury_placeholder), color = AppColors.TextMuted) },
                        minLines = 3,
                        modifier = Modifier.fillMaxWidth(),
                        colors = textFieldColors,
                    )
                }
            }
        }

        // ── Save ──────────────────────────────────────────────────────────────
        item {
            Button(
                onClick = {
                    val edited = draft()
                    submittedDraft = edited
                    vm.updateProfile(displayedBaseline(), edited)
                },
                enabled = vm.profileSaveState != ProfileSaveState.Saving,
                modifier = Modifier.fillMaxWidth().height(52.dp).testTag("profile_save"),
                shape = RoundedCornerShape(14.dp),
                colors =
                    ButtonDefaults.buttonColors(
                        containerColor = AppColors.Mint,
                        contentColor = Color.Black,
                    ),
            ) {
                val saved =
                    vm.profileSaveState == ProfileSaveState.Saved &&
                        SharedProfile.changes("", displayedBaseline(), draft()) == SharedProfile("") &&
                        displayedBaseline().selectedRunDays == draft().selectedRunDays
                if (saved) {
                    Icon(Icons.Default.Check, contentDescription = null)
                    Spacer(Modifier.padding(horizontal = 4.dp))
                    Text(stringResource(R.string.saved), fontWeight = FontWeight.Bold, fontSize = 16.sp)
                } else {
                    val label =
                        if (vm.profileSaveState == ProfileSaveState.Saving) R.string.profile_saving else R.string.save_profile
                    Text(stringResource(label), fontWeight = FontWeight.Bold, fontSize = 16.sp)
                }
            }
            if (vm.profileSaveState == ProfileSaveState.Failed) {
                Text(stringResource(R.string.profile_sync_failed), color = AppColors.TextSecondary)
            }
            Spacer(Modifier.height(32.dp))
        }

        // ── Logout ────────────────────────────────────────────────────────────
        item {
            Button(
                onClick = { showLogoutDialog = true },
                modifier = Modifier.fillMaxWidth().height(52.dp).testTag("profile_logout"),
                shape = RoundedCornerShape(14.dp),
                colors =
                    ButtonDefaults.buttonColors(
                        containerColor = AppColors.Red,
                        contentColor = Color.White,
                    ),
            ) {
                Text(stringResource(R.string.logout), fontWeight = FontWeight.Bold, fontSize = 16.sp)
            }
            Spacer(Modifier.height(32.dp))
        }
    }

    // ── Logout confirmation dialog ──────────────────────────────────────────
    if (showLogoutDialog) {
        AlertDialog(
            // Dialog renders in a separate Compose window, outside appRoot's semantics subtree.
            modifier = Modifier.semantics { testTagsAsResourceId = true },
            onDismissRequest = { showLogoutDialog = false },
            containerColor = AppColors.Ink,
            title = {
                Text(stringResource(R.string.logout_title), color = Color.White, fontWeight = FontWeight.Bold)
            },
            text = {
                Text(stringResource(R.string.logout_confirm), color = AppColors.TextSecondary)
            },
            confirmButton = {
                TextButton(modifier = Modifier.testTag("profile_logout_confirm"), onClick = {
                    showLogoutDialog = false
                    vm.logout()
                }) {
                    Text(stringResource(R.string.confirm), color = AppColors.Red)
                }
            },
            dismissButton = {
                TextButton(onClick = { showLogoutDialog = false }) {
                    Text(stringResource(R.string.cancel), color = AppColors.TextSecondary)
                }
            },
        )
    }
}

@Composable
private fun languageSelector(
    selected: AppLanguage,
    onSelected: (AppLanguage) -> Unit,
) {
    glassCard(modifier = Modifier.fillMaxWidth().testTag("language_selector")) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            sectionTitle(stringResource(R.string.language))
            AppLanguage.entries.forEach { language ->
                val label =
                    when (language) {
                        AppLanguage.SYSTEM -> stringResource(R.string.language_system)
                        AppLanguage.ENGLISH -> stringResource(R.string.language_english)
                        AppLanguage.SIMPLIFIED_CHINESE -> stringResource(R.string.language_simplified_chinese)
                    }
                Row(
                    modifier =
                        Modifier
                            .fillMaxWidth()
                            .testTag("language_${language.name.lowercase()}")
                            .clickable { onSelected(language) }
                            .padding(vertical = 8.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(label, color = Color.White)
                    if (selected == language) Icon(Icons.Default.Check, null, tint = AppColors.Mint)
                }
            }
        }
    }
}

@Composable
private fun dropdownField(
    value: String,
    options: List<String>,
    expanded: Boolean,
    onExpandedChange: (Boolean) -> Unit,
    onSelect: (String) -> Unit,
) {
    Box {
        Row(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .clickable { onExpandedChange(true) }
                    .background(AppColors.Navy, RoundedCornerShape(10.dp))
                    .border(1.dp, AppColors.Border, RoundedCornerShape(10.dp))
                    .padding(horizontal = 14.dp, vertical = 12.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(value, color = Color.White, fontSize = 15.sp)
            Text("▾", color = AppColors.TextMuted, fontSize = 14.sp)
        }
        DropdownMenu(
            expanded = expanded,
            onDismissRequest = { onExpandedChange(false) },
            modifier = Modifier.background(AppColors.Ink),
        ) {
            options.forEach { opt ->
                DropdownMenuItem(
                    text = { Text(opt, color = if (opt == value) AppColors.Mint else Color.White) },
                    onClick = { onSelect(opt) },
                )
            }
        }
    }
}

@Composable
private fun sliderRow(
    label: String,
    value: Float,
    displayValue: String,
    range: ClosedFloatingPointRange<Float>,
    onValueChange: (Float) -> Unit,
    sliderColors: androidx.compose.material3.SliderColors,
    steps: Int = 0,
) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(label, color = AppColors.TextSecondary, fontSize = 13.sp)
            Text(displayValue, color = AppColors.Mint, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
        }
        Slider(
            value = value,
            onValueChange = onValueChange,
            valueRange = range,
            steps = steps,
            colors = sliderColors,
            modifier = Modifier.fillMaxWidth(),
        )
    }
}
