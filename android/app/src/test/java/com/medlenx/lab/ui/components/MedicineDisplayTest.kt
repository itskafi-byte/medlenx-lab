package com.medlenx.lab.ui.components

import org.junit.Assert.assertEquals
import org.junit.Test

class MedicineDisplayTest {
    @Test fun decodesKnownEntitiesWithoutChangingUnrelatedText() {
        assertEquals("Vitamin B1, B6 & B12", displayMedicineText("Vitamin B1, B6 &amp; B12"))
        assertEquals("\"A' <B> C D", displayMedicineText("&quot;A&#39; &lt;B&gt;&nbsp;C&#160;D"))
        assertEquals("Unknown &madeup; &", displayMedicineText("Unknown &madeup; &"))
        assertEquals("&amp;", displayMedicineText("&amp;amp;"))
    }
}
