package com.zoka.zkapriv.network.quantic

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Locale

class QuanticAmountTest {
    @Test fun decimalCommaIsNeverTurnedIntoTenTimesThePayment() {
        assertEquals(1_500_000L, QuanticWallet.parseZka("1,5"))
        assertEquals(1_500_000L, QuanticWallet.parseZka("1.5"))
        assertEquals(1L, QuanticWallet.parseZka("0,000001"))
        assertEquals(500_000L, QuanticWallet.parseZka(",5"))
        assertEquals(500_000L, QuanticWallet.parseZka(".5"))
        assertEquals(1_000_000L, QuanticWallet.parseZka("1,"))
        assertEquals(1_000_000L, QuanticWallet.parseZka("1."))
        assertEquals(123_000L, QuanticWallet.parseZka("0,123"))
        assertEquals(123_000L, QuanticWallet.parseZka("0.123"))
        assertEquals(500_000L, QuanticWallet.parseZka("00,500"))
        assertNull(QuanticWallet.parseZka("1.234,56"))
        assertNull(QuanticWallet.parseZka("1,234.56"))
        assertNull(QuanticWallet.parseZka("0.0000001"))
        assertNull(QuanticWallet.parseZka("-1"))
    }

    @Test fun ambiguousThousandsSeparatorsAreRefusedWithBothForms() {
        val commaZeroes = QuanticWallet.parseZkaResult("1,000").exceptionOrNull()?.message
        assertEquals(
            "Write it without a thousands separator: 1000. If you meant decimals, write 1",
            commaZeroes,
        )
        val dotZeroes = QuanticWallet.parseZkaResult("1.000").exceptionOrNull()?.message
        assertEquals(
            "Write it without a thousands separator: 1000. If you meant decimals, write 1",
            dotZeroes,
        )
        val commaFraction = QuanticWallet.parseZkaResult("1,234").exceptionOrNull()?.message
        assertEquals(
            "Write it without a thousands separator: 1234. If you meant decimals, write 1,2340",
            commaFraction,
        )
        val dotTrailing = QuanticWallet.parseZkaResult("1.200").exceptionOrNull()?.message
        assertEquals(
            "Write it without a thousands separator: 1200. If you meant decimals, write 1.2",
            dotTrailing,
        )
        assertTrue(QuanticWallet.parseZkaResult("01,000").isFailure)
        assertEquals(1_000_000_000L, QuanticWallet.parseZka("1000"))
        assertEquals(1_000_000L, QuanticWallet.parseZka("1,0000"))
        assertEquals(1_234_000L, QuanticWallet.parseZka("1.2340"))
    }

    @Test fun spacesMultipleSeparatorsAndBoundsAreRefusedClearly() {
        for (bad in listOf("1 000", "1 5", "1\t000", "1\u00a0000", "1\u202f000")) {
            assertEquals(
                "Write the amount without spaces or thousands separators",
                QuanticWallet.parseZkaResult(bad).exceptionOrNull()?.message,
            )
        }
        for (bad in listOf("1.000,5", "1,000.5", "1.2.3", "1,,5")) {
            assertEquals(
                "Use one decimal point or comma, and no thousands separators",
                QuanticWallet.parseZkaResult(bad).exceptionOrNull()?.message,
            )
        }
        assertEquals("Enter an amount", QuanticWallet.parseZkaResult("   ").exceptionOrNull()?.message)
        assertEquals("That is not an amount", QuanticWallet.parseZkaResult(".").exceptionOrNull()?.message)
        assertEquals("That is not an amount", QuanticWallet.parseZkaResult(",").exceptionOrNull()?.message)
        assertEquals("That is not an amount", QuanticWallet.parseZkaResult("1a").exceptionOrNull()?.message)
        assertEquals("ZKA has 6 decimals at most", QuanticWallet.parseZkaResult("0.0000001", "ZKA").exceptionOrNull()?.message)
        assertEquals("ZOKA has 6 decimals at most", QuanticWallet.parseZkaResult("0.0000001", "ZOKA").exceptionOrNull()?.message)
        assertEquals("The amount must be more than zero", QuanticWallet.parseZkaResult("0").exceptionOrNull()?.message)
        assertEquals("The amount must be more than zero", QuanticWallet.parseZkaResult("0,000").exceptionOrNull()?.message)
        assertEquals(QuanticWallet.MAX_SUPPLY_ATOMS, QuanticWallet.parseZka("23000000"))
        assertEquals(
            "That is more ZKA than will ever exist",
            QuanticWallet.parseZkaResult("23000000.000001", "ZKA").exceptionOrNull()?.message,
        )
        assertEquals(
            "That is more ZOKA than will ever exist",
            QuanticWallet.parseZkaResult("999999999999999999999999999", "ZOKA").exceptionOrNull()?.message,
        )
    }

    @Test fun linkAndMaxAmountsAvoidTheAmbiguousThreeDecimalShape() {
        assertEquals("1.2340", QuanticWallet.atomsToInput(1_234_000L))
        assertEquals(1_234_000L, QuanticWallet.parseZka(QuanticWallet.atomsToInput(1_234_000L)))
        assertEquals("1234.5", QuanticWallet.atomsToInput(1_234_500_000L))
        assertEquals("0.123", QuanticWallet.atomsToInput(123_000L))
        assertEquals("1.2340", QuanticWallet.linkAmountToInput("1.234"))
        assertEquals("1.2", QuanticWallet.linkAmountToInput("1.200"))
        assertEquals("0", QuanticWallet.linkAmountToInput("0"))
        assertEquals("1,234", QuanticWallet.linkAmountToInput("1,234"))
        assertEquals("abc", QuanticWallet.linkAmountToInput("abc"))
    }

    @Test fun maxAmountRoundTripsOnASpanishPhone() {
        val previous = Locale.getDefault()
        try {
            Locale.setDefault(Locale("es", "AR"))
            val atoms = 1_234_567_890L
            val shown = QuanticWallet.formatZka(atoms)
            assertEquals("1,234.567890", shown)
            assertEquals(atoms, QuanticWallet.parseZka(QuanticWallet.atomsToInput(atoms)))
        } finally { Locale.setDefault(previous) }
    }
}
