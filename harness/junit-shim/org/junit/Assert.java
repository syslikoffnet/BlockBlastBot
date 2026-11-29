package org.junit;

import java.util.Arrays;
import java.util.Objects;

public class Assert {
    public static void fail() { fail(null); }

    public static void fail(String message) {
        throw new AssertionError(message == null ? "failed" : message);
    }

    public static void assertTrue(boolean condition) { assertTrue(null, condition); }

    public static void assertTrue(String message, boolean condition) {
        if (!condition) fail(message == null ? "expected true" : message);
    }

    public static void assertFalse(boolean condition) { assertFalse(null, condition); }

    public static void assertFalse(String message, boolean condition) {
        if (condition) fail(message == null ? "expected false" : message);
    }

    public static void assertEquals(Object expected, Object actual) { assertEquals(null, expected, actual); }

    public static void assertEquals(String message, Object expected, Object actual) {
        if (!Objects.equals(expected, actual)) {
            fail((message == null ? "" : message + " ")
                    + "expected:<" + expected + "> but was:<" + actual + ">");
        }
    }

    public static void assertEquals(long expected, long actual) { assertEquals(null, expected, actual); }

    public static void assertEquals(String message, long expected, long actual) {
        if (expected != actual) {
            fail((message == null ? "" : message + " ")
                    + "expected:<" + expected + "> but was:<" + actual + ">");
        }
    }

    public static void assertEquals(float expected, float actual, float delta) {
        assertEquals(null, expected, actual, delta);
    }

    public static void assertEquals(String message, float expected, float actual, float delta) {
        if (Float.isNaN(expected) ? !Float.isNaN(actual) : Math.abs(expected - actual) > delta) {
            fail((message == null ? "" : message + " ")
                    + "expected:<" + expected + "> but was:<" + actual + ">");
        }
    }

    public static void assertEquals(double expected, double actual, double delta) {
        assertEquals(null, expected, actual, delta);
    }

    public static void assertEquals(String message, double expected, double actual, double delta) {
        if (Double.isNaN(expected) ? !Double.isNaN(actual) : Math.abs(expected - actual) > delta) {
            fail((message == null ? "" : message + " ")
                    + "expected:<" + expected + "> but was:<" + actual + ">");
        }
    }

    public static void assertNotNull(Object object) { assertNotNull(null, object); }

    public static void assertNotNull(String message, Object object) {
        if (object == null) fail(message == null ? "expected not null" : message);
    }

    public static void assertNull(Object object) {
        if (object != null) fail("expected null but was:<" + object + ">");
    }

    public static void assertArrayEquals(int[] expected, int[] actual) { assertArrayEquals(null, expected, actual); }

    public static void assertArrayEquals(String message, int[] expected, int[] actual) {
        if (!Arrays.equals(expected, actual)) {
            fail((message == null ? "" : message + " ")
                    + "expected:<" + Arrays.toString(expected)
                    + "> but was:<" + Arrays.toString(actual) + ">");
        }
    }

    public static void assertArrayEquals(Object[] expected, Object[] actual) {
        if (!Arrays.equals(expected, actual)) {
            fail("expected:<" + Arrays.toString(expected)
                    + "> but was:<" + Arrays.toString(actual) + ">");
        }
    }

    public static void assertArrayEquals(String message, Object[] expected, Object[] actual) {
        if (!Arrays.equals(expected, actual)) {
            fail((message == null ? "" : message + " ")
                    + "expected:<" + Arrays.toString(expected)
                    + "> but was:<" + Arrays.toString(actual) + ">");
        }
    }
}
