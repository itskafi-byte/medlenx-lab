package com.medlenx.lab.data.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ServerRolePolicyTest {
    @Test fun missingRoleFailsClosed() {
        assertNull(ServerRolePolicy.parseActiveRole(true, null))
        assertEquals(UserRole.MPO, ServerRolePolicy.parseActiveRole(true, "MPO"))
    }

    @Test fun explicitServerSupervisorRoleIsRequired() {
        assertEquals(UserRole.AM_ASM, ServerRolePolicy.parseActiveRole(true, "AM_ASM"))
        for (raw in listOf("RSM", "AM", "asm", "", "UNKNOWN")) {
            assertNull(ServerRolePolicy.parseActiveRole(true, raw))
        }
        assertNull(ServerRolePolicy.parseActiveRole(false, "AM_ASM"))
        assertNull(ServerRolePolicy.parseActiveRole(null, "MPO"))
    }
}
