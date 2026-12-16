package com.runformcoach.runformcoachai

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

class AnalysisMetricLabelsTest {
    @Test
    fun `metric labels resolve for current responses and saved results`() {
        val labels =
            mapOf(
                "Trunk lean" to R.string.analysis_metric_trunk_lean,
                " KNEE_VALGUS / HIP_STABILITY " to R.string.analysis_metric_knee_valgus,
                "Vertical oscillation" to R.string.analysis_metric_vertical_oscillation,
                "Shoulder elevation" to R.string.analysis_metric_shoulder_elevation,
                "Arm swing" to R.string.analysis_metric_arm_swing,
                "arm_crossing (knitting)" to R.string.analysis_metric_arm_crossing,
                "Backward elbow drive" to R.string.analysis_metric_backward_elbow_drive,
                "Elbow angle" to R.string.analysis_metric_elbow_angle,
                "Shoulder–arm independence" to R.string.analysis_metric_shoulder_arm_independence,
                "pelvic_drop" to R.string.analysis_metric_pelvic_drop,
                "Arm mechanics score" to R.string.analysis_metric_arm_mechanics_score,
            )

        labels.forEach { (name, resource) -> assertEquals(resource, analysisMetricNameResource(name), name) }
        assertNull(analysisMetricNameResource("Unrecognized metric"))
        assertNull(analysisMetricNameResource("躯干前倾"))
    }

    @Test
    fun `analysis status labels match backend variants`() {
        assertEquals(R.string.analysis_status_good, analysisMetricStatusResource("Good"))
        assertEquals(R.string.analysis_status_moderate, analysisMetricStatusResource(" MODERATE "))
        assertEquals(R.string.analysis_status_needs_work, analysisMetricStatusResource("needs_work"))
        assertEquals(R.string.analysis_status_not_measurable, analysisMetricStatusResource("Not-measurable"))
        assertNull(analysisMetricStatusResource("Future status"))
    }
}
