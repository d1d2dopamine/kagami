package dev.kagami.telemetry.ui.components

import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class KagamiGlyphTest {
    @Test fun allPathsParseIntoReusableVectors() {
        for (glyph in KagamiGlyph.entries) {
            for (filled in listOf(false, true)) {
                val vector = glyph.resolveVector(filled)
                assertEquals(glyph.name, vector.name)
                assertTrue(glyph.name, vector.root.size > 0)
                assertSame(vector, glyph.resolveVector(filled))
            }
        }
    }
}
