package com.auralis.app

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class UpdateVersionCompareTest {
    @Test fun newerMinor() = assertTrue(UpdateManager.isNewer("v13.5", "13.4"))
    @Test fun numericNotLexical() = assertTrue(UpdateManager.isNewer("13.10", "13.9"))
    @Test fun patchLevel() = assertTrue(UpdateManager.isNewer("13.4.1", "13.4"))
    @Test fun sameVersion() = assertFalse(UpdateManager.isNewer("v13.4", "13.4"))
    @Test fun olderVersion() = assertFalse(UpdateManager.isNewer("13.3", "13.4"))
    @Test fun suffixIgnored() = assertFalse(UpdateManager.isNewer("13.4-beta", "13.4"))
    @Test fun garbageTag() = assertFalse(UpdateManager.isNewer("nightly", "13.4"))
}
