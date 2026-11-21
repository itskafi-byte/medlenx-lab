package com.medlenx.lab.data.model

import org.junit.Assert.assertEquals
import org.junit.Test

class UserRoleTest {
    @Test fun parsesCanonicalAndLegacyOfficerLabels() {
        for (label in listOf("MPO", "MR", "Medical Representative", "Officer", " mpo ")) {
            assertEquals(UserRole.MPO, UserRole.fromCode(label))
        }
    }

    @Test fun parsesCanonicalAndLegacySupervisorLabels() {
        for (label in listOf("AM_ASM", "AM", "ASM", "Area Manager", "Area Sales Manager", "RSM", "Manager", " asm ")) {
            assertEquals(UserRole.AM_ASM, UserRole.fromCode(label))
        }
    }

    @Test fun unknownOrMissingRoleIsOnlyALocalMpoDefault() {
        assertEquals(UserRole.MPO, UserRole.fromCode(null))
        assertEquals(UserRole.MPO, UserRole.fromCode("unexpected"))
        assertEquals("AM / ASM", UserRole.AM_ASM.shortLabel)
    }
}
