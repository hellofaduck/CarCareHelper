package com.carcarehelper.app.core.parts

import com.carcarehelper.app.R
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * Plain JUnit tests for [PartTagLocalizer]: known RU tags resolve to their
 * `@StringRes` key (case/space tolerant), unknown, blank and null tags return
 * null so the UI passes the raw text through.
 */
class PartTagLocalizerTest {
    @Test
    fun knownTag_mapsToItsResourceKey() {
        assertEquals(R.string.part_tag_filter, PartTagLocalizer.localizedResId("Фильтр"))
        assertEquals(R.string.part_tag_brake_system, PartTagLocalizer.localizedResId("Тормозная система"))
        assertEquals(R.string.part_tag_cabin_filter, PartTagLocalizer.localizedResId("Салонный фильтр"))
        assertEquals(R.string.part_tag_battery, PartTagLocalizer.localizedResId("Аккумулятор"))
    }

    @Test
    fun importerTags_areCovered() {
        // Values the importers actually write into PartEntity.tag: the legacy
        // CSV `Категория` column and the MyCar `type` field.
        assertEquals(R.string.part_tag_filter, PartTagLocalizer.localizedResId("Фильтр"))
        assertEquals(R.string.part_tag_engine, PartTagLocalizer.localizedResId("Двигатель"))
        assertEquals(R.string.part_tag_transmission, PartTagLocalizer.localizedResId("Трансмиссия"))
        assertEquals(R.string.part_tag_spare_part, PartTagLocalizer.localizedResId("Запчасть"))
        assertEquals(R.string.part_tag_tires, PartTagLocalizer.localizedResId("Шины"))
    }

    @Test
    fun caseAndSurroundingSpaces_doNotMatter() {
        assertEquals(R.string.part_tag_filter, PartTagLocalizer.localizedResId("фильтр"))
        assertEquals(R.string.part_tag_filter, PartTagLocalizer.localizedResId("ФИЛЬТР"))
        assertEquals(R.string.part_tag_filter, PartTagLocalizer.localizedResId("  Фильтр  "))
        assertEquals(R.string.part_tag_timing_belt, PartTagLocalizer.localizedResId("ремень грм"))
        assertEquals(R.string.part_tag_spark_plugs, PartTagLocalizer.localizedResId("Свечи Зажигания"))
    }

    @Test
    fun unknownTag_returnsNull_forPassthrough() {
        assertNull(PartTagLocalizer.localizedResId("brakes"))
        assertNull(PartTagLocalizer.localizedResId("Кастомный тэг"))
        assertNull(PartTagLocalizer.localizedResId("Фильтр салона двс"))
    }

    @Test
    fun nullOrBlankTag_returnsNull() {
        assertNull(PartTagLocalizer.localizedResId(null))
        assertNull(PartTagLocalizer.localizedResId(""))
        assertNull(PartTagLocalizer.localizedResId("   "))
    }
}
