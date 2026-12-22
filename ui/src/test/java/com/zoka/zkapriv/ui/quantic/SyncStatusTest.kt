package com.zoka.zkapriv.ui.quantic

import com.zoka.zkapriv.network.quantic.QuanticState
import org.junit.Assert.assertEquals
import org.junit.Test

class SyncStatusTest {
    @Test
    fun a_first_read_says_syncing_from_its_first_step() {
        val opening = QuanticState(loaded = true, syncing = true)
        assertEquals(SyncPhase.Connecting, syncPhase(opening))
        val firstStep = opening.copy(height = 1_000, tip = 24_450)
        assertEquals(SyncPhase.Syncing, syncPhase(firstStep))
        assertEquals("4%", syncPercent(firstStep, firstStep.progress))
    }

    @Test
    fun an_app_that_opens_in_sync_connects_before_it_says_so() {
        // El estado guardado dice «al día», pero en esta sesión todavía no se leyó nada.
        val saved = QuanticState(loaded = true, height = 24_000, tip = 24_000, inSync = true, syncing = true)
        assertEquals(SyncPhase.Connecting, syncPhase(saved))
    }

    @Test
    fun a_wallet_at_the_tip_is_connected_and_a_failure_is_out_of_date() {
        val done = QuanticState(loaded = true, height = 24_450, tip = 24_450, inSync = true, lastSyncMillis = 1)
        assertEquals(SyncPhase.Connected, syncPhase(done))
        assertEquals("100%", syncPercent(done, 1f))
        assertEquals(SyncPhase.OutOfDate, syncPhase(done.copy(error = "offline")))
    }

    @Test
    fun the_home_line_shows_only_while_the_wallet_is_behind_or_new() {
        // Recién creada: 0 de 0, el motor la da por al día, pero la app todavía no conoce la punta.
        val created = QuanticState(loaded = true, inSync = true, syncing = true)
        assertEquals(true, homeSyncVisible(created))
        assertEquals(true, homeSyncVisible(created.copy(syncing = false, error = "offline")))
        assertEquals(true, homeSyncVisible(created.copy(height = 1_000, tip = 24_450, inSync = false)))
        // Abre al día y lee de nuevo: el inicio queda como siempre.
        val saved = QuanticState(loaded = true, height = 24_000, tip = 24_000, inSync = true, syncing = true)
        assertEquals(false, homeSyncVisible(saved))
        assertEquals(false, homeSyncVisible(saved.copy(syncing = false, lastSyncMillis = 1)))
        assertEquals(false, homeSyncVisible(QuanticState()))
    }

    @Test
    fun the_percent_never_says_100_before_the_engine_does() {
        val almost = QuanticState(loaded = true, height = 24_449, tip = 24_450, syncing = true)
        assertEquals("99%", syncPercent(almost, almost.progress))
        assertEquals("—", syncPercent(QuanticState(), 0f))
    }
}
