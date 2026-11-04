package io.github.tpinchasi.perfectspouse

import org.junit.Assert.assertEquals
import org.junit.Test

class NpuTest {
    @Test
    fun onlyOnTheChipsItsBuiltFor() {
        assertEquals(Npu.State.ON, Npu.decide(true, "SM8750", refused = false, failed = false))  // 8 Elite (S25)
        assertEquals(Npu.State.ON, Npu.decide(true, "SM8650", refused = false, failed = false))  // 8 Gen 3 (S24 Ultra)
        assertEquals(Npu.State.UNSUPPORTED, Npu.decide(true, "SM8550", refused = false, failed = false))  // 8 Gen 2: not yet
        assertEquals(Npu.State.UNSUPPORTED, Npu.decide(true, null, refused = false, failed = false))  // Exynos, Tensor…
    }

    @Test
    fun theSettingFirstThenWhyNot() {
        assertEquals(Npu.State.OFF, Npu.decide(false, "SM8750", refused = true, failed = true))
        assertEquals(Npu.State.REFUSED, Npu.decide(true, "SM8750", refused = true, failed = true))
        assertEquals(Npu.State.FAILED, Npu.decide(true, "SM8750", refused = false, failed = true))
    }

    @Test
    fun aGenerationForEachChip() {
        // As the NPU-side libraries are built (android/npu/build-kit.sh ARCHS).
        assertEquals(setOf("v75", "v79", "v81"), Npu.CHIPS.values.toSet())
    }
}
