package com.runformcoach.runformcoachai

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

internal data class TrendPoint(
    val timestamp: Long,
    val dateLabel: String,
    val confidence: Double?,
    val cadence: Double?,
    val verticalOscillation: Double?,
    val groundContactTime: Double?,
)

/** History is newest-first. Keep the latest 20 analyses in chronological chart order. */
internal fun extractTrendData(history: List<AnalysisHistoryItem>): List<TrendPoint> {
    val dateFormat = SimpleDateFormat("M/d", Locale.getDefault())
    return history.sortedBy { it.createdAt }.takeLast(20).map { item ->
        val metrics = item.result.metrics
        TrendPoint(
            timestamp = item.createdAt,
            dateLabel = dateFormat.format(Date(item.createdAt)),
            confidence = item.result.confidence.validTrendScore(),
            cadence = metrics.firstOrNull { it.name.contains("cadence", true) || it.name.contains("步频") }?.score.validTrendScore(),
            verticalOscillation =
                metrics
                    .firstOrNull {
                        it.name.contains("vertical", true) || it.name.contains("垂直")
                    }?.score
                    .validTrendScore(),
            groundContactTime =
                metrics
                    .firstOrNull {
                        it.name.contains("ground", true) || it.name.contains("gct", true) || it.name.contains("触地")
                    }?.score
                    .validTrendScore(),
        )
    }
}

private fun Double?.validTrendScore(): Double? = this?.takeIf { it.isFinite() && it in 0.0..1.0 }
