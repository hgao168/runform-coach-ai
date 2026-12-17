package com.runformcoach.runformcoachai

import android.content.Context
import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.google.gson.Gson
import com.google.gson.JsonParser
import com.runformcoach.runformcoachai.auth.TokenManager
import com.runformcoach.runformcoachai.data.AccountRecordSync
import com.runformcoach.runformcoachai.data.AnalysisDao
import com.runformcoach.runformcoachai.data.AnalysisHistoryEntity
import com.runformcoach.runformcoachai.data.MigrationHelper
import com.runformcoach.runformcoachai.data.PlanDao
import com.runformcoach.runformcoachai.data.ProfileDao
import com.runformcoach.runformcoachai.data.RunFormDatabase
import com.runformcoach.runformcoachai.data.RunnerProfileEntity
import com.runformcoach.runformcoachai.data.SavedPlanEntity
import com.runformcoach.runformcoachai.di.VideoPartFactory
import com.runformcoach.runformcoachai.utils.VideoCompressor
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import retrofit2.HttpException
import java.io.File
import java.net.SocketTimeoutException
import javax.inject.Inject

sealed class AnalysisState {
    object Idle : AnalysisState()

    object Loading : AnalysisState()

    data class Success(
        val result: AnalysisResponse,
    ) : AnalysisState()

    data class Error(
        val message: String,
    ) : AnalysisState()
}

sealed class PlanState {
    object Idle : PlanState()

    object Loading : PlanState()

    data class Success(
        val plan: TrainingPlanResponse,
    ) : PlanState()

    data class Error(
        val message: String,
    ) : PlanState()
}

sealed class LoginState {
    object Idle : LoginState()

    object Loading : LoginState()

    object Success : LoginState()

    data class Error(
        val message: String,
    ) : LoginState()
}

sealed class ForgotPasswordState {
    object Idle : ForgotPasswordState()

    object Loading : ForgotPasswordState()

    object Success : ForgotPasswordState()

    data class Error(
        val message: String,
    ) : ForgotPasswordState()
}

enum class ProfileSaveState { Idle, Saving, Saved, Failed }

@HiltViewModel
class AppViewModel
    @Inject
    constructor(
        @ApplicationContext private val appContext: Context,
        private val api: RunFormApi,
        private val tokenManager: TokenManager,
        private val database: RunFormDatabase,
        private val analysisDao: AnalysisDao,
        private val profileDao: ProfileDao,
        private val planDao: PlanDao,
        private val records: AccountRecordSync,
    ) : ViewModel() {
        private val gson = Gson()
        var savedDataSyncFailed by mutableStateOf(false)
            private set
        var savedDataSyncConflict by mutableStateOf(false)
            private set
        private var refreshingSavedData = false
        private var refreshSavedDataAgain = false
        private var accountJob = SupervisorJob(viewModelScope.coroutineContext[Job])
        private var accountScope = CoroutineScope(viewModelScope.coroutineContext + accountJob)

        // ── Analyze Tab ───────────────────────────────────────────────────────────

        var selectedVideoUri by mutableStateOf<Uri?>(null)
        var captureVideoUri by mutableStateOf<Uri?>(null)
        var selectedMode by mutableStateOf("side") // side / rear / front
        var analysisState by mutableStateOf<AnalysisState>(AnalysisState.Idle)

        // ── RF-206: Video Compression ──────────────────────────────────────────────

        /** Whether the video should be compressed before upload. */
        var shouldCompress by mutableStateOf(true)

        /** Compression progress 0.0..1.0 (only meaningful when compressing). */
        var compressionProgress by mutableStateOf(0f)

        /** Whether compression is currently in progress. */
        var isCompressing by mutableStateOf(false)

        /** Compression result message (e.g. size reduction info). */
        var compressionMessage by mutableStateOf("")

        /** Path to the compressed file (set after compression completes). */
        private var compressedFilePath: String? = null

        // ── Profile Tab ───────────────────────────────────────────────────────────

        var profile by mutableStateOf(TesterProfile())
            private set

        private val profileSync = Mutex()

        var profileSaveState by mutableStateOf(ProfileSaveState.Idle)
            private set

        var planSelectedDays by mutableStateOf(DEFAULT_RUN_DAYS)
            private set

        // ── History Tab ───────────────────────────────────────────────────────────

        var history by mutableStateOf<List<AnalysisHistoryItem>>(emptyList())
            private set

        // ── Plan Tab ─────────────────────────────────────────────────────────────

        var planState by mutableStateOf<PlanState>(PlanState.Idle)

        /** Which plan mode is active: "weekly", "marathon", "race" */
        var planType by mutableStateOf("weekly")

        /** Marathon plan generation inputs */
        var marathonMajor by mutableStateOf("Berlin")
        var marathonTargetTime by mutableStateOf("")
        var marathonPlanWeeks by mutableStateOf(16)
        var trainingLevel by mutableStateOf("Intermediate")
        var planDurationWeeks by mutableStateOf<Int?>(null)

        /** Saved plans list (observed from Room) */
        var savedPlans by mutableStateOf<List<SavedPlanEntity>>(emptyList())
            private set

        /** Sub-screen navigation within Plan tab: "main" | "saved" | "edit" */
        var planSubScreen by mutableStateOf("main")
            private set

        fun showSavedPlans() {
            planSubScreen = "saved"
        }

        fun showEditPlan() {
            planSubScreen = "edit"
        }

        fun backToMainPlan() {
            planSubScreen = "main"
            refreshSavedData()
        }

        /** Currently editing week index (0-based) for editplanScreen */
        var editingWeekIndex by mutableStateOf(0)

        /** Currently editing day index within the week for editplanScreen */
        var editingDayIndex by mutableStateOf(0)

        // ── Auth ───────────────────────────────────────────────────────────────────

        /** Whether the user is currently authenticated (has a valid token). */
        var isAuthenticated by mutableStateOf(false)
            private set

        val currentAccountId: String?
            get() = tokenManager.currentUserId.takeIf { isAuthenticated }

        /** Login UI state. */
        var loginState by mutableStateOf<LoginState>(LoginState.Idle)
            private set

        /** Forgot-password UI state. */
        var forgotPasswordState by mutableStateOf<ForgotPasswordState>(ForgotPasswordState.Idle)
            private set

        init {
            isAuthenticated = tokenManager.isAuthenticated
            if (isAuthenticated) {
                accountScope.launch {
                    MigrationHelper.migrateIfNeeded(appContext, database)
                    loadProfile()
                    observeHistory()
                    observeSavedPlans()
                    refreshSavedData()
                }
            }
        }

        private suspend fun startAccountSession() {
            accountJob = SupervisorJob(viewModelScope.coroutineContext[Job])
            accountScope = CoroutineScope(viewModelScope.coroutineContext + accountJob)
            accountScope.launch {
                MigrationHelper.migrateIfNeeded(appContext, database)
                loadProfile()
                observeHistory()
                observeSavedPlans()
                refreshSavedData()
            }
        }

        private fun resetAccountState() {
            history = emptyList()
            savedPlans = emptyList()
            savedDataSyncFailed = false
            savedDataSyncConflict = false
            refreshingSavedData = false
            refreshSavedDataAgain = false
            profile = TesterProfile()
            profileSaveState = ProfileSaveState.Idle
            planSelectedDays = DEFAULT_RUN_DAYS
            resetAnalysis()
            captureVideoUri = null
            planState = PlanState.Idle
            planType = "weekly"
            marathonMajor = "Berlin"
            marathonTargetTime = ""
            marathonPlanWeeks = 16
            trainingLevel = "Intermediate"
            planDurationWeeks = null
            planSubScreen = "main"
            editingWeekIndex = 0
            editingDayIndex = 0
        }

        // ── Analyze ───────────────────────────────────────────────────────────────

        /** Compress the selected video before analysis. Call this from the UI. */
        fun compressAndAnalyze() {
            if (!isAuthenticated) return
            val uri = selectedVideoUri ?: return
            isCompressing = true
            compressionProgress = 0f
            compressionMessage = ""
            accountScope.launch {
                try {
                    val originalSize =
                        withContext(Dispatchers.IO) {
                            appContext.contentResolver.openInputStream(uri)?.use { it.available().toLong() } ?: 0L
                        }
                    val compressedFile =
                        VideoCompressor.compress(
                            context = appContext,
                            inputUri = uri,
                            onProgress = { progress ->
                                compressionProgress = progress
                            },
                        )
                    compressedFilePath = compressedFile.absolutePath
                    val compressedSize = compressedFile.length()
                    val reduction =
                        if (originalSize > 0) {
                            ((1.0 - compressedSize.toDouble() / originalSize) * 100).toInt()
                        } else {
                            0
                        }

                    compressionMessage =
                        appMessage(
                            "Reduced from ${formatBytes(originalSize)} to ${formatBytes(compressedSize)}",
                            "已从 ${formatBytes(originalSize)} 压缩至 ${formatBytes(compressedSize)}",
                        )
                    isCompressing = false
                    compressionProgress = 1f
                } catch (e: Exception) {
                    if (e is CancellationException) throw e
                    // Compression failed — proceed with original
                    compressedFilePath = null
                    compressionMessage = appMessage("Compression skipped: ${e.message}", "已跳过压缩：${e.message}")
                    isCompressing = false
                    compressionProgress = 1f
                }
            }
        }

        /** Start the actual analysis after compression (or skip). */
        fun analyzeVideo() {
            if (!isAuthenticated) return
            val uri = selectedVideoUri ?: return
            analysisState = AnalysisState.Loading
            accountScope.launch {
                val userId = tokenManager.currentUserId ?: return@launch
                var uploadFile: File? = null
                try {
                    val sourceUri =
                        if (compressedFilePath != null) {
                            Uri.fromFile(File(compressedFilePath!!))
                        } else {
                            uri
                        }
                    val videoFile =
                        withContext(Dispatchers.IO) {
                            copyUriToTempFile(appContext, sourceUri)
                        }
                    uploadFile = videoFile
                    val videoPart = VideoPartFactory.buildVideoPart(videoFile)
                    val modePart = VideoPartFactory.buildModePart(selectedMode)
                    val languagePart =
                        VideoPartFactory.buildLanguagePart(
                            AppLanguageManager.effectiveLanguageCode(appContext),
                        )
                    val result = api.analyzeVideo(videoPart, modePart, languagePart)
                    if (!isActive) return@launch
                    analysisState = AnalysisState.Success(result)
                    saveAnalysisToRoom(userId, videoFile.name, sourceUri.toString(), result)
                    // Clean up compressed file
                    compressedFilePath?.let { File(it).delete() }
                    compressedFilePath = null
                } catch (e: Exception) {
                    if (e is CancellationException) throw e
                    analysisState = AnalysisState.Error(analysisFailureMessage(e))
                } finally {
                    uploadFile?.let { file ->
                        withContext(Dispatchers.IO) { file.delete() }
                    }
                }
            }
        }

        private fun analysisFailureMessage(error: Exception): String =
            when {
                error is HttpException && error.code() == 503 ->
                    buildString {
                        append(
                            appMessage(
                                "The analysis service is temporarily unavailable. Your video is still selected; please try again later.",
                                "分析服务暂时不可用。视频仍保持选中，请稍后重试。",
                            ),
                        )
                        safeServerDetail(error)?.let { detail ->
                            append(" ")
                            append(appMessage("Server: ", "服务器："))
                            append(detail)
                        }
                    }
                error is SocketTimeoutException ->
                    appMessage(
                        "Analysis took too long. Your video is still selected; check your connection and try again.",
                        "分析超时。视频仍保持选中，请检查网络后重试。",
                    )
                else -> error.message ?: appMessage("Unknown error", "未知错误")
            }

        private fun safeServerDetail(error: HttpException): String? =
            runCatching {
                JsonParser
                    .parseString(error.response()?.errorBody()?.string())
                    .asJsonObject
                    .get("detail")
                    ?.asString
                    ?.trim()
                    ?.takeIf { detail ->
                        detail.isNotBlank() &&
                            detail.length <= 160 &&
                            listOf("key", "token", "secret", "password", "http://", "https://", "\\").none {
                                detail.contains(it, ignoreCase = true)
                            }
                    }
            }.getOrNull()

        fun resetAnalysis() {
            analysisState = AnalysisState.Idle
            selectedVideoUri = null
            compressedFilePath?.let { File(it).delete() }
            compressedFilePath = null
            compressionProgress = 0f
            isCompressing = false
            compressionMessage = ""
        }

        private fun formatBytes(bytes: Long): String =
            when {
                bytes >= 1_000_000 -> String.format("%.1f MB", bytes / 1_000_000.0)
                bytes >= 1_000 -> String.format("%.0f KB", bytes / 1_000.0)
                else -> "$bytes B"
            }

        // ── History (Room-backed) ─────────────────────────────────────────────────

        private fun observeHistory() {
            val userId = tokenManager.currentUserId ?: return
            accountScope.launch {
                analysisDao
                    .observeAll(userId)
                    .map { entities -> entities.map { it.toDomainModel(gson) } }
                    .catch { } // silently ignore DB read errors
                    .collect { items -> history = items }
            }
        }

        private fun saveAnalysisToRoom(
            userId: String,
            filename: String,
            videoUri: String,
            result: AnalysisResponse,
        ) {
            accountScope.launch(Dispatchers.IO) {
                records.addHistory(
                    AnalysisHistoryEntity(
                        userId = userId,
                        videoUri = videoUri,
                        analysisJson = gson.toJson(result),
                        metricsJson = gson.toJson(result.metrics),
                        confidence = result.confidence,
                        createdAt = System.currentTimeMillis(),
                    ),
                    filename,
                )
                withContext(Dispatchers.Main) { refreshSavedData() }
            }
        }

        fun clearHistory() {
            val userId = currentAccountId ?: return
            accountScope.launch(Dispatchers.IO) {
                records.clearHistory(userId)
                withContext(Dispatchers.Main) { refreshSavedData() }
            }
        }

        // ── Training Plan ─────────────────────────────────────────────────────────

        fun generatePlan(
            weeklyKm: Double,
            target: String,
            selectedDays: List<String>,
            injuryFlag: Boolean,
            language: String = "en",
            race: RacePlanDates? = null,
        ) {
            val account = currentAccountId ?: return
            val raceWeeks = race?.weeks
            if (race != null && (raceWeeks == null || race.name.isBlank() || RaceCalendar.distance(target) == null)) return
            if (planState == PlanState.Loading) return
            planState = PlanState.Loading
            val lastAnalysis = (analysisState as? AnalysisState.Success)?.result
            val formIssues =
                lastAnalysis?.issues?.map { issue ->
                    FormIssueContext(
                        title = issue.title,
                        severity = issue.severity,
                        explanation = issue.explanation,
                        exerciseNames = issue.recommendedExercises.map { it.name },
                    )
                } ?: emptyList()

            val request =
                TrainingPlanRequest(
                    currentWeeklyKm = weeklyKm,
                    target = target,
                    availableRunningDays = selectedDays.size.coerceAtLeast(1),
                    selectedRunDays = selectedDays,
                    injuryFlag = injuryFlag,
                    formIssues = formIssues,
                    recentAnalysisSummary = lastAnalysis?.summary,
                    recentAnalysisConfidence = lastAnalysis?.confidence,
                    language = language,
                    includeMarathonBlock = false,
                    includeRaceBlock = race != null,
                    trainingLevel = trainingLevel,
                    planDurationWeeks = raceWeeks ?: planDurationWeeks,
                )
            accountScope.launch {
                try {
                    val template = api.generatePlan(request)
                    if (!isActive || currentAccountId != account) return@launch
                    val plan = if (race == null) template else RaceCalendar.schedule(template, race)
                    planType = if (race == null) "weekly" else "race"
                    planState = PlanState.Success(plan)
                    persistActivePlan(plan, target, weeklyKm)
                } catch (e: Exception) {
                    if (e is CancellationException) throw e
                    planState = PlanState.Error(e.message ?: "Unknown error")
                }
            }
        }

        fun resetPlan() {
            planState = PlanState.Idle
            val userId = currentAccountId ?: return
            accountScope.launch {
                records.clearActive(userId)
                refreshSavedData()
            }
        }

        fun refreshSavedData() {
            val userId = tokenManager.currentUserId ?: return
            val token = tokenManager.accessToken ?: return
            if (refreshingSavedData) {
                refreshSavedDataAgain = true
                return
            }
            refreshingSavedData = true
            accountScope.launch {
                try {
                    do {
                        refreshSavedDataAgain = false
                        val synchronized = withContext(Dispatchers.IO) { records.synchronize(userId, token) }
                        if (tokenManager.currentUserId != userId) return@launch
                        savedDataSyncConflict = records.hasConflicts(userId)
                        savedDataSyncFailed = !synchronized || savedDataSyncConflict
                        val active = records.currentPlan(userId)
                        if (active != null && planState != PlanState.Loading && planSubScreen == "main") {
                            planType = active.planType
                            planState = PlanState.Success(gson.fromJson(active.planJson, TrainingPlanResponse::class.java))
                        } else if (active == null &&
                            planState is PlanState.Success &&
                            planSubScreen == "main" &&
                            records.wasActivePlanCleared(userId)
                        ) {
                            planState = PlanState.Idle
                        }
                    } while (refreshSavedDataAgain)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    if (tokenManager.currentUserId == userId) savedDataSyncFailed = true
                } finally {
                    if (tokenManager.currentUserId == userId) refreshingSavedData = false
                }
            }
        }

        fun reapplySavedDataConflicts() {
            val userId = currentAccountId ?: return
            accountScope.launch {
                records.reapplyConflicts(userId)
                refreshSavedData()
            }
        }

        fun saveGeneratedMarathon(
            plan: TrainingPlanResponse,
            weeklyKm: Double,
            account: String?,
        ): Boolean {
            if (currentAccountId != account) return false
            if (account != null) {
                planType = "marathon"
                planState = PlanState.Success(plan)
                persistActivePlan(plan, "Marathon", weeklyKm)
            }
            return true
        }

        private fun persistActivePlan(
            plan: TrainingPlanResponse,
            target: String,
            weeklyKm: Double,
        ) {
            val userId = currentAccountId ?: return
            val entity =
                SavedPlanEntity(
                    userId = userId,
                    planJson = gson.toJson(plan),
                    planType = planType,
                    createdAt = System.currentTimeMillis(),
                )
            accountScope.launch {
                records.savePlan(entity, target, weeklyKm, makeActive = true)
                refreshSavedData()
            }
        }

        // ── Saved Plans (Room-backed) ─────────────────────────────────────────────

        private fun observeSavedPlans() {
            val userId = tokenManager.currentUserId ?: return
            accountScope.launch {
                planDao
                    .observeAll(userId)
                    .catch { }
                    .collect { entities -> savedPlans = entities }
            }
        }

        fun saveCurrentPlan() {
            val state = planState as? PlanState.Success ?: return
            val userId = currentAccountId ?: return
            accountScope.launch {
                val current = records.currentPlan(userId)
                if (current?.planJson != gson.toJson(state.plan)) {
                    persistActivePlan(state.plan, profile.target, state.plan.plannedWeeklyKm)
                } else {
                    refreshSavedData()
                }
            }
        }

        fun deleteSavedPlan(entity: SavedPlanEntity) {
            if (entity.userId != currentAccountId) return
            accountScope.launch {
                records.deletePlan(entity)
                refreshSavedData()
            }
        }

        fun loadSavedPlan(entity: SavedPlanEntity) {
            if (entity.userId != currentAccountId) return
            runCatching {
                val plan = gson.fromJson(entity.planJson, TrainingPlanResponse::class.java)
                planState = PlanState.Success(plan)
                planType = entity.planType
                accountScope.launch {
                    records.activate(entity)
                    refreshSavedData()
                }
            }
        }

        /** Update a workout in the current plan's marathon/race week and persist to Room. */
        fun updateWorkout(
            planEntity: SavedPlanEntity,
            weekIndex: Int,
            workoutIndex: Int,
            updatedWorkout: PlannedWorkout,
        ) {
            if (planEntity.userId != tokenManager.currentUserId) return
            runCatching {
                val plan: TrainingPlanResponse = gson.fromJson(planEntity.planJson, TrainingPlanResponse::class.java)

                val updatedPlan =
                    if (plan.marathonPlan != null) {
                        val weeks = plan.marathonPlan.weeks.toMutableList()
                        if (weekIndex >= weeks.size) return@runCatching
                        val week = weeks[weekIndex]
                        val workouts = week.workouts.toMutableList()
                        if (workoutIndex < workouts.size) {
                            workouts[workoutIndex] = updatedWorkout
                        } else {
                            workouts.add(updatedWorkout)
                        }
                        weeks[weekIndex] = week.copy(workouts = workouts)
                        plan.copy(marathonPlan = plan.marathonPlan.copy(weeks = weeks))
                    } else if (plan.racePlan != null) {
                        val weeks = plan.racePlan.weeks.toMutableList()
                        if (weekIndex >= weeks.size) return@runCatching
                        val week = weeks[weekIndex]
                        val workouts = week.workouts.toMutableList()
                        if (workoutIndex < workouts.size) {
                            workouts[workoutIndex] = updatedWorkout
                        } else {
                            workouts.add(updatedWorkout)
                        }
                        weeks[weekIndex] = week.copy(workouts = workouts)
                        plan.copy(racePlan = plan.racePlan.copy(weeks = weeks))
                    } else {
                        return@runCatching
                    }

                val json = gson.toJson(updatedPlan)
                accountScope.launch(Dispatchers.IO) {
                    records.savePlan(planEntity.copy(planJson = json), makeActive = true)
                    withContext(Dispatchers.Main) { refreshSavedData() }
                }
                planState = PlanState.Success(updatedPlan)
            }
        }

        /** Delete a workout from the current plan's marathon/race week. */
        fun deleteWorkout(
            planEntity: SavedPlanEntity,
            weekIndex: Int,
            workoutIndex: Int,
        ) {
            if (planEntity.userId != tokenManager.currentUserId) return
            runCatching {
                val plan: TrainingPlanResponse = gson.fromJson(planEntity.planJson, TrainingPlanResponse::class.java)

                val updatedPlan =
                    if (plan.marathonPlan != null) {
                        val weeks = plan.marathonPlan.weeks.toMutableList()
                        if (weekIndex >= weeks.size) return@runCatching
                        val week = weeks[weekIndex]
                        val workouts = week.workouts.toMutableList()
                        if (workoutIndex >= workouts.size) return@runCatching
                        workouts.removeAt(workoutIndex)
                        weeks[weekIndex] = week.copy(workouts = workouts)
                        plan.copy(marathonPlan = plan.marathonPlan.copy(weeks = weeks))
                    } else if (plan.racePlan != null) {
                        val weeks = plan.racePlan.weeks.toMutableList()
                        if (weekIndex >= weeks.size) return@runCatching
                        val week = weeks[weekIndex]
                        val workouts = week.workouts.toMutableList()
                        if (workoutIndex >= workouts.size) return@runCatching
                        workouts.removeAt(workoutIndex)
                        weeks[weekIndex] = week.copy(workouts = workouts)
                        plan.copy(racePlan = plan.racePlan.copy(weeks = weeks))
                    } else {
                        return@runCatching
                    }

                val json = gson.toJson(updatedPlan)
                accountScope.launch(Dispatchers.IO) {
                    records.savePlan(planEntity.copy(planJson = json), makeActive = true)
                    withContext(Dispatchers.Main) { refreshSavedData() }
                }
                planState = PlanState.Success(updatedPlan)
            }
        }

        // ── Profile (Room-backed) ─────────────────────────────────────────────────

        fun updateProfile(
            baseline: TesterProfile,
            updated: TesterProfile,
        ) {
            val userId = currentAccountId ?: return
            if (profileSaveState == ProfileSaveState.Saving) return
            profileSaveState = ProfileSaveState.Saving
            accountScope.launch {
                profileSync.withLock {
                    if (currentAccountId != userId) return@withLock
                    try {
                        val change = SharedProfile.changes(userId, baseline, updated)
                        val confirmation = api.saveProfile(change)
                        check(confirmation.saved && confirmation.userId == userId)
                        if (currentAccountId != userId) return@withLock
                        val daysEdited = updated.selectedRunDays != baseline.selectedRunDays
                        val local = change.applyTo(profile)
                        cacheProfile(
                            userId,
                            if (daysEdited) local.copy(selectedRunDays = updated.selectedRunDays) else local,
                        )
                        if (currentAccountId == userId) profileSaveState = ProfileSaveState.Saved
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (_: Exception) {
                        if (currentAccountId == userId) profileSaveState = ProfileSaveState.Failed
                    }
                }
            }
        }

        fun refreshProfile() {
            accountScope.launch { loadProfile() }
        }

        fun updatePlanSelectedDays(days: Set<String>) {
            planSelectedDays = RUN_DAY_KEYS.filterTo(linkedSetOf()) { it in days }
        }

        private fun applyProfile(updated: TesterProfile) {
            profile = updated
            planSelectedDays = resolvedRunDays(updated)
        }

        private suspend fun cacheProfile(
            userId: String,
            updated: TesterProfile,
        ) {
            withContext(Dispatchers.IO) {
                profileDao.upsert(
                    RunnerProfileEntity(
                        userId = userId,
                        profileJson = gson.toJson(updated),
                        updatedAt = System.currentTimeMillis(),
                    ),
                )
            }
            if (currentAccountId == userId) applyProfile(updated)
        }

        private suspend fun loadProfile() {
            val userId = currentAccountId ?: return
            profileSync.withLock {
                if (currentAccountId != userId) return@withLock
                try {
                    val local =
                        withContext(Dispatchers.IO) {
                            profileDao.getByUser(userId)?.let {
                                gson.fromJson(it.profileJson, TesterProfile::class.java)
                            }
                        } ?: profile
                    if (currentAccountId != userId) return@withLock
                    applyProfile(local)
                    val remote = api.getProfile()
                    if (currentAccountId == userId && remote.userId == userId) {
                        cacheProfile(userId, remote.applyTo(local))
                    }
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    // The account-scoped cached profile is available offline.
                }
            }
        }

        // ── Auth ───────────────────────────────────────────────────────────────────

        /** Attempt login with email + password. On success, stores token and signals Success. */
        fun login(
            email: String,
            password: String,
        ) {
            loginState = LoginState.Loading
            viewModelScope.launch {
                try {
                    val response = api.login(LoginRequest(email = email, password = password))
                    accountJob.cancelAndJoin()
                    tokenManager.currentUserId = response.user.id
                    tokenManager.accessToken = response.accessToken
                    resetAccountState()
                    startAccountSession()
                    isAuthenticated = true
                    loginState = LoginState.Success
                } catch (e: Exception) {
                    loginState = LoginState.Error(friendlyAuthError(e))
                }
            }
        }

        /** Register a new account with email + password + optional nickname. */
        fun register(
            email: String,
            password: String,
            nickname: String?,
        ) {
            loginState = LoginState.Loading
            viewModelScope.launch {
                try {
                    val response =
                        api.register(
                            RegisterRequest(
                                email = email,
                                password = password,
                                name = nickname?.trim()?.takeIf { it.isNotEmpty() },
                            ),
                        )
                    accountJob.cancelAndJoin()
                    tokenManager.currentUserId = response.user.id
                    tokenManager.accessToken = response.accessToken
                    resetAccountState()
                    startAccountSession()
                    isAuthenticated = true
                    loginState = LoginState.Success
                } catch (e: Exception) {
                    loginState = LoginState.Error(friendlyAuthError(e))
                }
            }
        }

        /** Clear token and return to login screen. */
        fun logout() {
            accountJob.cancel()
            tokenManager.clear()
            isAuthenticated = false
            loginState = LoginState.Idle
            resetAccountState()
        }

        /** Reset login state to idle (e.g. after navigating away from error). */
        fun resetLoginState() {
            loginState = LoginState.Idle
        }

        /** Request a password reset email. POST /api/v1/auth/reset-password */
        fun resetPassword(email: String) {
            forgotPasswordState = ForgotPasswordState.Loading
            viewModelScope.launch {
                try {
                    api.resetPassword(ResetPasswordRequest(email = email))
                    forgotPasswordState = ForgotPasswordState.Success
                } catch (e: Exception) {
                    forgotPasswordState = ForgotPasswordState.Error(friendlyResetPasswordError(e))
                }
            }
        }

        /** Reset forgot-password state to idle (e.g. when navigating away). */
        fun resetForgotPasswordState() {
            forgotPasswordState = ForgotPasswordState.Idle
        }

        /** Map API exceptions to user-friendly Chinese/English messages. */
        private fun friendlyAuthError(e: Exception): String {
            val msg = (e.message ?: "").lowercase()
            return when {
                msg.contains("already registered") || msg.contains("already exists") || msg.contains("409") ->
                    appMessage("This email is already registered. Please log in.", "该邮箱已注册，请直接登录")
                msg.contains("invalid email or password") || msg.contains("401") ->
                    appMessage("Incorrect email or password. Please try again.", "邮箱或密码错误，请重试")
                msg.contains("network") || msg.contains("timeout") || msg.contains("unable to resolve") ->
                    appMessage("Network error. Check your connection and try again.", "网络错误，请检查网络连接后重试")
                msg.contains("not found") || msg.contains("404") ->
                    appMessage("Service unavailable. Please try again later.", "服务暂不可用，请稍后重试")
                else -> appMessage("Operation failed: ${e.message ?: "Unknown error"}", "操作失败：${e.message ?: "未知错误"}")
            }
        }

        /** Map reset-password API exceptions to user-friendly messages. */
        private fun friendlyResetPasswordError(e: Exception): String {
            val msg = (e.message ?: "").lowercase()
            return when {
                msg.contains("not found") || msg.contains("404") ->
                    appMessage("No account exists for this email. Please register first.", "该邮箱未注册，请先创建账号")
                msg.contains("network") || msg.contains("timeout") || msg.contains("unable to resolve") ->
                    appMessage("Network error. Check your connection and try again.", "网络错误，请检查网络连接后重试")
                msg.contains("429") || msg.contains("too many") ->
                    appMessage("Too many requests. Please try again later.", "请求过于频繁，请稍后再试")
                else -> appMessage("Send failed: ${e.message ?: "Unknown error"}", "发送失败：${e.message ?: "未知错误"}")
            }
        }

        private fun appMessage(
            english: String,
            chinese: String,
        ): String = if (AppLanguageManager.effectiveLanguageCode(appContext) == "zh") chinese else english

        // ── Utility ───────────────────────────────────────────────────────────────

        private suspend fun copyUriToTempFile(
            context: Context,
            uri: Uri,
        ): File =
            withContext(Dispatchers.IO) {
                val file = File.createTempFile("upload_", ".mp4", context.cacheDir)
                context.contentResolver.openInputStream(uri)?.use { input ->
                    file.outputStream().use { output -> input.copyTo(output) }
                }
                file
            }
    }

// ── Entity → domain mapping (used by observeHistory) ─────────────────────────

private fun AnalysisHistoryEntity.toDomainModel(gson: Gson): AnalysisHistoryItem {
    val result: AnalysisResponse = gson.fromJson(analysisJson, AnalysisResponse::class.java)
    return AnalysisHistoryItem(
        id = id.toString(),
        createdAt = createdAt,
        videoFilename = videoUri.substringAfterLast('/'),
        result = result,
    )
}
