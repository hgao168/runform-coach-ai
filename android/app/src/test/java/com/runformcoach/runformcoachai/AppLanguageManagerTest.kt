package com.runformcoach.runformcoachai

import android.content.Context
import android.content.SharedPreferences
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class AppLanguageManagerTest {
    private val editor = mockk<SharedPreferences.Editor>(relaxed = true)
    private val preferences =
        mockk<SharedPreferences> {
            every { edit() } returns editor
        }
    private val context =
        mockk<Context> {
            every { getSharedPreferences("app_language_preferences", Context.MODE_PRIVATE) } returns preferences
        }

    @Test
    fun `English selection is persisted and restored`() {
        every { preferences.getString("language", null) } returns "en"

        AppLanguageManager.set(context, AppLanguage.ENGLISH)

        verify { editor.putString("language", "en") }
        verify { editor.apply() }
        assertEquals(AppLanguage.ENGLISH, AppLanguageManager.selected(context))
        assertEquals("en", AppLanguageManager.effectiveLanguageCode(context))
    }

    @Test
    fun `Simplified Chinese selection is persisted and restored`() {
        every { preferences.getString("language", null) } returns "zh-CN"

        AppLanguageManager.set(context, AppLanguage.SIMPLIFIED_CHINESE)

        verify { editor.putString("language", "zh-CN") }
        assertEquals(AppLanguage.SIMPLIFIED_CHINESE, AppLanguageManager.selected(context))
        assertEquals("zh", AppLanguageManager.effectiveLanguageCode(context))
    }

    @Test
    fun `system selection removes override`() {
        every { preferences.getString("language", null) } returns null

        AppLanguageManager.set(context, AppLanguage.SYSTEM)

        verify { editor.remove("language") }
        assertEquals(AppLanguage.SYSTEM, AppLanguageManager.selected(context))
    }

    @Test
    fun `language selection does not change China exercise provider routing`() {
        every { preferences.getString("language", null) } returns "en"

        assertEquals("en", AppLanguageManager.effectiveLanguageCode(context))
        assertEquals(
            "https://www.movenova.ai/en/exercises",
            strengthFocusVideoUrl("Single-leg squat", "CN"),
        )
    }
}
