/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.core.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class FtsQueryTest {
    @Test
    fun wordsBecomePrefixTerms() {
        assertEquals("pacific* cre*", FtsQuery.from("Pacific cre"))
    }

    @Test
    fun punctuationAndQuotesAreStripped() {
        assertEquals("charlie* s* bunion*", FtsQuery.from("  \"Charlie's\"  Bunion!! "))
        assertEquals("john* muir*", FtsQuery.from("john-muir*"))
    }

    @Test
    fun operatorsAreNeutralised() {
        assertEquals("long* or* trail* not* near*", FtsQuery.from("Long OR trail NOT NEAR"))
    }

    @Test
    fun blankOrSymbolOnlyInputReturnsNull() {
        assertNull(FtsQuery.from(""))
        assertNull(FtsQuery.from("   "))
        assertNull(FtsQuery.from("*()\"-:^"))
    }

    @Test
    fun nonAsciiLettersAreKept() {
        assertEquals("cañon* café*", FtsQuery.from("Cañon Café"))
    }

    @Test
    fun termCountIsCapped() {
        assertEquals(8, FtsQuery.from("a b c d e f g h i j k")!!.split(" ").size)
    }
}
