package com.carcarehelper.app.ui.settings

import androidx.appcompat.app.AppCompatDelegate
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.core.os.LocaleListCompat
import com.carcarehelper.app.MainActivity
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Language card end-to-end under Robolectric, driven through the REAL app:
 * [MainActivity] launches its own AppShell, the test taps the Settings tab and
 * the Language options on the real screen (real container stores + real
 * [com.carcarehelper.app.settings.AppCompatLocaleApplier]). The host matters:
 * on API 33+ appcompat resolves the LocaleManager through an ACTIVE
 * AppCompatDelegate, so with a plain ComponentActivity host both set and get
 * are silent no-ops — the failure the first draft of this test hit. Launching
 * MainActivity also proves the manifest theme is an AppCompat descendant
 * (AppCompatActivity crashes otherwise). Robolectric's LocaleManager shadow
 * keeps applied locales in memory, which is what we assert. "System" must
 * apply the EMPTY list (follow the system). The theme card also has a
 * "System" button and renders before the language one, so the language option
 * is matched by collection index.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class SettingsScreenLanguageTest {
    @get:Rule
    val composeRule = createAndroidComposeRule(MainActivity::class.java)

    @Test
    fun tappingRussian_onRealSettingsTab_appliesPerAppLocales() {
        openSettingsTab()

        composeRule.onNodeWithText("Русский").performScrollTo().performClick()

        composeRule.waitUntil(TIMEOUT_MILLIS) {
            AppCompatDelegate.getApplicationLocales().toLanguageTags() == "ru"
        }
        assertEquals("ru", AppCompatDelegate.getApplicationLocales().toLanguageTags())
        composeRule.onNodeWithText("Русский").assertIsSelected()
    }

    @Test
    fun tappingSystem_afterRussian_appliesEmptyLocaleList() {
        openSettingsTab()

        composeRule.onNodeWithText("Русский").performScrollTo().performClick()
        composeRule.waitUntil(TIMEOUT_MILLIS) {
            AppCompatDelegate.getApplicationLocales().toLanguageTags() == "ru"
        }

        // Both cards have a "System" button; Appearance renders before Language
        // in the settings column, so the language option is the second match.
        composeRule.onAllNodesWithText("System")[1].performScrollTo().performClick()
        composeRule.waitUntil(TIMEOUT_MILLIS) {
            AppCompatDelegate.getApplicationLocales().isEmpty
        }

        assertEquals(LocaleListCompat.getEmptyLocaleList(), AppCompatDelegate.getApplicationLocales())
    }

    /** Taps the bottom-bar Settings tab and waits for the Language card. */
    private fun openSettingsTab() {
        composeRule.waitUntil(TIMEOUT_MILLIS) {
            composeRule.onAllNodesWithText("Settings").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithText("Settings").performClick()
        composeRule.waitUntil(TIMEOUT_MILLIS) {
            composeRule.onAllNodesWithText("Language").fetchSemanticsNodes().isNotEmpty()
        }
    }

    private companion object {
        const val TIMEOUT_MILLIS = 10_000L
    }
}
