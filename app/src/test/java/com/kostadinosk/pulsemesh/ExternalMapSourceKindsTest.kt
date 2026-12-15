package com.kostadinosk.pulsemesh

import com.kostadinosk.pulsemesh.map.CustomHttpTileSource
import com.kostadinosk.pulsemesh.map.CustomMapKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ExternalMapSourceKindsTest {
    private fun src(kind: CustomMapKind, url: String, terms: Boolean = true) =
        CustomHttpTileSource(urlTemplate = url, termsAccepted = terms, kind = kind)

    @Test
    fun xyz_and_tms_flip_y() {
        val t = "https://t.example.org/{z}/{x}/{y}.png"
        assertEquals("https://t.example.org/3/2/1.png", src(CustomMapKind.XYZ, t).buildTileUrl(3, 2, 1))
        assertEquals("https://t.example.org/3/2/6.png", src(CustomMapKind.TMS, t).buildTileUrl(3, 2, 1))
        assertEquals("https://t.example.org/3/2/6.png", src(CustomMapKind.XYZ, "https://t.example.org/{z}/{x}/{-y}.png").buildTileUrl(3, 2, 1))
    }

    @Test
    fun wms_gets_a_web_mercator_box() {
        val url = src(CustomMapKind.WMS, "https://h.example.org/wms?srs=EPSG:3857&bbox={bbox}").buildTileUrl(1, 0, 0)!!
        assertEquals("https://h.example.org/wms?srs=EPSG:3857&bbox=-20037508.342789,0.000000,0.000000,20037508.342789", url)
    }

    @Test
    fun quadkey_matches_bing_example() {
        assertEquals("213", CustomHttpTileSource.quadKey(3, 3, 5))
    }

    @Test
    fun style_json_is_not_a_tile_and_needs_terms() {
        val s = src(CustomMapKind.STYLE_JSON, "https://h.example.org/style.json")
        assertNull(s.buildTileUrl(1, 0, 0))
        assertEquals("https://h.example.org/style.json", s.styleUrl())
        assertNull(src(CustomMapKind.STYLE_JSON, "https://h.example.org/style.json", terms = false).styleUrl())
    }

    @Test
    fun rejects_plain_http_and_missing_placeholders() {
        assertFalse(src(CustomMapKind.XYZ, "http://t.example.org/{z}/{x}/{y}.png").isValid())
        assertFalse(src(CustomMapKind.XYZ, "https://t.example.org/tiles.png").isValid())
        assertFalse(src(CustomMapKind.WMS, "https://h.example.org/wms").isValid())
        assertTrue(src(CustomMapKind.XYZ, "http://localhost:8080/{z}/{x}/{y}.png").isValid())
    }

    @Test
    fun maplibre_template_uses_scheme_and_placeholders() {
        assertEquals("tms", src(CustomMapKind.TMS, "https://t.example.org/{z}/{x}/{y}.png").mapLibreRasterTemplate()!!.second)
        assertEquals("https://h.example.org/wms?bbox={bbox-epsg-3857}",
            src(CustomMapKind.WMS, "https://h.example.org/wms?bbox={bbox}").mapLibreRasterTemplate()!!.first)
    }
}
