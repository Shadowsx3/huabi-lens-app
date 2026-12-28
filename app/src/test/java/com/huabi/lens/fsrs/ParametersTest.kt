package com.huabi.lens.fsrs

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/**
 * FSRS-7 parameter vector tests: exact default weights from
 * srs-benchmark `models/fsrs_v7.py` / fsrs-rs `DEFAULT_PARAMETERS`, bounds from
 * fsrs-rs `parameter_clipper_v7.rs`, and ts-fsrs `FSRS7ParameterBounds`.
 */
class ParametersTest {

    private val publishedDefaults = listOf(
        0.1104, 2.2395, 3.9221, 11.7841,
        6.1686, 0.6457, 3.6807,
        1.9795, 0.0, 1.3826, 0.7024, 0.5999, 0.8146, 0.6398, 1.0,
        1.3207, 0.6707, 3.8668, 0.4416, 0.0934, 1.8631, 0.6162, 1.0869,
        0.1567, 0.0801, 0.2421, 0.9464, 0.1433, 0.7145,
        0.0, 0.5667, 0.3734, 0.5333, 0.3048,
    )

    private fun assertThrowsIllegalArgument(block: () -> Unit) {
        try {
            block()
            fail("Expected IllegalArgumentException")
        } catch (expected: IllegalArgumentException) {
            assertTrue(expected.message?.isNotBlank() == true)
        }
    }

    @Test
    fun defaultParametersHave34WeightsAndExactPublishedValues() {
        assertEquals(34, Parameters.SIZE)
        assertEquals(34, Parameters.DEFAULT_WEIGHTS.size)
        assertEquals(publishedDefaults, Parameters.DEFAULT_WEIGHTS)
        assertEquals(publishedDefaults, Parameters.DEFAULT.weights)
        assertEquals(publishedDefaults, Parameters.DEFAULT.toDoubleArray().toList())
        assertEquals(Parameters.DEFAULT, Parameters.of(Parameters.DEFAULT_WEIGHTS))
        assertTrue(Parameters.isValid(Parameters.DEFAULT_WEIGHTS))
        Parameters.validate(Parameters.DEFAULT_WEIGHTS) // must not throw
    }

    @Test
    fun defaultWeightsSatisfyAllFsrs7Bounds() {
        val w = Parameters.DEFAULT_WEIGHTS
        // Index 0 has the tightened INIT_S_MAX / 2 bound; indices 1..3 are monotonic up to 100.
        assertTrue(w[0] in 0.0001..50.0)
        assertTrue(w[0] <= w[1] && w[1] <= w[2] && w[2] <= w[3])
        assertTrue(w[3] <= 100.0)
        // w26 >= max(w25, 0.5)
        assertTrue(w[26] >= maxOf(w[25], 0.5))
        assertTrue(w[25] in 0.2..0.85)
        assertTrue(w[26] in 0.5..0.99)
        // Spot-check key semantic weights used by the documented formulas.
        assertEquals(0.1104, w[0], 0.0)
        assertEquals(0.0, w[8], 0.0) // slow-block lapse S exponent
        assertEquals(1.0, w[14], 0.0) // slow-block Easy bonus
        assertEquals(0.1567, w[23], 0.0) // fast decay base
        assertEquals(0.0801, w[24], 0.0) // slow decay
        assertEquals(0.0, w[29], 0.0) // fast weight S power
        assertEquals(0.3048, w[33], 0.0)
        // Clip is idempotent on the defaults.
        assertEquals(Parameters.DEFAULT_WEIGHTS, Parameters.clip(Parameters.DEFAULT_WEIGHTS))
        assertEquals(Parameters.DEFAULT_WEIGHTS, Parameters.of(Parameters.DEFAULT_WEIGHTS, clip = true).weights)
    }

    @Test
    fun customInBoundsWeightsAreAccepted() {
        val custom = Parameters.DEFAULT_WEIGHTS.toMutableList()
        custom[2] = 5.0 // Good initial stability
        custom[27] = 0.2 // base weight 1
        custom[23] = 0.2
        val parameters = Parameters.of(custom)
        assertEquals(custom, parameters.weights)
        assertEquals(5.0, parameters[2], 0.0)
        assertEquals(34, parameters.size)
        assertNotEquals(Parameters.DEFAULT, parameters)
        assertTrue(Parameters.isValid(custom))
        Parameters.validate(custom)
    }

    @Test
    fun wrongLengthIsRejected() {
        for (size in listOf(0, 1, 17, 19, 21, 33, 35)) {
            assertThrowsIllegalArgument { Parameters.of(List(size) { 1.0 }) }
            assertThrowsIllegalArgument { Parameters.clip(List(size) { 1.0 }) }
            assertFalse(Parameters.isValid(List(size) { 1.0 }))
        }
    }

    @Test
    fun nonFiniteWeightsAreRejected() {
        for (bad in listOf(Double.NaN, Double.POSITIVE_INFINITY, Double.NEGATIVE_INFINITY)) {
            val custom = Parameters.DEFAULT_WEIGHTS.toMutableList()
            custom[0] = bad
            assertThrowsIllegalArgument { Parameters.of(custom) }
            assertThrowsIllegalArgument { Parameters.of(custom, clip = true) }
            assertThrowsIllegalArgument { Parameters.clip(custom) }
            assertFalse(Parameters.isValid(custom))
        }
    }

    @Test
    fun outOfBoundsWeightsAreRejectedWithoutClipping() {
        data class Case(val index: Int, val value: Double)
        val cases = listOf(
            Case(0, 0.0), Case(0, 50.0001),
            Case(4, 0.5), Case(4, 10.5),
            Case(5, 0.0001), Case(6, 4.1),
            Case(7, -0.1), Case(8, 1.3), Case(9, 0.2), Case(10, 0.0),
            Case(11, 0.05), Case(12, 3.6), Case(13, -0.01), Case(14, 7.1),
            Case(15, 4.1), Case(16, 2.1), Case(17, 0.4), Case(18, 1.6),
            Case(19, 0.0), Case(20, 5.1), Case(21, 1.1), Case(22, 0.9),
            Case(23, 0.3), Case(24, 0.96), Case(25, 0.19), Case(26, 1.0),
            Case(27, 0.0), Case(28, 0.05), Case(29, 0.91), Case(30, 0.09),
            Case(31, 1.01), Case(32, 0.61), Case(33, -0.01),
        )
        for (case in cases) {
            val custom = Parameters.DEFAULT_WEIGHTS.toMutableList()
            custom[case.index] = case.value
            assertThrowsIllegalArgument { Parameters.of(custom) }
            assertFalse("index ${case.index} should be invalid", Parameters.isValid(custom))
        }
        // Invalid vectors produced by reordering remain invalid but clip back into range.
        val monotonic = Parameters.DEFAULT_WEIGHTS.toMutableList()
        monotonic[1] = 0.01 // below w0 = 0.1104
        assertThrowsIllegalArgument { Parameters.of(monotonic) }
        val clipped = Parameters.of(monotonic, clip = true)
        assertEquals(clipped.weights[0], clipped.weights[1], 0.0)
        assertTrue(Parameters.isValid(clipped.weights))
    }

    @Test
    fun clipEnforcesMonotonicInitialStabilityAndCurveBase() {
        val custom = Parameters.DEFAULT_WEIGHTS.toMutableList()
        custom[0] = 3.0
        custom[1] = 0.5
        custom[2] = 0.5
        custom[3] = 1.0
        val clipped = Parameters.clip(custom)
        // w0 = 3, so w1/w2/w3 are lifted to at least 3 in order.
        assertEquals(3.0, clipped[0], 0.0)
        assertEquals(3.0, clipped[1], 0.0)
        assertEquals(3.0, clipped[2], 0.0)
        assertEquals(3.0, clipped[3], 0.0)
        assertTrue(Parameters.isValid(clipped))

        val leading = Parameters.DEFAULT_WEIGHTS.toMutableList()
        leading[0] = 4.0
        leading[1] = 10.0
        leading[2] = 5.0 // must be lifted to w1 = 10
        leading[3] = 20.0
        val clippedLeading = Parameters.clip(leading)
        assertEquals(listOf(4.0, 10.0, 10.0, 20.0), clippedLeading.subList(0, 4))

        val curve = Parameters.DEFAULT_WEIGHTS.toMutableList()
        curve[25] = 0.85
        curve[26] = 0.1 // must be lifted to max(w25, 0.5) = 0.85
        val clippedCurve = Parameters.clip(curve)
        assertEquals(0.85, clippedCurve[25], 0.0)
        assertEquals(0.85, clippedCurve[26], 0.0)
        assertTrue(Parameters.isValid(clippedCurve))

        val curveFloor = Parameters.DEFAULT_WEIGHTS.toMutableList()
        curveFloor[25] = 0.2
        curveFloor[26] = 0.1 // floor 0.5 wins over w25 = 0.2
        val clippedFloor = Parameters.clip(curveFloor)
        assertEquals(0.5, clippedFloor[26], 0.0)
        assertTrue(Parameters.isValid(clippedFloor))
    }

    @Test
    fun clipClampsEveryWeightIntoItsBoxBounds() {
        val extremeLow = Parameters.clip(List(34) { -1000.0 })
        val extremeHigh = Parameters.clip(List(34) { 1_000_000.0 })
        assertTrue(Parameters.isValid(extremeLow))
        assertTrue(Parameters.isValid(extremeHigh))
        assertEquals(0.0001, extremeLow[0], 0.0)
        assertEquals(0.0001, extremeLow[1], 0.0)
        assertEquals(1.0, extremeLow[4], 0.0)
        assertEquals(0.001, extremeLow[5], 0.0)
        assertEquals(0.1, extremeLow[6], 0.0)
        assertEquals(0.5, extremeLow[26], 0.0)
        assertEquals(1.0, extremeLow[22], 0.0)
        assertEquals(50.0, extremeHigh[0], 0.0)
        assertEquals(100.0, extremeHigh[1], 0.0)
        assertEquals(0.99, extremeHigh[26], 0.0)
        assertEquals(0.25, extremeHigh[23], 0.0)
        assertEquals(0.6, extremeHigh[33], 0.0)
        // A valid vector is unchanged by clip.
        val custom = Parameters.DEFAULT_WEIGHTS.toMutableList()
        custom[2] = 5.0
        custom[27] = 0.2
        custom[23] = 0.2
        assertEquals(custom, Parameters.clip(custom))
    }

    @Test
    fun doubleArrayFactoryProducesDefensiveCopy() {
        val array = Parameters.DEFAULT_WEIGHTS.toDoubleArray()
        val parameters = Parameters.of(array)
        array[0] = 99.0
        assertEquals(0.1104, parameters[0], 0.0)
        val copy = parameters.toDoubleArray()
        copy[0] = -1.0
        assertEquals(0.1104, parameters[0], 0.0)
        // Data-class equality is content based.
        assertEquals(Parameters.of(publishedDefaults), Parameters.of(publishedDefaults.toDoubleArray()))
    }
}
