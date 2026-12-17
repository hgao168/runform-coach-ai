package com.runformcoach.runformcoachai

import com.google.gson.annotations.SerializedName
import kotlin.math.roundToInt

// ── Analysis ──────────────────────────────────────────────────────────────────

data class AnalysisResponse(
    val summary: String,
    val confidence: Double,
    val metrics: List<Metric>,
    val issues: List<Issue>,
    @SerializedName("video_quality_score") val videoQualityScore: Double?,
    @SerializedName("quality_notes") val qualityNotes: List<String> = emptyList(),
)

data class Metric(
    val name: String,
    val score: Double,
    val status: String,
    val explanation: String,
    @SerializedName("estimated_value") val estimatedValue: Double? = null,
    @SerializedName("unit") val unit: String? = null,
)

data class Issue(
    val title: String,
    val severity: String,
    val explanation: String,
    @SerializedName("recommended_exercises") val recommendedExercises: List<Exercise>,
)

data class Exercise(
    val name: String,
    val category: String,
    val sets: Int,
    val reps: String,
    @SerializedName("frequency_per_week") val frequencyPerWeek: Int,
    val reason: String,
)

// ── Profile ───────────────────────────────────────────────────────────────────

data class TesterProfile(
    var firstName: String = "",
    var lastName: String = "",
    var nickname: String = "",
    var level: String = "Beginner",
    var weeklyMileageKm: Double = 15.0,
    var runningDaysPerWeek: Int = 3,
    var selectedRunDays: List<String> = emptyList(),
    var heightCm: Double = 170.0,
    var weightKg: Double = 70.0,
    var target: String = "General Fitness",
    var injuryNote: String = "",
    var weeklyExerciseHours: Double = 5.0,
    // ── RF-208: Gear & Fit fields ─────────────────────────────────────────
    var shoeSizeEU: Int = 42,
    var legLengthCm: Double = 85.0,
    var shoeBrand: String = "",
    var shoeModel: String = "",
) {
    val displayName: String
        get() {
            val full = "$firstName $lastName".trim()
            return when {
                full.isNotEmpty() -> full
                nickname.isNotEmpty() -> nickname
                else -> "Runner"
            }
        }

    companion object {
        /** Convert EU shoe size to US men's. */
        fun euToUS(eu: Int): Double =
            if (eu <= 37) {
                (eu - 33).toDouble()
            } else {
                (eu - 33.5).toDouble()
            }

        /** Convert EU shoe size to UK men's. */
        fun euToUK(eu: Int): Double =
            if (eu <= 37) {
                (eu - 34).toDouble()
            } else {
                (eu - 34.5).toDouble()
            }

        /** Convert US shoe size back to EU. */
        fun usToEU(us: Double): Int = (us + 33.5).roundToInt()

        /** Convert UK shoe size back to EU. */
        fun ukToEU(uk: Double): Int = (uk + 34.5).roundToInt()
    }
}

val RUNNER_LEVELS = listOf("Beginner", "Intermediate", "Advanced")
val TRAINING_TARGETS = listOf("5K", "10K", "Half Marathon", "Marathon", "General Fitness")

val RUN_DAY_KEYS = listOf("Mon", "Tue", "Wed", "Thu", "Fri", "Sat", "Sun")
val DEFAULT_RUN_DAYS = setOf("Mon", "Wed", "Fri")

fun resolvedRunDays(profile: TesterProfile): Set<String> {
    val savedDays = RUN_DAY_KEYS.filterTo(linkedSetOf()) { it in profile.selectedRunDays }
    return savedDays.ifEmpty { DEFAULT_RUN_DAYS }
}

// ── Training Plan ─────────────────────────────────────────────────────────────

data class FormIssueContext(
    val title: String,
    val severity: String = "Medium",
    val explanation: String = "",
    @SerializedName("exercise_names") val exerciseNames: List<String> = emptyList(),
)

data class TrainingPlanRequest(
    @SerializedName("current_weekly_km") val currentWeeklyKm: Double,
    val target: String,
    @SerializedName("available_running_days") val availableRunningDays: Int,
    @SerializedName("selected_run_days") val selectedRunDays: List<String>,
    @SerializedName("injury_flag") val injuryFlag: Boolean,
    @SerializedName("form_issues") val formIssues: List<FormIssueContext> = emptyList(),
    @SerializedName("recent_analysis_summary") val recentAnalysisSummary: String? = null,
    @SerializedName("recent_analysis_confidence") val recentAnalysisConfidence: Double? = null,
    val language: String = "en",
    // ── Marathon / Race fields ──
    @SerializedName("marathon_major") val marathonMajor: String? = null,
    @SerializedName("marathon_plan_weeks") val marathonPlanWeeks: Int? = null,
    @SerializedName("include_marathon_block") val includeMarathonBlock: Boolean = false,
    @SerializedName("include_race_block") val includeRaceBlock: Boolean = false,
    @SerializedName("training_level") val trainingLevel: String? = null,
    @SerializedName("plan_duration_weeks") val planDurationWeeks: Int? = null,
)

data class PlannedWorkout(
    val day: String,
    val title: String,
    val category: String,
    val intensity: String,
    val details: String,
    val purpose: String,
    @SerializedName("distance_km") val distanceKm: Double?,
    @SerializedName("duration_minutes") val durationMinutes: Int?,
    @SerializedName("coaching_focus") val coachingFocus: String?,
    @SerializedName("scheduled_date") val scheduledDate: String? = null,
)

data class TrainingPlanResponse(
    val summary: String,
    @SerializedName("planned_weekly_km") val plannedWeeklyKm: Double,
    @SerializedName("running_days") val runningDays: Int,
    val workouts: List<PlannedWorkout>,
    val notes: List<String> = emptyList(),
    @SerializedName("connected_analysis_used") val connectedAnalysisUsed: Boolean = false,
    // ── Marathon / Race blocks ──
    @SerializedName("marathon_plan") val marathonPlan: MarathonPlan? = null,
    @SerializedName("race_plan") val racePlan: RacePlan? = null,
)

// ── Marathon Plan Models ──────────────────────────────────────────────────────

/** A full marathon training block, optionally scheduled between two calendar dates. */
data class MarathonPlan(
    val race: String,
    @SerializedName("plan_profile") val planProfile: String,
    @SerializedName("total_weeks") val totalWeeks: Int,
    val weeks: List<MarathonPlanWeek>,
    @SerializedName("course_profile") val courseProfile: String? = null,
    @SerializedName("elevation_note") val elevationNote: String? = null,
    @SerializedName("start_date") val startDate: String? = null,
    @SerializedName("race_date") val raceDate: String? = null,
)

interface PlanWeek {
    val week: Int
    val phase: String
    val targetKm: Double
    val longRunKm: Double
    val workouts: List<PlannedWorkout>
    val notes: String?
}

/** One week inside a marathon training block. */
data class MarathonPlanWeek(
    override val week: Int,
    override val phase: String,
    @SerializedName("target_km") override val targetKm: Double,
    @SerializedName("long_run_km") override val longRunKm: Double,
    override val workouts: List<PlannedWorkout> = emptyList(),
    override val notes: String? = null,
    @SerializedName("key_workout") val keyWorkout: String? = null,
    @SerializedName("terrain_focus") val terrainFocus: String? = null,
    @SerializedName("start_date") val startDate: String? = null,
    @SerializedName("end_date") val endDate: String? = null,
) : PlanWeek

// ── Race Plan Models (5K / 10K / Half Marathon) ──────────────────────────────

/** A race-specific training block (8–16 weeks). */
data class RacePlan(
    val target: String,
    val level: String,
    @SerializedName("total_weeks") val totalWeeks: Int,
    val weeks: List<RacePlanWeek>,
    @SerializedName("race_name") val raceName: String? = null,
    @SerializedName("start_date") val startDate: String? = null,
    @SerializedName("race_date") val raceDate: String? = null,
)

/** One week inside a race training block. */
data class RacePlanWeek(
    override val week: Int,
    override val phase: String,
    @SerializedName("target_km") override val targetKm: Double,
    @SerializedName("long_run_km") override val longRunKm: Double,
    override val workouts: List<PlannedWorkout> = emptyList(),
    override val notes: String? = null,
    @SerializedName("key_workout") val keyWorkout: String? = null,
    @SerializedName("start_date") val startDate: String? = null,
    @SerializedName("end_date") val endDate: String? = null,
) : PlanWeek

/** Phase boundary helper (computed locally). */
data class MarathonPhaseLink(
    val id: String,
    val label: String,
    val startWeek: Int,
    val endWeek: Int,
    val startTargetKm: Double,
    val endTargetKm: Double,
    val startLongRunKm: Double,
    val endLongRunKm: Double,
)

// ── Training Level ────────────────────────────────────────────────────────────

val TRAINING_LEVELS = listOf("Beginner", "Intermediate", "Advanced")

// ── History ───────────────────────────────────────────────────────────────────

data class AnalysisHistoryItem(
    val id: String,
    val createdAt: Long, // epoch millis
    val videoFilename: String,
    val result: AnalysisResponse,
)

// ── Feedback ──────────────────────────────────────────────────────────────────

/**
 * Star rating for analysis feedback.
 * Mirrors iOS FeedbackRating enum.
 */
enum class FeedbackRating(
    val value: Int,
    val labelKey: String,
) {
    VERY_INACCURATE(1, "feedback_very_inaccurate"),
    PARTLY_ACCURATE(2, "feedback_partly_accurate"),
    MOSTLY_ACCURATE(3, "feedback_mostly_accurate"),
    ACCURATE(4, "feedback_accurate"),
    VERY_ACCURATE(5, "feedback_very_accurate"),
}

/** Request body for POST /feedback */
data class FeedbackRequest(
    @SerializedName("analysis_id") val analysisId: String,
    @SerializedName("rating") val rating: Int,
    @SerializedName("comment") val comment: String = "",
)

/** Response from POST /feedback */
data class FeedbackResponse(
    @SerializedName("received") val received: Boolean,
    @SerializedName("message") val message: String = "",
)

// ── Auth ──────────────────────────────────────────────────────────────────────

/** Request body for POST /api/v1/auth/register */
data class RegisterRequest(
    @SerializedName("email") val email: String,
    @SerializedName("password") val password: String,
    @SerializedName("name") val name: String? = null,
)

/** Request body for POST /api/v1/auth/login */
data class LoginRequest(
    @SerializedName("email") val email: String,
    @SerializedName("password") val password: String,
)

/** User info returned in auth responses */
data class UserResponse(
    @SerializedName("id") val id: String,
    @SerializedName("email") val email: String? = null,
    @SerializedName("name") val name: String? = null,
    @SerializedName("google_sub") val googleSub: String? = null,
    @SerializedName("email_verified") val emailVerified: Boolean = false,
)

/** Response from POST /api/v1/auth/register and /auth/login */
data class AuthResponse(
    @SerializedName("access_token") val accessToken: String,
    @SerializedName("user") val user: UserResponse,
)

/** Request body for POST /api/v1/auth/reset-password */
data class ResetPasswordRequest(
    @SerializedName("email") val email: String,
)

/** Response from POST /api/v1/auth/reset-password */
data class ResetPasswordResponse(
    @SerializedName("message") val message: String,
)

// ── RunSession History & Replay (RF-1000) ─────────────────────────────────────

/**
 * Lightweight session summary returned by GET /sessions.
 */
data class RunSessionSummary(
    val id: String,
    @SerializedName("created_at") val createdAt: Long, // epoch millis
    @SerializedName("duration_seconds") val durationSeconds: Double,
    @SerializedName("distance_km") val distanceKm: Double,
    @SerializedName("avg_cadence_spm") val avgCadenceSPM: Double,
    @SerializedName("avg_amplitude_cm") val avgAmplitudeCm: Double,
    @SerializedName("avg_gct_ms") val avgGCTMs: Double,
    @SerializedName("avg_trunk_lean_deg") val avgTrunkLeanDeg: Double = 0.0,
    @SerializedName("prompt_count") val promptCount: Int = 0,
)

/**
 * A single data point in the session time series.
 * Arrays in RunSessionDetail are parallel-indexed.
 */
data class ReplayDataPoint(
    val elapsedSeconds: Double,
    val cadenceSPM: Double,
    val amplitudeCm: Double,
    val gctMs: Double,
    val trunkLeanDeg: Double,
)

/**
 * A GPS / path coordinate for the map trace.
 */
data class PathCoordinate(
    val lat: Double,
    val lng: Double,
)

/**
 * A coach prompt that occurred during the session, with its timestamp
 * for overlay on the timeline chart.
 */
data class SessionCoachPrompt(
    @SerializedName("elapsed_seconds") val elapsedSeconds: Double,
    val text: String,
    val category: String, // "cadence", "verticalOscillation", "groundContactTime", "trunkLean", "general"
    val priority: Int,
)

/**
 * Full session detail returned by GET /sessions/{id}.
 * Contains time-series arrays and path coordinates for replay.
 */
data class RunSessionDetail(
    val id: String,
    @SerializedName("created_at") val createdAt: Long,
    @SerializedName("duration_seconds") val durationSeconds: Double,
    @SerializedName("distance_km") val distanceKm: Double,
    @SerializedName("avg_cadence_spm") val avgCadenceSPM: Double,
    @SerializedName("avg_amplitude_cm") val avgAmplitudeCm: Double,
    @SerializedName("avg_gct_ms") val avgGCTMs: Double,
    @SerializedName("avg_trunk_lean_deg") val avgTrunkLeanDeg: Double = 0.0,
    // ── Time-series arrays (parallel, same length) ──
    @SerializedName("elapsed_seconds_array") val elapsedSecondsArray: List<Double> = emptyList(),
    @SerializedName("cadence_array") val cadenceArray: List<Double> = emptyList(),
    @SerializedName("amplitude_array") val amplitudeArray: List<Double> = emptyList(),
    @SerializedName("gct_array") val gctArray: List<Double> = emptyList(),
    @SerializedName("trunk_lean_array") val trunkLeanArray: List<Double> = emptyList(),
    // ── Path / map data ──
    @SerializedName("path_coordinates") val pathCoordinates: List<PathCoordinate> = emptyList(),
    // ── Coach prompts during session ──
    @SerializedName("coach_prompts") val coachPrompts: List<SessionCoachPrompt> = emptyList(),
) {
    /** Build a list of [ReplayDataPoint]s from the parallel arrays. */
    val dataPoints: List<ReplayDataPoint>
        get() {
            val n =
                minOf(
                    elapsedSecondsArray.size,
                    cadenceArray.size,
                    amplitudeArray.size,
                    gctArray.size,
                    trunkLeanArray.size,
                )
            return (0 until n).map { i ->
                ReplayDataPoint(
                    elapsedSeconds = elapsedSecondsArray[i],
                    cadenceSPM = cadenceArray[i],
                    amplitudeCm = amplitudeArray[i],
                    gctMs = gctArray[i],
                    trunkLeanDeg = trunkLeanArray[i],
                )
            }
        }

    /** Total number of data points. */
    val dataPointCount: Int get() = dataPoints.size
}
