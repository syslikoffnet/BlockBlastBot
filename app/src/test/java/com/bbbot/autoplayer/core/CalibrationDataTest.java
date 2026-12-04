package com.bbbot.autoplayer.core;

import static org.junit.Assert.assertEquals;

import com.bbbot.autoplayer.util.CalibrationData;

import org.junit.Test;

public class CalibrationDataTest {
    @Test
    public void preservesFourCornersAndScalesEveryGestureCoordinate() {
        CalibrationData calibration = new CalibrationData();
        calibration.screenW = 1000;
        calibration.screenH = 2000;
        calibration.setBoardCorners(100, 200, 900, 210, 120, 1000, 880, 1010);
        calibration.piece1X = 200;
        calibration.piece2X = 500;
        calibration.piece3X = 800;
        calibration.piecesY = 1400;
        calibration.dragOffsetX = 20;
        calibration.dragOffsetY = -240;

        calibration.scaleToScreen(500, 1000);
        BoardGeometry geometry = calibration.toBoardGeometry();
        assertEquals(50f, geometry.topLeftX, 0.001f);
        assertEquals(100f, geometry.topLeftY, 0.001f);
        assertEquals(440f, geometry.bottomRightX, 0.001f);
        assertEquals(505f, geometry.bottomRightY, 0.001f);
        assertEquals(250, calibration.piece2X);
        assertEquals(700, calibration.piecesY);
        assertEquals(10, calibration.dragOffsetX);
        assertEquals(-120, calibration.dragOffsetY);
    }

    @Test
    public void copyIsIndependentAndKeepsSafetyMetadata() {
        CalibrationData original = new CalibrationData();
        original.setBoardCorners(10, 20, 810, 20, 10, 820, 810, 820);
        original.piece2X = 412;
        original.validationConfidence = 0.91f;
        original.calibratedAt = 123456L;
        CalibrationData copy = original.copy();
        copy.piece2X = 500;
        copy.boardTopLeftX = 99;
        assertEquals(412, original.piece2X);
        assertEquals(10f, original.boardTopLeftX, 0.001f);
        assertEquals(0.91f, copy.validationConfidence, 0.001f);
        assertEquals(123456L, copy.calibratedAt);
    }

    @Test
    public void rowAwareCellCentreUsesPerspective() {
        CalibrationData calibration = new CalibrationData();
        calibration.setBoardCorners(0, 0, 800, 0, 80, 800, 880, 800);
        assertEquals(425, calibration.getCellCenterX(7, 3));
        assertEquals(750, calibration.getCellCenterY(7, 3));
        assertEquals(355, calibration.getCellCenterX(0, 3));
    }
}
