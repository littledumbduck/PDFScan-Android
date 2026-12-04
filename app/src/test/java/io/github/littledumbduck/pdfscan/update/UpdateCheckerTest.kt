package io.github.littledumbduck.pdfscan.update

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class UpdateCheckerTest {
    @Test
    fun newerVersionsAreDetected() {
        assertTrue(UpdateChecker.isNewer("0.4.0", "0.3.0"))
        assertTrue(UpdateChecker.isNewer("v0.10.0", "0.9.9"))
        assertTrue(UpdateChecker.isNewer("1.0", "0.99.99"))
        assertTrue(UpdateChecker.isNewer("0.3.1", "0.3"))
    }

    @Test
    fun sameOrOlderVersionsAreNotNewer() {
        assertFalse(UpdateChecker.isNewer("v0.3.0", "0.3.0"))
        assertFalse(UpdateChecker.isNewer("0.3", "0.3.0"))
        assertFalse(UpdateChecker.isNewer("0.2.9", "0.3.0"))
        assertFalse(UpdateChecker.isNewer("0.4.0-beta", "0.4.0"))
    }
}
