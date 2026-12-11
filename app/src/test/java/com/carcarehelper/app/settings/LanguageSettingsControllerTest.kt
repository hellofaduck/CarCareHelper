package com.carcarehelper.app.settings

import androidx.core.os.LocaleListCompat
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Language selection logic against a [FakeLocaleApplier]: every choice applies
 * the right per-app locale list, and "System" applies the EMPTY list — the
 * appcompat convention for "follow the system", which is why the app keeps no
 * language store of its own. Robolectric (not plain JUnit) because
 * [LocaleListCompat] resolves the framework LocaleList.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class LanguageSettingsControllerTest {
    @Test
    fun freshController_withoutAppliedLocales_marksSystem() {
        assertEquals(AppLanguage.SYSTEM, LanguageSettingsController(FakeLocaleApplier()).language.value)
    }

    @Test
    fun setRussian_appliesRussianLocaleList_andMarksIt() {
        val applier = FakeLocaleApplier()
        val controller = LanguageSettingsController(applier)

        controller.set(AppLanguage.RUSSIAN)

        assertEquals(listOf("ru"), applier.applied.map { it.toLanguageTags() })
        assertEquals(AppLanguage.RUSSIAN, controller.language.value)
    }

    @Test
    fun setEnglish_appliesEnglishLocaleList() {
        val applier = FakeLocaleApplier()
        val controller = LanguageSettingsController(applier)

        controller.set(AppLanguage.ENGLISH)

        assertEquals(listOf("en"), applier.applied.map { it.toLanguageTags() })
        assertEquals(AppLanguage.ENGLISH, controller.language.value)
    }

    @Test
    fun setSystem_appliesEmptyLocaleList() {
        val applier = FakeLocaleApplier()
        val controller = LanguageSettingsController(applier)
        controller.set(AppLanguage.RUSSIAN)

        controller.set(AppLanguage.SYSTEM)

        assertEquals(listOf("ru", ""), applier.applied.map { it.toLanguageTags() })
        assertTrue(
            "System must apply the EMPTY locale list (appcompat: follow the system)",
            applier.applied[1].isEmpty,
        )
        assertEquals(AppLanguage.SYSTEM, controller.language.value)
    }

    @Test
    fun freshController_withAppliedLocales_marksThatLanguage() {
        val controller =
            LanguageSettingsController(FakeLocaleApplier(initial = LocaleListCompat.forLanguageTags("ru")))

        assertEquals(AppLanguage.RUSSIAN, controller.language.value)
    }
}
