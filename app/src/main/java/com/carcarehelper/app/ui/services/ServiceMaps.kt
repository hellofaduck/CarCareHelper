package com.carcarehelper.app.ui.services

import java.net.URLEncoder

private const val GEO_QUERY_PREFIX = "geo:0,0?q="

/**
 * Resolves the URI string a service opens in the maps app with:
 * a preset's direct [mapsUrl] wins; otherwise the [address] becomes a
 * `geo:0,0?q=<url-encoded address>` query that any installed maps app
 * (Yandex.Maps among them) handles. Null when there is nothing to open.
 *
 * Pure string logic (JVM-testable): the caller parses it into an
 * `android.net.Uri` for an ACTION_VIEW intent — opening an external app needs
 * no permissions.
 */
internal fun mapsTargetUri(
    mapsUrl: String?,
    address: String?,
): String? =
    when {
        !mapsUrl.isNullOrBlank() -> mapsUrl.trim()
        !address.isNullOrBlank() -> GEO_QUERY_PREFIX + encodeGeoQuery(address.trim())
        else -> null
    }

/**
 * Percent-encodes a `geo:` query the way the scheme expects: URLEncoder's
 * form encoding alone would turn spaces into `+`, which maps apps read as a
 * literal plus — they get real `%20` spaces instead.
 */
private fun encodeGeoQuery(value: String): String = URLEncoder.encode(value, "UTF-8").replace("+", "%20")
