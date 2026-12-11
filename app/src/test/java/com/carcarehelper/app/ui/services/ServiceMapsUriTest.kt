package com.carcarehelper.app.ui.services

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * The maps hand-off target: a preset's direct link wins, otherwise the address
 * becomes a `geo:0,0?q=...` query, otherwise there is nothing to open.
 */
class ServiceMapsUriTest {
    @Test
    fun directMapsUrlWins_overTheAddress() {
        assertEquals(
            "https://yandex.ru/maps/?pt=30.3,59.9&z=16",
            mapsTargetUri(
                mapsUrl = "https://yandex.ru/maps/?pt=30.3,59.9&z=16",
                address = "ул. Садовая, 1",
            ),
        )
    }

    @Test
    fun addressFallsBackToGeoQuery_withPercentEncodedSpaces() {
        // URLEncoder would give "+", the geo query reads a literal plus — the
        // builder must hand maps apps real %20 spaces; a comma is %2C.
        assertEquals(
            "geo:0,0?q=%D1%83%D0%BB.%20%D0%A1%D0%B0%D0%B4%D0%BE%D0%B2%D0%B0%D1%8F%2C%201",
            mapsTargetUri(mapsUrl = null, address = "ул. Садовая, 1"),
        )
        assertEquals(
            "geo:0,0?q=Garage%2012",
            mapsTargetUri(mapsUrl = "  ", address = "Garage 12"),
        )
    }

    @Test
    fun neitherLinkNorAddress_resolvesToNothing() {
        assertNull(mapsTargetUri(mapsUrl = null, address = null))
        assertNull(mapsTargetUri(mapsUrl = "", address = "  "))
    }
}
