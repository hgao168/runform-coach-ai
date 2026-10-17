package com.runformcoach.runformcoachai

import java.util.Locale

/**
 * A physical estimate reported by the analysis source, never derived from a form score.
 * Older pose-analysis responses put these numbers in their explanations; video analyses
 * without an explicit estimate intentionally return null.
 */
internal data class MetricEstimate(
    val value: Double,
    val unit: String,
) {
    fun display(): String {
        val number =
            if (value % 1.0 == 0.0) {
                value.toInt().toString()
            } else {
                String.format(Locale.ROOT, "%.1f", value)
            }
        return if (unit == "°") "$number°" else "$number $unit"
    }
}

internal fun metricEstimate(metric: Metric): MetricEstimate? {
    if (metric.status.equals("Not measurable", ignoreCase = true)) return null

    val canonicalUnit =
        when (metric.unit?.trim()?.lowercase(Locale.ROOT)) {
            "spm", "steps/min", "steps per minute" -> "spm"
            "degrees", "degree", "deg", "°" -> "°"
            else -> null
        }
    val explicit = metric.estimatedValue
    if (explicit != null && explicit.isFinite() && canonicalUnit != null) {
        if (canonicalUnit == "spm" && explicit in 50.0..300.0) return MetricEstimate(explicit, canonicalUnit)
        if (canonicalUnit == "°" && explicit in 0.0..180.0) return MetricEstimate(explicit, canonicalUnit)
    }

    // Compatibility with already-saved Apple Vision pose analyses.
    val explanation = metric.explanation
    val value =
        when (metric.name.lowercase(Locale.ROOT)) {
            "cadence" ->
                Regex("""Estimated cadence:\s*(\d+(?:\.\d+)?)\s*steps/min""", RegexOption.IGNORE_CASE)
                    .find(explanation)
                    ?.groupValues
                    ?.get(1)
                    ?.toDoubleOrNull()
                    ?.takeIf { it in 50.0..300.0 }
                    ?.let { MetricEstimate(it, "spm") }
            "trunk lean" ->
                Regex("""Average trunk angle:\s*(\d+(?:\.\d+)?)°""", RegexOption.IGNORE_CASE)
                    .find(explanation)
                    ?.groupValues
                    ?.get(1)
                    ?.toDoubleOrNull()
                    ?.takeIf { it in 0.0..90.0 }
                    ?.let { MetricEstimate(it, "°") }
            "backward elbow drive" ->
                Regex("""Rearward elbow drive angle around\s*(\d+(?:\.\d+)?)°""", RegexOption.IGNORE_CASE)
                    .find(explanation)
                    ?.groupValues
                    ?.get(1)
                    ?.toDoubleOrNull()
                    ?.takeIf { it in 0.0..180.0 }
                    ?.let { MetricEstimate(it, "°") }
            "elbow angle" ->
                Regex("""Average elbow flexion around\s*(\d+(?:\.\d+)?)°""", RegexOption.IGNORE_CASE)
                    .find(explanation)
                    ?.groupValues
                    ?.get(1)
                    ?.toDoubleOrNull()
                    ?.takeIf { it in 0.0..180.0 }
                    ?.let { MetricEstimate(it, "°") }
            else -> null
        }
    return value
}
