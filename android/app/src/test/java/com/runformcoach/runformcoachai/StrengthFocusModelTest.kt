package com.runformcoach.runformcoachai

import com.google.gson.Gson
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class StrengthFocusModelTest {
    @Test
    fun `analysis payload preserves strength focus hierarchy and exercise rationale`() {
        val payload =
            """
                {
                  "summary": "Form needs attention",
                  "confidence": 0.82,
                  "metrics": [],
                  "issues": [{
                    "title": "Vertical Oscillation",
                    "severity": "High",
                    "explanation": "Excessive vertical movement wastes energy.",
                    "recommended_exercises": [{
                      "name": "Plyometric Box Jumps",
                      "category": "Plyometrics",
                      "sets": 3,
                      "reps": "10",
                      "frequency_per_week": 2,
                      "reason": "Improve explosive power and reduce vertical movement."
                    }]
                  }],
                  "video_quality_score": 0.9
                }
            """.trimIndent()

        val result = Gson().fromJson(payload, AnalysisResponse::class.java)
        val issue = result.issues.single()
        val exercise = issue.recommendedExercises.single()

        assertEquals("Vertical Oscillation", issue.title)
        assertEquals("High", issue.severity)
        assertEquals("Excessive vertical movement wastes energy.", issue.explanation)
        assertEquals("Plyometric Box Jumps", exercise.name)
        assertEquals("Plyometrics", exercise.category)
        assertEquals(3, exercise.sets)
        assertEquals("10", exercise.reps)
        assertEquals(2, exercise.frequencyPerWeek)
        assertEquals("Improve explosive power and reduce vertical movement.", exercise.reason)
    }
}
