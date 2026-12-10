package com.zoka.zkapriv.network.quantic

import com.zoka.zkapriv.network.quantic.QuanticWallet.Companion.REPUBLISH_MILLIS
import com.zoka.zkapriv.network.quantic.QuanticWallet.Companion.republishDue
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Una billetera abierta vuelve a anotar sus direcciones a la semana (10/12). */
class RepublishTest {
    @Test fun aNewAddressIsNotedAtOnce() {
        assertTrue(republishDue(published = false, publishedAt = 0, now = 1_000))
    }

    @Test fun aNotedAddressWaitsAWeek() {
        val noted = 1_000_000L
        assertFalse(republishDue(published = true, publishedAt = noted, now = noted + REPUBLISH_MILLIS - 1))
        assertTrue(republishDue(published = true, publishedAt = noted, now = noted + REPUBLISH_MILLIS))
    }

    @Test fun anAddressNotedBeforeTheTimeWasKeptIsNotedOnceMore() {
        assertTrue(republishDue(published = true, publishedAt = 0, now = System.currentTimeMillis()))
    }

    @Test fun anAddressIsDueUntilItIsNoted() {
        assertTrue(WalletAddress(0, "short", "full", published = false).due)
        assertFalse(WalletAddress(0, "short", "full", published = true).due)
    }
}
