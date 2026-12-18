package com.example.juke.report

import org.junit.Assert.assertEquals
import org.junit.Test

class ReportImageTest {
    @Test fun smallImagesAreLeftAlone() = assertEquals(800 to 600, ReportImage.scaledSize(800, 600))

    @Test fun theLongerSideIsScaledToTheLimitKeepingTheRatio() {
        assertEquals(1280 to 640, ReportImage.scaledSize(2560, 1280))
        assertEquals(720 to 1280, ReportImage.scaledSize(1080, 1920))
    }

    @Test fun decodeFactorKeepsAtLeastTheTargetSize() {
        assertEquals(1, ReportImage.sampleSize(1920, 1080))
        assertEquals(2, ReportImage.sampleSize(4000, 3000))
        assertEquals(4, ReportImage.sampleSize(8000, 6000))
    }
}
