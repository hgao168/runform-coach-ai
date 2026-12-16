package com.runformcoach.runformcoachai

import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import java.util.Locale

private val labelSeparators = Regex("""[\s\p{Pd}_/()]+""")

internal fun analysisLabelKey(value: String): String = value.lowercase(Locale.ROOT).replace(labelSeparators, " ").trim()

@StringRes
internal fun analysisMetricNameResource(name: String): Int? =
    when (analysisLabelKey(name)) {
        "cadence", "step frequency" -> R.string.analysis_metric_cadence
        "overstride", "overstride risk" -> R.string.analysis_metric_overstride
        "trunk lean", "trunk lean degrees" -> R.string.analysis_metric_trunk_lean
        "knee valgus hip stability", "knee valgus", "knee valgus risk", "hip stability" -> R.string.analysis_metric_knee_valgus
        "vertical oscillation", "vertical amplitude", "amplitude" -> R.string.analysis_metric_vertical_oscillation
        "shoulder elevation" -> R.string.analysis_metric_shoulder_elevation
        "arm swing" -> R.string.analysis_metric_arm_swing
        "arm crossing knitting", "arm crossing", "knitting" -> R.string.analysis_metric_arm_crossing
        "backward elbow drive", "rearward elbow drive" -> R.string.analysis_metric_backward_elbow_drive
        "elbow angle", "elbow flexion" -> R.string.analysis_metric_elbow_angle
        "shoulder arm independence" -> R.string.analysis_metric_shoulder_arm_independence
        "pelvic drop hip symmetry", "pelvic drop", "hip symmetry" -> R.string.analysis_metric_pelvic_drop
        "step symmetry" -> R.string.analysis_metric_step_symmetry
        "head forward position", "head forward", "forward head posture" -> R.string.analysis_metric_head_forward
        "posture score" -> R.string.analysis_metric_posture_score
        "efficiency score" -> R.string.analysis_metric_efficiency_score
        "stability score" -> R.string.analysis_metric_stability_score
        "propulsion score" -> R.string.analysis_metric_propulsion_score
        "arm mechanics score" -> R.string.analysis_metric_arm_mechanics_score
        "symmetry score" -> R.string.analysis_metric_symmetry_score
        "injury risk score" -> R.string.analysis_metric_injury_risk_score
        "video quality", "video quality score" -> R.string.analysis_metric_video_quality
        "ground contact", "ground contact time", "gct" -> R.string.analysis_metric_ground_contact
        else -> null
    }

@StringRes
internal fun analysisMetricStatusResource(status: String): Int? =
    when (analysisLabelKey(status)) {
        "excellent" -> R.string.analysis_status_excellent
        "good" -> R.string.analysis_status_good
        "moderate" -> R.string.analysis_status_moderate
        "fair" -> R.string.analysis_status_fair
        "needs work", "needs improvement" -> R.string.analysis_status_needs_work
        "critical" -> R.string.analysis_status_critical
        "poor" -> R.string.analysis_status_poor
        "not measurable" -> R.string.analysis_status_not_measurable
        else -> null
    }

@Composable
internal fun analysisMetricName(name: String): String {
    val context = LocalContext.current
    if (AppLanguageManager.effectiveLanguageCode(context) != "zh") return name
    return analysisMetricNameResource(name)?.let { stringResource(it) } ?: name
}

@Composable
internal fun analysisMetricStatus(status: String): String {
    val context = LocalContext.current
    if (AppLanguageManager.effectiveLanguageCode(context) != "zh") return status
    return analysisMetricStatusResource(status)?.let { stringResource(it) } ?: status
}
