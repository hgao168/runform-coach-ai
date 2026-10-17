package com.runformcoach.runformcoachai

import com.google.gson.Gson
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

class MetricValuesTest {
    private fun metric(
        name: String = "Cadence",
        explanation: String = "",
        status: String = "Moderate",
        value: Double? = null,
        unit: String? = null,
    ) = Metric(name, 0.6, status, explanation, value, unit)

    @Test
    fun `explicit estimated cadence is shown separately from its score`() {
        val parsed =
            Gson().fromJson(
                """{"name":"Cadence","score":0.6,"status":"Moderate","explanation":"Quick steps","estimated_value":180,"unit":"spm"}""",
                Metric::class.java,
            )
        assertEquals("180 spm", metricEstimate(parsed)?.display())
        assertEquals(0.6, parsed.score)
    }

    @Test
    fun `legacy pose explanation exposes only an explicitly stated number`() {
        assertEquals(
            "172 spm",
            metricEstimate(metric(explanation = "Estimated cadence: 172 steps/min (target 160–180 spm)."))?.display(),
        )
        assertEquals(
            "4.5°",
            metricEstimate(metric(name = "Trunk lean", explanation = "Average trunk angle: 4.5°."))?.display(),
        )
    }

    @Test
    fun `a percentage or qualitative cadence never becomes a physical value`() {
        assertNull(metricEstimate(metric(explanation = "Cadence appears slightly low.")))
        assertNull(metricEstimate(metric(explanation = "Estimated cadence: 180 steps/min.", status = "Not measurable")))
        assertNull(metricEstimate(metric(value = 500.0, unit = "spm")))
        assertNull(metricEstimate(metric(value = 180.0, unit = null)))
    }
}
