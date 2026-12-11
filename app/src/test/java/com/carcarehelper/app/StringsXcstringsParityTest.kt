package com.carcarehelper.app

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.w3c.dom.Node
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory

/**
 * Strings parity between platforms (docs/ios-port.md §10 practice 4): the key
 * sets of Android string resources and the iOS String Catalog must match
 * exactly — same rule as RU+EN parity, extended to the second OS — and so must
 * the values. The catalog carries the Android res text after the generator's
 * two documented transformations (Android → NSString positional specifiers and
 * aapt's enclosing-quote strip); normalize() mirrors them on the Android side
 * of the comparison.
 *
 * The catalog is generated: after changing any strings*.xml, run
 * `python3 scripts/gen-xcstrings.py` in the same change, or this test fails
 * the Docker check.sh gate.
 */
class StringsXcstringsParityTest {
    /** Android positional specifier (%1$s, %2$d) — never valid raw in a catalog value. */
    private val androidPositionalSpecifier = Regex("""%(\d+)\$([sd])""")

    @Test
    fun `android and ios string key sets match`() {
        val appDir = File(System.getProperty("user.dir"))
        val root = appDir.parentFile ?: error("working dir has no parent (expected the :app module dir)")
        val androidKeys = readAndroidKeys(File(root, "app/src/main/res/values"))
        val iosKeys = readIosKeys(File(root, "ios/CarCareHelper/Localizable.xcstrings"))

        val missingOnIos = androidKeys - iosKeys
        val missingOnAndroid = iosKeys - androidKeys
        assertTrue(
            "Keys missing in ios/CarCareHelper/Localizable.xcstrings: $missingOnIos\n" +
                "Run: python3 scripts/gen-xcstrings.py",
            missingOnIos.isEmpty(),
        )
        assertTrue(
            "Keys present in Localizable.xcstrings but not in Android strings: $missingOnAndroid\n" +
                "Remove them from the catalog (scripts/gen-xcstrings.py regenerates from Android).",
            missingOnAndroid.isEmpty(),
        )
    }

    @Test
    fun `ios catalog values carry no android positional placeholders`() {
        val appDir = File(System.getProperty("user.dir"))
        val root = appDir.parentFile ?: error("working dir has no parent (expected the :app module dir)")
        val catalog = File(root, "ios/CarCareHelper/Localizable.xcstrings")
        val offenders = readIosValues(catalog).filter { androidPositionalSpecifier.containsMatchIn(it) }
        assertTrue(
            "Catalog values still carry Android positional placeholders (%1\$s/%1\$d are unusable " +
                "with String(format:)): $offenders\nRun: python3 scripts/gen-xcstrings.py",
            offenders.isEmpty(),
        )
    }

    @Test
    fun `android res values match ios catalog values`() {
        val appDir = File(System.getProperty("user.dir"))
        val root = appDir.parentFile ?: error("working dir has no parent (expected the :app module dir)")
        val androidByLocale =
            mapOf(
                "en" to readAndroidLocale(File(root, "app/src/main/res/values")),
                "ru" to readAndroidLocale(File(root, "app/src/main/res/values-ru")),
            )
        val iosValues = readIosValuesByKey(File(root, "ios/CarCareHelper/Localizable.xcstrings"))

        val mismatches = mutableListOf<String>()
        for ((key, byLocale) in iosValues) {
            for ((locale, actual) in byLocale) {
                compareCatalogValue(androidByLocale[locale], key, locale, actual, mismatches)
            }
        }
        assertTrue(
            "Catalog values diverge from Android res (after the aapt quote strip + specifier " +
                "conversion — see normalize()):\n${mismatches.joinToString("\n")}",
            mismatches.isEmpty(),
        )
    }

    /** Collects one key/locale catalog-vs-Android comparison into mismatches. */
    private fun compareCatalogValue(
        android: AndroidLocale?,
        key: String,
        locale: String,
        actual: Map<String, String>,
        mismatches: MutableList<String>,
    ) {
        if (android == null) {
            mismatches += "$key: unexpected catalog locale $locale"
            return
        }
        val expected = expectedAndroidValues(android, key)
        when {
            expected == null -> mismatches += "$key: present in the catalog but missing from Android res $locale"
            expected != actual -> mismatches += "$key/$locale: android=$expected ios=$actual"
        }
    }

    @Test
    fun `aapt enclosing quotes are stripped from quoted values in the catalog`() {
        // oil_delta_ml and oil_hint_km are wrapped in one pair of double quotes in strings_oil.xml
        // (en+ru) so aapt preserves their leading whitespace; the generator mirrors that strip, so
        // the catalog must keep the leading space/slash and never show the quote characters.
        val appDir = File(System.getProperty("user.dir"))
        val root = appDir.parentFile ?: error("working dir has no parent (expected the :app module dir)")
        val iosValues = readIosValuesByKey(File(root, "ios/CarCareHelper/Localizable.xcstrings"))
        val expected =
            mapOf(
                "oil_delta_ml" to mapOf("en" to " (%1\$@ ml)", "ru" to " (%1\$@ мл)"),
                "oil_hint_km" to mapOf("en" to " / %1\$@ km", "ru" to " / %1\$@ км"),
            )
        for ((key, expectedByLocale) in expected) {
            val byLocale = iosValues[key]
            assertTrue("missing catalog key $key", byLocale != null)
            for ((locale, expectedValue) in expectedByLocale) {
                val actual = byLocale!![locale]?.get("")
                assertTrue("$key/$locale missing in the catalog", actual != null)
                assertTrue(
                    "$key/$locale must start with a space (aapt keeps the whitespace inside the quotes), " +
                        "was: $actual",
                    actual!!.startsWith(" "),
                )
                assertTrue(
                    "$key/$locale must contain no quote characters (aapt strips the enclosing pair), " +
                        "was: $actual",
                    !actual.contains('"'),
                )
                assertEquals("$key/$locale value", expectedValue, actual)
            }
        }
    }

    /** string + plurals names from every strings*.xml in the locale dir. */
    private fun readAndroidKeys(valuesDir: File): Set<String> {
        val xmlFiles = valuesDir.listFiles { f -> f.name.startsWith("strings") && f.name.endsWith(".xml") }
        val keys = mutableSetOf<String>()
        for (file in xmlFiles.orEmpty()) {
            val doc = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(file)
            val children = doc.documentElement.childNodes
            for (i in 0 until children.length) {
                val name = nodeKeyName(children.item(i))
                if (name != null) keys.add(name)
            }
        }
        return keys
    }

    /** The name of a DOM node when it is a <string> or <plurals> entry, else null. */
    private fun nodeKeyName(node: Node): String? =
        when {
            node.nodeType != Node.ELEMENT_NODE -> null
            node.nodeName != "string" && node.nodeName != "plurals" -> null
            else -> node.attributes.getNamedItem("name")?.nodeValue
        }

    /** Top-level keys of the "strings" object in the xcstrings JSON. */
    private fun readIosKeys(catalog: File): Set<String> {
        val json = Json.parseToJsonElement(catalog.readText()).jsonObject
        val strings = json["strings"] as? JsonObject ?: error("no strings object in $catalog")
        return strings.keys
    }

    /**
     * Every translated value of the catalog keyed for comparison:
     * key -> locale -> ("" to value) for a plain string entry or
     * (quantity to value) per plural variation.
     */
    private fun readIosValuesByKey(catalog: File): Map<String, Map<String, Map<String, String>>> {
        val json = Json.parseToJsonElement(catalog.readText()).jsonObject
        val strings = json["strings"] as? JsonObject ?: error("no strings object in $catalog")
        val result = mutableMapOf<String, Map<String, Map<String, String>>>()
        for ((key, entryElement) in strings) {
            val localizations = entryElement.jsonObject["localizations"] as? JsonObject ?: continue
            val byLocale = mutableMapOf<String, Map<String, String>>()
            for ((locale, locElement) in localizations) {
                byLocale[locale] = readIosLocalizationValues(locElement.jsonObject)
            }
            result[key] = byLocale
        }
        return result
    }

    /** "" to value for a plain string localization, quantity to value per plural variation. */
    private fun readIosLocalizationValues(localization: JsonObject): Map<String, String> {
        val values = mutableMapOf<String, String>()
        (localization["stringUnit"] as? JsonObject)?.let { values[""] = stringValueOf(it) }
        val plural = (localization["variations"] as? JsonObject)?.get("plural") as? JsonObject
        if (plural != null) {
            for ((quantity, variationElement) in plural) {
                val unit = variationElement.jsonObject["stringUnit"] as? JsonObject
                if (unit != null) values[quantity] = stringValueOf(unit)
            }
        }
        return values
    }

    /** Every translated value of the catalog (string units + plural variations, all locales). */
    private fun readIosValues(catalog: File): List<String> =
        readIosValuesByKey(catalog).flatMap { it.value.values }.flatMap { it.values }

    /** The "value" text of a stringUnit-shaped object, or an empty string when malformed. */
    private fun stringValueOf(stringUnit: JsonObject): String {
        val value = stringUnit["value"] as? JsonPrimitive
        return value?.content ?: ""
    }

    /** One locale dir of Android res: plain string values + per-plural item values (raw XML text). */
    private data class AndroidLocale(
        val strings: Map<String, String>,
        val plurals: Map<String, Map<String, String>>,
    )

    /**
     * Raw XML text of every string/plural item in a locale dir — the same text
     * scripts/gen-xcstrings.py reads (DOM textContent = ElementTree itertext).
     * Deliberately raw: the enclosing-quote strip happens in normalize(), not
     * here, so the input mirrors the generator's input exactly.
     */
    private fun readAndroidLocale(valuesDir: File): AndroidLocale {
        val xmlFiles = valuesDir.listFiles { f -> f.name.startsWith("strings") && f.name.endsWith(".xml") }
        val strings = mutableMapOf<String, String>()
        val plurals = mutableMapOf<String, Map<String, String>>()
        for (file in xmlFiles.orEmpty()) {
            val doc = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(file)
            val children = doc.documentElement.childNodes
            for (i in 0 until children.length) {
                readAndroidEntry(children.item(i), strings, plurals)
            }
        }
        return AndroidLocale(strings, plurals)
    }

    /** Reads one <string>/<plurals> element into the locale tables, ignoring anything else. */
    private fun readAndroidEntry(
        node: Node,
        strings: MutableMap<String, String>,
        plurals: MutableMap<String, Map<String, String>>,
    ) {
        if (node.nodeType != Node.ELEMENT_NODE) return
        val name = node.attributes?.getNamedItem("name")?.nodeValue ?: return
        when (node.nodeName) {
            "string" -> strings[name] = node.textContent
            "plurals" -> plurals[name] = readPluralItems(node)
        }
    }

    /** quantity to raw item text for one <plurals> element. */
    private fun readPluralItems(node: Node): Map<String, String> {
        val items = mutableMapOf<String, String>()
        for (j in 0 until node.childNodes.length) {
            val item = node.childNodes.item(j)
            if (item.nodeType == Node.ELEMENT_NODE && item.nodeName == "item") {
                val quantity = item.attributes.getNamedItem("quantity")?.nodeValue
                if (quantity != null) items[quantity] = item.textContent
            }
        }
        return items
    }

    /**
     * Expected catalog values for one key from an Android locale dir: "" to value
     * for a plain string, quantity to value for a plural; null when the key is
     * absent from that locale.
     */
    private fun expectedAndroidValues(
        android: AndroidLocale,
        key: String,
    ): Map<String, String>? =
        when {
            android.strings.containsKey(key) -> mapOf("" to normalize(android.strings.getValue(key)))
            android.plurals.containsKey(key) -> android.plurals.getValue(key).mapValues { (_, raw) -> normalize(raw) }
            else -> null
        }

    /** Raw Android XML text → the catalog value, in the generator's order (strip → ios_format). */
    private fun normalize(rawAndroidValue: String): String = iosSpecifiers(stripEnclosingQuotes(rawAndroidValue))

    /** Android positional specifier → NSString counterpart, mirroring the generator's ios_format(). */
    private fun iosSpecifiers(value: String): String =
        androidPositionalSpecifier.replace(value) { match ->
            "%" + match.groupValues[1] + "\$" + if (match.groupValues[2] == "s") "@" else "ld"
        }

    /**
     * Strips ONE enclosing double-quote pair, mirroring aapt's build-time rule
     * (scripts/gen-xcstrings.py strip_enclosing_quotes): Android resource values
     * may be wrapped in a single pair of `"` to protect leading/trailing
     * whitespace, and aapt removes exactly that pair when compiling — the Android
     * UI never shows the quote characters. The comparison must normalize the
     * Android side the same way: the raw XML text read here still carries the
     * quotes, while the generated catalog strips them. Canonical case:
     * oil_delta_ml, `" (%1$s ml)"` → ` (%1$s ml)`. Inner quotes and escaped
     * quotes are untouched; whitespace inside the pair is preserved.
     */
    private fun stripEnclosingQuotes(text: String): String =
        if (text.length >= 2 && text.first() == '"' && text.last() == '"') {
            text.substring(1, text.length - 1)
        } else {
            text
        }
}
