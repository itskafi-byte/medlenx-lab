package com.medlenx.lab.data.repo

import org.junit.Assert.assertEquals
import org.junit.Test

class MedicineNameSanitizerTest {
    @Test fun stripsOnlySeparateDosagePrefixes() {
        assertEquals("Diamicron MR", MedicineNameSanitizer.cleanBrand("Fab Diamicron MR"))
        assertEquals("Cipricin", MedicineNameSanitizer.cleanBrand(" TAB. Cipricin "))
        assertEquals("Napa", MedicineNameSanitizer.cleanBrand("Rx Cap. Napa"))
        assertEquals("Fab", MedicineNameSanitizer.cleanBrand("Fab"))
        assertEquals("Fabulous", MedicineNameSanitizer.cleanBrand("Fabulous"))
        assertEquals("Capsolin", MedicineNameSanitizer.cleanBrand("Capsolin"))
    }
}
