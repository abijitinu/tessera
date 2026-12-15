// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.abijitinu.tessera

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class UpdaterTest {
    @Test
    fun `compares versions by number, not text`() {
        assertTrue(Updater.isNewer("1.3.0", "1.2.1"))
        assertTrue(Updater.isNewer("1.10.0", "1.9.9"))
        assertTrue(Updater.isNewer("2.0", "1.9.9"))
        assertTrue(Updater.isNewer("1.2.1", "1.2"))
        assertFalse(Updater.isNewer("1.2.1", "1.2.1"))
        assertFalse(Updater.isNewer("1.2.0", "1.2.1"))
        assertFalse(Updater.isNewer("1.2", "1.2.0"))
    }
}
