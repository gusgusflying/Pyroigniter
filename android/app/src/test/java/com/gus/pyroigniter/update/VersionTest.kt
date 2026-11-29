package com.gus.pyroigniter.update

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VersionTest {
    @Test fun compares() {
        assertTrue(AppUpdater.newer("3.9", "3.8"))
        assertTrue(AppUpdater.newer("3.10", "3.9"))
        assertTrue(AppUpdater.newer("3.8.1", "3.8"))
        assertFalse(AppUpdater.newer("3.8", "3.8"))
        assertFalse(AppUpdater.newer("3.7", "3.8"))
    }
}
