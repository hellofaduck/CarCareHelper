package com.carcarehelper.app.core.parts

import com.carcarehelper.app.R

/**
 * Resolves known Russian part tags onto their string resources so an EN
 * interface never shows untranslated tags on part cards. Tags are free-form
 * text in `PartEntity.tag` (MyCar/legacy importers, manual input), so the fix
 * is display-side: a known tag maps to the `@StringRes` key of its canonical
 * localized name, everything else passes through as-is — no DB migration by
 * design. Lookup is case-insensitive and ignores surrounding whitespace.
 */
object PartTagLocalizer {
    // `R` here is only generated compile-time int constants — no Android
    // framework import, so this file stays JVM-pure and plain-JUnit testable.
    private val RU_TAG_TO_RES: Map<String, Int> =
        mapOf(
            "фильтр" to R.string.part_tag_filter,
            "воздушный фильтр" to R.string.part_tag_air_filter,
            "масляный фильтр" to R.string.part_tag_oil_filter,
            "топливный фильтр" to R.string.part_tag_fuel_filter,
            "салонный фильтр" to R.string.part_tag_cabin_filter,
            "тормозная система" to R.string.part_tag_brake_system,
            "тормозные диски" to R.string.part_tag_brake_discs,
            "тормозные колодки" to R.string.part_tag_brake_pads,
            "свечи" to R.string.part_tag_spark_plugs,
            "свечи зажигания" to R.string.part_tag_spark_plugs,
            "масло" to R.string.part_tag_oil,
            "антифриз" to R.string.part_tag_antifreeze,
            "тормозная жидкость" to R.string.part_tag_brake_fluid,
            "жидкость омывателя" to R.string.part_tag_washer_fluid,
            "аккумулятор" to R.string.part_tag_battery,
            "ремень" to R.string.part_tag_belt,
            "ремень грм" to R.string.part_tag_timing_belt,
            "шины" to R.string.part_tag_tires,
            "дворники" to R.string.part_tag_wipers,
            "амортизаторы" to R.string.part_tag_shock_absorbers,
            "сцепление" to R.string.part_tag_clutch,
            "лампы" to R.string.part_tag_bulbs,
            // Values actually written by the importers: MyCar `type` and the
            // legacy CSV `Категория` column.
            "запчасть" to R.string.part_tag_spare_part,
            "двигатель" to R.string.part_tag_engine,
            "трансмиссия" to R.string.part_tag_transmission,
        )

    /**
     * The `@StringRes` key of the canonical localized name for a known tag,
     * or null when [rawTag] is null, blank or unknown — callers display the
     * original text in that case.
     */
    fun localizedResId(rawTag: String?): Int? = rawTag?.trim()?.lowercase()?.let(RU_TAG_TO_RES::get)
}
