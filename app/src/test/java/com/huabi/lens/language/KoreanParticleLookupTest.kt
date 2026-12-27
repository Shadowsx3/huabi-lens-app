package com.huabi.lens.language

import org.junit.Assert.assertTrue
import org.junit.Test

class KoreanParticleLookupTest {

    @Test
    fun objectParticleSurfaceHasBaseNounCandidate() {
        val candidates = KoreanMorphology.lookupCandidates("아르바이트를")
        assertTrue("Expected 아르바이트 in $candidates", "아르바이트" in candidates)
    }
}
