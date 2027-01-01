package io.github.intelati26.simplemodelview

import org.junit.Test
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame

class HeldFrameTest {
    @Test fun aFrameIsOnlyGivenToTheProductItWasReadFor() {
        val held = HeldFrame()
        assertNull(held.of("pbl_cref"))
        val stack = FloatArray(8 * 6)
        held.put("wind_stack", stack)
        assertSame(stack, held.of("wind_stack"))
        assertNull(held.of("pbl_cref"))            // (picked, its own frame still loading)
        assertNull(held.of(null))
        val mask = FloatArray(6)
        held.put("pbl_cref", mask)
        assertSame(mask, held.of("pbl_cref"))
        assertNull(held.of("wind_stack"))
    }
}
