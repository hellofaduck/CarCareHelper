package com.carcarehelper.app.ui.timeline

import android.content.res.Configuration
import android.content.res.Resources
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.util.Locale

/**
 * [formatMonths] in both app locales: months only below a year, whole years,
 * and years plus a month remainder. RU plurals resolve through the values-ru
 * quantity forms (год/года/лет all abbreviate to «г.»).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class TimelineFormattersTest {
    @Test
    fun formatMonths_belowAYear_monthsOnly_english() {
        val resources = resourcesFor("en")
        assertEquals("0 mo.", formatMonths(resources, 0))
        assertEquals("1 mo.", formatMonths(resources, 1))
        assertEquals("9 mo.", formatMonths(resources, 9))
        assertEquals("11 mo.", formatMonths(resources, 11))
    }

    @Test
    fun formatMonths_aYearAndUp_yearsAndMonths_english() {
        val resources = resourcesFor("en")
        assertEquals("1 yr.", formatMonths(resources, 12))
        assertEquals("1 yr 1 mo.", formatMonths(resources, 13))
        assertEquals("1 yr 6 mo.", formatMonths(resources, 18))
        assertEquals("2 yr.", formatMonths(resources, 24))
        assertEquals("2 yr 3 mo.", formatMonths(resources, 27))
        assertEquals("2 yr 6 mo.", formatMonths(resources, 30))
    }

    @Test
    fun formatMonths_belowAYear_monthsOnly_russian() {
        val resources = resourcesFor("ru")
        assertEquals("0 мес.", formatMonths(resources, 0))
        assertEquals("1 мес.", formatMonths(resources, 1))
        assertEquals("9 мес.", formatMonths(resources, 9))
        assertEquals("11 мес.", formatMonths(resources, 11))
    }

    @Test
    fun formatMonths_aYearAndUp_yearsAndMonths_russian() {
        val resources = resourcesFor("ru")
        assertEquals("1 г.", formatMonths(resources, 12))
        assertEquals("1 г. 1 мес.", formatMonths(resources, 13))
        assertEquals("1 г. 6 мес.", formatMonths(resources, 18))
        assertEquals("2 г.", formatMonths(resources, 24))
        assertEquals("2 г. 3 мес.", formatMonths(resources, 27))
        assertEquals("2 г. 6 мес.", formatMonths(resources, 30))
    }

    /** Resources of the app in the given language, so plurals resolve per locale. */
    private fun resourcesFor(language: String): Resources {
        val configuration = Configuration()
        configuration.setLocale(Locale(language))
        return RuntimeEnvironment.getApplication().createConfigurationContext(configuration).resources
    }
}
