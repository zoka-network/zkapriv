package com.zoka.zkapriv.network.quantic

import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit

/** Qué páginas de `/scan2` pide cada paso de la lectura por HTTPS. */
internal object ScanPlan {
    /** Bloques por página de `/scan2`. */
    const val PAGE_BLOCKS = 100

    /** Páginas por llamada al motor, lejos de la punta. */
    const val PAGES_PER_CALL = 10

    /**
     * Desde dónde empieza cada página del paso que arranca en [next]: hasta
     * [PAGES_PER_CALL] lejos de la punta, una sola cerca (o ya en ella: esa
     * página trae la punta nueva).
     */
    fun starts(next: Int, tip: Int): List<Int> {
        val ahead = (tip - next) / PAGE_BLOCKS + 1
        return (0 until ahead.coerceIn(1, PAGES_PER_CALL)).map { next + it * PAGE_BLOCKS }
    }

    /**
     * El paso que sigue a [starts] si el motor se queda con todas sus páginas,
     * o null si ese paso ya llega a la punta y no hay nada que adelantar.
     */
    fun following(starts: List<Int>, tip: Int): List<Int>? {
        val after = starts.last() + PAGE_BLOCKS
        return if (after <= tip) starts(after, tip) else null
    }
}

/**
 * Baja las páginas de [starts] de a [parallel] a la vez y las devuelve en el
 * mismo orden. Si una falla, se cancelan las demás y sale el error.
 */
internal suspend fun <T> fetchInOrder(starts: List<Int>, parallel: Int, fetch: suspend (Int) -> T): List<T> =
    coroutineScope {
        val gate = Semaphore(parallel)
        starts.map { from -> async { gate.withPermit { fetch(from) } } }.awaitAll()
    }
