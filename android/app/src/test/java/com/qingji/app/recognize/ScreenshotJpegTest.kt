package com.qingji.app.recognize

import org.junit.Assert.assertEquals
import org.junit.Test

class ScreenshotJpegTest {
    @Test
    fun normalPhoneScreenshotKeepsSmallText() {
        assertEquals(1, ScreenshotJpeg.sampleSize(1220, 2712))
        assertEquals(719 to 1600, ScreenshotJpeg.targetSize(1220, 2712))
        assertEquals(1600 to 719, ScreenshotJpeg.targetSize(2712, 1220))
    }

    @Test
    fun longEdgeDoesNotLoseAPixelToRounding() {
        assertEquals(1600, ScreenshotJpeg.targetSize(1080, 2249).second)
        assertEquals(1600, ScreenshotJpeg.targetSize(2249, 1080).first)
    }

    @Test
    fun decodeOnlySamplesWhenEnoughPixelsRemain() {
        assertEquals(1, ScreenshotJpeg.sampleSize(3199, 1800))
        assertEquals(2, ScreenshotJpeg.sampleSize(3200, 1800))
        assertEquals(4, ScreenshotJpeg.sampleSize(1800, 7000))
    }

    @Test
    fun smallImagesStayOriginalAndThinImagesKeepOnePixel() {
        assertEquals(800 to 1200, ScreenshotJpeg.targetSize(800, 1200))
        assertEquals(1600 to 1600, ScreenshotJpeg.targetSize(1600, 1600))
        assertEquals(1 to 1600, ScreenshotJpeg.targetSize(1, 4000))
    }
}
