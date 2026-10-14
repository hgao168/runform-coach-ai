package com.runformcoach.runformcoachai

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class StrengthFocusVideoUrlTest {
    @Test
    fun `China country routes strength exercises to MoveNova`() {
        assertEquals(
            "https://www.movenova.ai/en/exercises",
            strengthFocusVideoUrl("Single-leg squat", "CN"),
        )
    }

    @Test
    fun `China country matching is case insensitive`() {
        assertEquals(
            "https://www.movenova.ai/en/exercises",
            strengthFocusVideoUrl("Calf raise", "cn"),
        )
    }

    @Test
    fun `non-China country routes to a YouTube exercise search`() {
        assertEquals(
            "https://www.youtube.com/results?search_query=Single-leg+squat+running+exercise+form",
            strengthFocusVideoUrl("Single-leg squat", "NL"),
        )
    }

    @Test
    fun `missing country defaults to YouTube`() {
        assertEquals(
            "https://www.youtube.com/results?search_query=Hip+bridge+running+exercise+form",
            strengthFocusVideoUrl("Hip bridge", ""),
        )
    }
}
