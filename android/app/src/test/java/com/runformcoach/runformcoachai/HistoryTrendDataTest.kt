package com.runformcoach.runformcoachai

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

class HistoryTrendDataTest {
    @Test
    fun chineseMetricNamesAndOverallScoreAreAvailableToChart() {
        val points =
            extractTrendData(
                listOf(
                    analysis(
                        200L,
                        0.82,
                        listOf(
                            Metric("步频", 0.72, "Good", ""),
                            Metric("垂直振幅", 0.65, "Good", ""),
                            Metric("触地时间", 0.78, "Good", ""),
                        ),
                    ),
                    analysis(100L, 0.70, emptyList()),
                ),
            )

        assertEquals(listOf(100L, 200L), points.map { it.timestamp })
        assertEquals(0.70, points[0].confidence!!, 0.001)
        assertEquals(0.82, points[1].confidence!!, 0.001)
        assertEquals(0.72, points[1].cadence!!, 0.001)
        assertEquals(0.65, points[1].verticalOscillation!!, 0.001)
        assertEquals(0.78, points[1].groundContactTime!!, 0.001)
    }

    @Test
    fun oneAnalysisStillHasAnOverallScorePoint() {
        val point = extractTrendData(listOf(analysis(100L, 0.8, emptyList()))).single()

        assertEquals(0.8, point.confidence!!, 0.001)
        assertNull(point.cadence)
    }

    @Test
    fun keepsLatestTwentyAndIgnoresInvalidMetricScores() {
        val points =
            extractTrendData(
                (1L..25L).reversed().map { timestamp ->
                    analysis(timestamp, 0.8, listOf(Metric("Cadence", Double.NaN, "Unknown", "")))
                },
            )

        assertEquals(20, points.size)
        assertEquals(6L, points.first().timestamp)
        assertEquals(25L, points.last().timestamp)
        assertNull(points.last().cadence)
    }

    private fun analysis(
        timestamp: Long,
        confidence: Double,
        metrics: List<Metric>,
    ): AnalysisHistoryItem =
        AnalysisHistoryItem(
            id = timestamp.toString(),
            createdAt = timestamp,
            videoFilename = "test.mp4",
            result =
                AnalysisResponse(
                    summary = "Test",
                    confidence = confidence,
                    metrics = metrics,
                    issues = emptyList(),
                    videoQualityScore = null,
                ),
        )
}
