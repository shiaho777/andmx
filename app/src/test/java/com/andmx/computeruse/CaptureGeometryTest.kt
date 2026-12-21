package com.andmx.computeruse

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class CaptureGeometryTest {
    @Test fun oddWidthUsesTheSizeOfTheActualScreenshot() {
        val space = CaptureGeometry(1081, 1920, 0)
        assertEquals(577 to 1024, space.imageWidth to space.imageHeight)
        assertEquals(1080 to 1919, space.screenPoint(576, 1023))
        assertNull(space.screenPoint(577, 0))
        assertNull(space.screenPoint(0, -1))
    }

    @Test fun smallScreensKeepTheirOriginalCoordinates() {
        val space = CaptureGeometry(800, 480, 1)
        assertEquals(800 to 480, space.imageWidth to space.imageHeight)
        assertEquals(799 to 479, space.screenPoint(799, 479))
        assertNull(space.screenPoint(800, 479))
    }
}
