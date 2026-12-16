package com.runformcoach.runformcoachai

import com.google.gson.annotations.SerializedName

/** Shared profile fields edited by Android. Missing values are left unchanged by the API. */
data class SharedProfile(
    @SerializedName("ios_user_id") val userId: String,
    @SerializedName("first_name") val firstName: String? = null,
    @SerializedName("last_name") val lastName: String? = null,
    @SerializedName("nickname") val nickname: String? = null,
    @SerializedName("level") val level: String? = null,
    @SerializedName("weekly_mileage_km") val weeklyMileageKm: Double? = null,
    @SerializedName("running_days_per_week") val runningDaysPerWeek: Int? = null,
    @SerializedName("height_cm") val heightCm: Double? = null,
    @SerializedName("weight_kg") val weightKg: Double? = null,
    @SerializedName("target") val target: String? = null,
    @SerializedName("injury_note") val injuryNote: String? = null,
    @SerializedName("weekly_exercise_hours") val weeklyExerciseHours: Double? = null,
) {
    fun applyTo(local: TesterProfile): TesterProfile {
        val weekdays = local.selectedRunDays.takeIf { runningDaysPerWeek == null || it.size == runningDaysPerWeek }
        return local.copy(
            firstName = firstName ?: local.firstName,
            lastName = lastName ?: local.lastName,
            nickname = nickname ?: local.nickname,
            level = level ?: local.level,
            weeklyMileageKm = weeklyMileageKm ?: local.weeklyMileageKm,
            runningDaysPerWeek = runningDaysPerWeek ?: local.runningDaysPerWeek,
            heightCm = heightCm ?: local.heightCm,
            weightKg = weightKg ?: local.weightKg,
            target = target ?: local.target,
            injuryNote = injuryNote ?: local.injuryNote,
            weeklyExerciseHours = weeklyExerciseHours ?: local.weeklyExerciseHours,
            selectedRunDays = weekdays.orEmpty(),
        )
    }

    companion object {
        fun changes(
            userId: String,
            before: TesterProfile,
            after: TesterProfile,
        ): SharedProfile =
            SharedProfile(
                userId = userId,
                firstName = after.firstName.takeIf { it != before.firstName },
                lastName = after.lastName.takeIf { it != before.lastName },
                nickname = after.nickname.takeIf { it != before.nickname },
                level = after.level.takeIf { it != before.level },
                weeklyMileageKm = after.weeklyMileageKm.takeIf { it.toFloat() != before.weeklyMileageKm.toFloat() },
                runningDaysPerWeek = after.runningDaysPerWeek.takeIf { it != before.runningDaysPerWeek },
                heightCm = after.heightCm.takeIf { it.toFloat() != before.heightCm.toFloat() },
                weightKg = after.weightKg.takeIf { it.toFloat() != before.weightKg.toFloat() },
                target = after.target.takeIf { it != before.target },
                injuryNote = after.injuryNote.takeIf { it != before.injuryNote },
                weeklyExerciseHours = after.weeklyExerciseHours.takeIf { it.toFloat() != before.weeklyExerciseHours.toFloat() },
            )
    }
}

data class ProfileSaveConfirmation(
    @SerializedName("saved") val saved: Boolean,
    @SerializedName("ios_user_id") val userId: String,
)
