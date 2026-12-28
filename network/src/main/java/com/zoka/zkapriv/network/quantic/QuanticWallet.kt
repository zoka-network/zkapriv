package com.zoka.zkapriv.network.quantic

import android.content.Context
import android.util.Log
import com.zoka.zkapriv.network.nativebridge.ZokaNativeNetwork
import com.zoka.zkapriv.network.nativebridge.ZokaStark
import com.zoka.zkapriv.security.vault.QuanticVault
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton

/** Un movimiento del historial, como lo muestra la app. */
data class QuanticMovement(
    val txid: String,
    val height: Int,
    val timestamp: Long,
    /** `mined`, `received` o `sent`. */
    val kind: String,
    val amountAtoms: Long,
    val feeAtoms: Long,
    val memo: String,
    val confirmations: Int,
)

/**
 * Una dirección de la billetera: la principal (`index` 0) o una de las otras
 * (1 a 7). `published` dice si una semilla ya aceptó su forma corta; `due`,
 * si toca anotarla (otra vez): nunca se anotó, o pasó una semana.
 */
data class WalletAddress(
    val index: Int,
    val short: String,
    val full: String,
    val published: Boolean,
    val due: Boolean = !published,
)

data class QuanticState(
    /** Hay billetera guardada y se leyó su estado al menos una vez. */
    val loaded: Boolean = false,
    val height: Int = 0,
    val tip: Int = 0,
    val inSync: Boolean = false,
    val spendableAtoms: Long = 0,
    val immatureAtoms: Long = 0,
    val reservedAtoms: Long = 0,
    val maxSendableAtoms: Long = 0,
    val maxSendableAllAtoms: Long = 0,
    val maxSendableAllTxs: Int = 0,
    val maxSendableAllFeeAtoms: Long = 0,
    val spendableNotes: Int = 0,
    val pendingTxid: String? = null,
    val history: List<QuanticMovement> = emptyList(),
    val syncing: Boolean = false,
    /** Cómo se leyó la última vez: `https`, `p2p` o `tor`. */
    val source: String? = null,
    val lastSyncMillis: Long = 0,
    val verifiedHeight: Int = 0,
    val peers: Int = 0,
    val torEnabled: Boolean = false,
    val addressPublished: Boolean = false,
    val error: String? = null,
    /**
     * Hashrate estimado de la red, de `api.zokascan.cc/status` (la misma API de
     * las páginas). 0 si no se sabe: en el Modo Tor no se le pregunta.
     */
    val hashrateHps: Long = 0,
    /** Solo presentación, del mismo /status; null si no se conoce (también con Tor). */
    val difficultyBits: Int? = null,
) {
    val balanceAtoms: Long get() = spendableAtoms + immatureAtoms + reservedAtoms
    /** Avance de la lectura de la cadena, de 0 a 1. */
    val progress: Float get() = if (tip <= 0) 0f else (height.toFloat() / tip).coerceIn(0f, 1f)
}

/**
 * La billetera de Zoka Quantic Testnet v2 del teléfono, sobre [ZokaStark].
 *
 * Lee la cadena por páginas: sin Tor, primero por HTTPS (API del explorador,
 * luego la web) y, si no hay respuesta, por P2P
 * a una semilla; con el Modo Tor, solo por P2P a las semillas .onion, a
 * través del Arti del teléfono. Si Tor no arranca, no se conecta de otra
 * forma. La prueba de cada pago se hace en el teléfono.
 */
@Singleton
class QuanticWallet @Inject constructor(
    @ApplicationContext private val context: Context,
    private val vault: QuanticVault,
) {
    private val _state = MutableStateFlow(QuanticState())
    val state: StateFlow<QuanticState> = _state.asStateFlow()

    /** Sincronizar y enviar no se pisan (Rust también lo cuida). */
    private val busy = Mutex()
    private val publishing = Mutex()

    private val http = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(25, TimeUnit.SECONDS)
        .callTimeout(35, TimeUnit.SECONDS)
        .build()

    @Volatile private var torProxy: String? = null
    @Volatile private var info: JSONObject? = null

    fun hasWallet(): Boolean = vault.hasWallet()

    /** 24 palabras nuevas; no se guardan hasta [store]. */
    fun newPhrase(): String = ZokaStark.newPhrase()

    /** Valida una frase (24 palabras de ZSilent) sin guardarla. */
    fun validPhrase(phrase: String): Boolean =
        runCatching { ZokaStark.walletInfo(phrase) }.isSuccess

    /** Guarda la frase. Una billetera restaurada lee desde el bloque 1. */
    fun store(phrase: String, addressesUsed: Int = 1) {
        vault.storePhrase(phrase, birth = 1, addressCount = addressesUsed)
        info = null
        _state.value = QuanticState()
    }

    // ── Varias billeteras ────────────────────────────────────────────────────

    fun wallets(): List<QuanticVault.WalletEntry> = vault.wallets()

    fun activeWalletId(): String = vault.activeId()

    /**
     * Pasa a otra billetera. Toma el mismo candado que la sincronización y el
     * envío: nunca se mezcla el estado de dos billeteras.
     */
    suspend fun switchTo(id: String) = withContext(Dispatchers.IO) {
        busy.withLock {
            vault.selectWallet(id)
            info = null
            _state.value = QuanticState()
            reloadStatus()
        }
    }

    /**
     * Agrega una billetera nueva o restaurada y pasa a ella. Lee desde el
     * bloque 1, como la primera.
     */
    suspend fun addWallet(name: String, phrase: String, addressesUsed: Int = 1) = withContext(Dispatchers.IO) {
        busy.withLock {
            val id = vault.addWallet(name, phrase, birth = 1, addressCount = addressesUsed)
            vault.selectWallet(id)
            info = null
            _state.value = QuanticState()
            reloadStatus()
        }
    }

    fun renameWallet(id: String, name: String) = vault.renameWallet(id, name)

    /** Saca una billetera del teléfono; si era la activa, carga la que queda. */
    suspend fun removeWallet(id: String) = withContext(Dispatchers.IO) {
        busy.withLock {
            val wasActive = vault.activeId() == id
            vault.removeWallet(id)
            if (wasActive) {
                info = null
                _state.value = QuanticState()
                reloadStatus()
            }
        }
    }

    private fun phrase(): String = vault.phrase() ?: error("There is no wallet on this phone")

    private fun info(): JSONObject = info ?: ZokaStark.walletInfo(phrase()).also { info = it }

    /** La dirección completa (unos 1760 caracteres). */
    fun fullAddress(): String = info().getString("address")

    /** La dirección corta (57 caracteres): la que se comparte. */
    fun shortAddress(): String = info().getString("short")

    /** Pide autenticación antes de llamarla. No cambia el almacén ni el estado de sincronización. */
    suspend fun viewKey(expectedWalletId: String, scope: ViewKeyScope = ViewKeyScope.INCOMING): String =
        withContext(Dispatchers.IO) {
            busy.withLock {
                exportViewKeyForWallet(expectedWalletId, vault::activeId, scope) {
                    ZokaStark.viewKey(phrase(), it)
                }
            }
        }

    /** El estado guardado, sin red. */
    suspend fun load() = withContext(Dispatchers.IO) {
        busy.withLock { reloadStatus() }
    }

    private fun reloadStatus() {
        runCatching { ZokaStark.status(phrase(), vault.stateDir, vault.birth(), vault.addressCount()) }
            .onSuccess { reply -> _state.update { it.from(reply).copy(loaded = true,
                torEnabled = vault.torMode, addressPublished = vault.addressPublished) } }
            .onFailure {
                _state.update {
                    it.copy(error = "Could not read the wallet state. Do not clear it while a payment may be pending.")
                }
            }
    }

    /** Lee la cadena hasta la punta. */
    suspend fun sync() = withContext(Dispatchers.IO) {
        if (!vault.hasWallet() && vault.phrase() == null) return@withContext
        // Un toque repetido o un envío no acumulan lecturas en espera.
        if (!busy.tryLock()) return@withContext
        try {
            _state.update { it.copy(syncing = true, error = null) }
            val result = runCatching {
                if (vault.torMode) syncP2p(tor = true) else syncHttpsThenP2p()
            }
            result.exceptionOrNull()?.let { if (it is CancellationException) throw it }
            currentCoroutineContext().ensureActive()
            _state.update { current ->
                result.fold(
                    onSuccess = { (reply, source) ->
                        Log.i(TAG, "sync ok via $source")
                        current.from(reply).copy(
                            loaded = true,
                            syncing = false,
                            source = source,
                            lastSyncMillis = System.currentTimeMillis(),
                            error = null,
                        )
                    },
                    onFailure = { e ->
                        Log.w(TAG, "No se pudo sincronizar (${e.javaClass.simpleName})")
                        current.copy(syncing = false, error = "Could not refresh your balance. We will retry automatically.")
                    },
                )
            }
        } finally {
            _state.update { it.copy(syncing = false) }
            busy.unlock()
        }
    }

    private suspend fun syncHttpsThenP2p(): Pair<JSONObject, String> {
        val phrase = phrase()
        val addressCount = vault.addressCount()
        var reply = ZokaStark.status(phrase, vault.stateDir, vault.birth(), addressCount)
        return try {
            reply = readPagesHttps(phrase, reply) ?: return syncP2p(tor = true)
            currentCoroutineContext().ensureActive()
            if (vault.torMode) return syncP2p(tor = true)
            val request = Request.Builder().url("${ZokaStark.API}/checkpoint")
                .header("Cache-Control", "no-cache").get().build()
            http.newCall(request).execute().use { response ->
                check(response.isSuccessful) { "Checkpoint HTTP ${response.code}" }
                val checkpoint = readBoundedBytes(response, MAX_CHECKPOINT_BYTES).toString(Charsets.UTF_8)
                reply = ZokaStark.confirmCheckpoint(phrase, vault.stateDir, checkpoint, addressCount)
            }
            // Solo para mostrar: si falla, el saldo ya quedó leído y verificado.
            networkDisplayStats()?.let { stats ->
                _state.update { it.copy(hashrateHps = stats.hashrateHps, difficultyBits = stats.difficultyBits) }
            }
            reply to "https"
        } catch (https: Exception) {
            if (https is CancellationException) throw https
            // La web no contesta (o no tiene /scan2 todavía): a una semilla, directo.
            try {
                syncP2p(tor = vault.torMode)
            } catch (p2p: Exception) {
                if (p2p is CancellationException) throw p2p
                reloadStatus() // Una verificación fallida puede haber reiniciado la caché nativa.
                throw IllegalStateException("https: ${https.message}; p2p: ${p2p.message}")
            }
        }
    }

    /** Un paso que se baja mientras el motor procesa el anterior. */
    private class Prefetch(val starts: List<Int>, val pages: Deferred<Result<List<ByteArray>>>)

    /**
     * Lee páginas por HTTPS hasta la punta (o hasta [MAX_ROUNDS] pasos) y
     * devuelve la última respuesta del motor; null si en el medio se prendió el
     * Modo Tor.
     *
     * Lejos de la punta van varias páginas por llamada: cada llamada abre y
     * guarda el estado (~1 s en el teléfono de 32 bits). Y mientras el motor
     * procesa un paso se baja el siguiente, de a [PARALLEL_PAGES] páginas: con
     * una página por vez la descarga era lo que más tardaba (unos 300 KB y
     * 0,4 a 1,3 s cada una, 15/12).
     */
    private suspend fun readPagesHttps(phrase: String, first: JSONObject): JSONObject? = coroutineScope {
        var reply = first
        var ahead: Prefetch? = null
        try {
            var rounds = 0
            while (!reply.getBoolean("in_sync") || rounds == 0) {
                if (rounds++ >= MAX_ROUNDS) break
                ensureActive()
                if (vault.torMode) return@coroutineScope null
                val next = reply.getInt("next")
                val tip = reply.optInt("tip", 0)
                // Lo adelantado sirve si empieza donde el motor sigue; si no (el
                // motor no se quedó con todo), se descarta y se pide de nuevo.
                val ready = ahead?.takeIf { it.starts.first() == next }
                if (ready == null) ahead?.pages?.cancel()
                ahead = null
                val starts = ready?.starts ?: ScanPlan.starts(next, tip)
                val pages = ready?.pages?.await()?.getOrThrow() ?: fetchPages(starts)
                ahead = ScanPlan.following(starts, tip)?.let { following ->
                    Prefetch(following, async { runCatching { fetchPages(following) } })
                }
                reply = ZokaStark.addPages(phrase, vault.stateDir, pages, vault.birth(), vault.addressCount())
                _state.update { it.from(reply).copy(loaded = true) }
                // Bug bounty P-05 (26/12/2026): stop immediately if a server
                // returns empty or replayed pages instead of spinning 40 rounds.
                if (!reply.getBoolean("in_sync") && reply.getInt("next") <= next) {
                    throw IllegalStateException("Scan server made no progress at block $next")
                }
            }
            reply
        } finally {
            ahead?.pages?.cancel()
        }
    }

    private suspend fun fetchPages(starts: List<Int>): List<ByteArray> =
        fetchInOrder(starts, PARALLEL_PAGES) { fetchPage(it) }

    /** Datos de presentación del pedido que ya hacía la app; no agrega conexiones. */
    private fun networkDisplayStats(): NetworkDisplayStats? = runCatching {
        val request = Request.Builder().url("${ZokaStark.API}/status").get().build()
        http.newCall(request).execute().use { response ->
            if (!response.isSuccessful) return null
            val body = readBoundedBytes(response, MAX_STATUS_BYTES).toString(Charsets.UTF_8)
            NetworkDisplayStats.from(JSONObject(body))
        }
    }.getOrNull()

    /**
     * También las páginas vacías se verifican en Rust: actualizan la punta.
     * Si la lectura se cancela, el hilo se interrumpe y el pedido se corta.
     */
    private suspend fun fetchPage(from: Int): ByteArray = runInterruptible(Dispatchers.IO) {
        var last: Exception? = null
        for (base in SCAN_BASES) {
            var busy = 0
            while (true) {
                try {
                    val request = Request.Builder().url("$base?from=$from&count=${ScanPlan.PAGE_BLOCKS}")
                        .header("Cache-Control", "no-cache").get().build()
                    var pause = 0L
                    val page = http.newCall(request).execute().use { response ->
                        // La API reparte las páginas: 6 por segundo por cliente. Si
                        // contesta 429, se espera y se repite en vez de cortar.
                        if (response.code == 429 && busy < BUSY_RETRIES) {
                            pause = busyPauseMillis(response.header("Retry-After"))
                            return@use null
                        }
                        if (!response.isSuccessful) throw IllegalStateException("HTTP ${response.code} from $base")
                        // zokascan.cc/scan2 hoy cae en la página del explorador (HTML 200).
                        // Sin este filtro esa página se toma como cadena y no se prueba la API.
                        val type = response.header("Content-Type").orEmpty().substringBefore(';').trim()
                        if (!type.equals("application/octet-stream", ignoreCase = true)) {
                            throw IllegalStateException("page from $base is $type")
                        }
                        readBoundedBytes(response, MAX_SCAN_BYTES)
                    }
                    if (page != null) return@runInterruptible page
                    busy++
                    Thread.sleep(pause)
                } catch (e: Exception) {
                    // Una cancelación no pasa a la otra fuente: corta acá.
                    if (e is InterruptedException || Thread.currentThread().isInterrupted) throw e
                    last = e
                    break
                }
            }
        }
        throw last ?: IllegalStateException("No page source")
    }

    private suspend fun syncP2p(tor: Boolean): Pair<JSONObject, String> {
        val proxy = if (tor) ensureTor() else null
        val phrase = phrase()
        val addressCount = vault.addressCount()
        var reply = ZokaStark.sync(phrase, vault.stateDir, proxy, vault.birth(), addressCount)
        var rounds = 0
        while (!reply.getBoolean("in_sync") && rounds++ < MAX_ROUNDS) {
            currentCoroutineContext().ensureActive()
            _state.update { it.from(reply).copy(loaded = true) }
            reply = ZokaStark.sync(phrase, vault.stateDir, proxy, vault.birth(), addressCount)
        }
        return reply to if (tor) "tor" else "p2p"
    }

    /** El SOCKS de Arti; si Tor no arranca, falla (nunca sale sin Tor). */
    @Synchronized private fun ensureTor(): String {
        torProxy?.let { return it }
        val reply = JSONObject(ZokaNativeNetwork.startTor(context.cacheDir.absolutePath))
        if (reply.has("error")) throw IllegalStateException("Tor could not start. Try again in a few seconds.")
        return reply.getString("proxy").also { torProxy = it }
    }

    private fun route(): String? = if (vault.torMode) ensureTor() else null

    /** `enough`, `fee_atoms`, `max_sendable_atoms` y, si no alcanza, `reason`. */
    suspend fun quote(amountAtoms: Long): JSONObject = withContext(Dispatchers.IO) {
        ZokaStark.quote(phrase(), vault.stateDir, amountAtoms, vault.addressCount())
    }

    fun checkAddress(text: String): JSONObject = ZokaStark.checkAddress(text)

    /**
     * Prueba y manda un pago. Tarda (la prueba es en el teléfono). Devuelve
     * `txid`, `fee_atoms`, `expiry` y `proving_ms`.
     */
    suspend fun send(to: String, amountAtoms: Long, memo: String): JSONObject = withContext(Dispatchers.IO) {
        busy.withLock {
            try {
                ZokaStark.send(phrase(), vault.stateDir, to, amountAtoms, memo, route())
            } finally {
                // También ante un timeout: las notas pueden quedar reservadas.
                reloadStatus()
            }
        }
    }

    fun sendPhase(): Int = ZokaStark.sendPhase()
    fun sendStep(): Int = ZokaStark.sendStep()
    fun sendTotal(): Int = ZokaStark.sendTotal()

    suspend fun resolve(short: String): String? = withContext(Dispatchers.IO) {
        ZokaStark.resolve(short, route(), vault.stateDir)
    }

    /**
     * Todas las direcciones de la billetera, la principal primero (punto 4 de
     * la revisión del 10/11), con la marca de si la red ya conoce su corta.
     */
    suspend fun addresses(): List<WalletAddress> = withContext(Dispatchers.IO) {
        busy.withLock {
            val id = vault.activeId()
            val list = ZokaStark.addresses(phrase(), vault.stateDir, vault.birth(), vault.addressCount(id))
                .getJSONArray("addresses")
            (0 until list.length()).map { list.getJSONObject(it).toAddress(id) }.also { addresses ->
                if (addresses.size > vault.addressCount(id)) {
                    vault.setAddressCount(id, addresses.size)
                }
                // Solo la principal, nunca la dirección extra seleccionada en Receive.
                addresses.firstOrNull { it.index == 0 }?.let { vault.rememberPublicAccount(id, it.short) }
            }
        }
    }

    /**
     * Una dirección más, hasta ocho. Los pagos a ella se encuentran desde el
     * próximo bloque: se crea antes de darla.
     */
    suspend fun addAddress(): WalletAddress = withContext(Dispatchers.IO) {
        busy.withLock {
            val id = vault.activeId()
            val added = ZokaStark.addAddress(phrase(), vault.stateDir, vault.birth(), vault.addressCount(id))
                .toAddress(id)
            if (added.index + 1 > vault.addressCount(id)) {
                vault.setAddressCount(id, added.index + 1)
            }
            added
        }
    }

    /**
     * Reset the cached scan state to block 1 while keeping every address.
     * Refused when a payment is pending (checked here and in Rust).
     */
    suspend fun rescan() = withContext(Dispatchers.IO) {
        busy.withLock {
            check(_state.value.pendingTxid == null) { "Cannot rescan while a payment is pending" }
            val id = vault.activeId()
            val reply = ZokaStark.rescan(phrase(), vault.stateDir, vault.addressCount(id))
            vault.setBirth(id, 1)
            _state.update {
                it.from(reply).copy(
                    loaded = true,
                    source = null,
                    lastSyncMillis = 0L,
                    error = null,
                )
            }
        }
    }

    private fun JSONObject.toAddress(walletId: String): WalletAddress {
        val index = getInt("index")
        val published = vault.isPublished(walletId, index)
        val due = republishDue(published, vault.publishedAt(walletId, index), System.currentTimeMillis())
        return WalletAddress(index, getString("short"), getString("address"), published, due)
    }

    /**
     * Publica la dirección número `index` (1 en adelante) para que su corta
     * sirva, y lo recuerda: no hay que volver a publicarla.
     */
    suspend fun publishExtra(index: Int): Boolean = withContext(Dispatchers.IO) {
        publishing.withLock {
            // El id al empezar, como en [publishAddress].
            val id = vault.activeId()
            val accepted = ZokaStark.publish(phrase(), route(), vault.stateDir, index)
            if (accepted) {
                vault.setPublished(id, index, true)
                vault.setPublishedAt(id, index, System.currentTimeMillis())
            }
            accepted
        }
    }

    suspend fun publishAddress(): Boolean = withContext(Dispatchers.IO) {
        publishing.withLock {
            // El id al empezar: si en el medio se cambia de billetera, se
            // marca como publicada la que se publicó.
            val id = vault.activeId()
            val accepted = ZokaStark.publish(phrase(), route(), vault.stateDir)
            if (accepted) {
                vault.setPublished(id, true)
                vault.setPublishedAt(id, 0, System.currentTimeMillis())
            }
            _state.update { it.copy(addressPublished = vault.addressPublished) }
            accepted
        }
    }

    /** Al cambiar el Modo Tor la próxima lectura usa la ruta nueva. */
    fun setTorMode(enabled: Boolean) {
        vault.torMode = enabled
        _state.update { it.copy(torEnabled = enabled) }
    }

    fun torMode(): Boolean = vault.torMode

    /** Olvida lo que tiene en memoria (al borrar la billetera). */
    fun forget() {
        info = null
        _state.value = QuanticState()
    }

    private fun QuanticState.from(reply: JSONObject): QuanticState {
        val history = reply.optJSONArray("history")?.let { list ->
            (0 until list.length()).map { i ->
                val m = list.getJSONObject(i)
                QuanticMovement(
                    txid = m.getString("txid"),
                    height = m.getInt("height"),
                    timestamp = m.getLong("timestamp"),
                    kind = m.getString("kind"),
                    amountAtoms = m.getLong("amount_atoms"),
                    feeAtoms = m.getLong("fee_atoms"),
                    memo = m.optString("memo"),
                    confirmations = m.getInt("confirmations"),
                )
            }
        } ?: history
        return copy(
            height = reply.optInt("height", height),
            tip = reply.optInt("tip", tip),
            inSync = reply.optBoolean("in_sync", inSync),
            spendableAtoms = reply.optLong("spendable_atoms", spendableAtoms),
            immatureAtoms = reply.optLong("immature_atoms", immatureAtoms),
            reservedAtoms = reply.optLong("reserved_atoms", reservedAtoms),
            maxSendableAtoms = reply.optLong("max_sendable_atoms", maxSendableAtoms),
            maxSendableAllAtoms = reply.optLong("max_sendable_all_atoms", maxSendableAllAtoms),
            maxSendableAllTxs = reply.optInt("max_sendable_all_txs", maxSendableAllTxs),
            maxSendableAllFeeAtoms = reply.optLong("max_sendable_all_fee_atoms", maxSendableAllFeeAtoms),
            spendableNotes = reply.optInt("spendable_notes", spendableNotes),
            pendingTxid = reply.optJSONObject("pending")?.optString("txid"),
            history = history,
            verifiedHeight = reply.optInt("verified", verifiedHeight),
            peers = reply.optInt("peers", peers),
        )
    }

    companion object {
        /** La punta debe estar fresca; la web es la alternativa de lectura. */
        val SCAN_BASES = listOf("${ZokaStark.API}/scan2", "${ZokaStark.EXPLORER}/scan2")
        private const val MAX_ROUNDS = 40
        private const val MAX_STATUS_BYTES = 256 * 1024
        private const val MAX_CHECKPOINT_BYTES = 1024 * 1024
        private const val MAX_SCAN_BYTES = 16 * 1024 * 1024

        /** Reads at most [maxBytes] from an HTTP response so an oversized answer cannot OOM the phone. */
        internal fun readBoundedBytes(response: okhttp3.Response, maxBytes: Int): ByteArray {
            val body = response.body ?: throw IllegalStateException("Empty answer")
            val declared = body.contentLength()
            if (declared > maxBytes) throw IllegalStateException("Answer too large ($declared bytes)")
            val out = java.io.ByteArrayOutputStream()
            val buffer = ByteArray(16 * 1024)
            var total = 0
            body.byteStream().use { input ->
                while (true) {
                    val read = input.read(buffer)
                    if (read == -1) break
                    total += read
                    if (total > maxBytes) throw IllegalStateException("Answer too large (over $maxBytes bytes)")
                    out.write(buffer, 0, read)
                }
            }
            return out.toByteArray()
        }
        /** Páginas que se bajan a la vez: entra en el cupo de la API (6 por segundo, ráfagas de 24). */
        private const val PARALLEL_PAGES = 3
        /** Veces que se repite una página si la API contesta 429. */
        private const val BUSY_RETRIES = 3

        /** La espera ante un 429: lo que pida `Retry-After`, entre 1 y 5 s. */
        internal fun busyPauseMillis(retryAfter: String?): Long =
            (retryAfter?.trim()?.toLongOrNull() ?: 1L).coerceIn(1L, 5L) * 1000L
        private const val TAG = "QuanticWallet"
        const val ATOMS_PER_ZKA = 1_000_000L
        const val DECIMALS = 6
        const val MAX_SUPPLY_ATOMS = 23_000_000L * ATOMS_PER_ZKA

        /**
         * Cada cuánto una billetera abierta vuelve a anotar sus direcciones
         * (decisión del 10/12): un directorio lleno borra la anotación que
         * hace más tiempo nadie usa. Si la semilla la tiene, alcanza con
         * preguntar; el sello se calcula solo si la había borrado.
         */
        const val REPUBLISH_MILLIS = 7L * 24 * 60 * 60 * 1000

        fun republishDue(published: Boolean, publishedAt: Long, now: Long): Boolean =
            !published || now - publishedAt >= REPUBLISH_MILLIS

        fun formatZka(atoms: Long): String {
            val whole = atoms / ATOMS_PER_ZKA
            val fraction = (atoms % ATOMS_PER_ZKA).toString().padStart(DECIMALS, '0')
            return String.format(java.util.Locale.US, "%,d.%s", whole, fraction)
        }

        /**
         * Parse a human-entered amount into atoms, using the same rules as the
         * web wallet (`src/lib/amount.ts`). A single point or comma acts as the
         * decimal separator, while spaces, multiple separators, and ambiguous
         * three-digit fractional parts with a non-zero whole part (such as
         * `"1,000"` or `"1.000"`) are refused with an actionable message.
         */
        fun parseZkaResult(text: String, ticker: String = ZokaStark.TICKER): Result<Long> {
            val clean = text.trim()
            if (clean.isEmpty()) return Result.failure(IllegalArgumentException("Enter an amount"))
            if (clean.any { Character.isWhitespace(it) || Character.isSpaceChar(it) }) {
                return Result.failure(IllegalArgumentException("Write the amount without spaces or thousands separators"))
            }
            if (clean.count { it == '.' || it == ',' } > 1) {
                return Result.failure(IllegalArgumentException("Use one decimal point or comma, and no thousands separators"))
            }
            val match = Regex("^(\\d*)(?:([.,])(\\d*))?$").matchEntire(clean)
                ?: return Result.failure(IllegalArgumentException("That is not an amount"))
            val whole = match.groupValues[1]
            val separator = match.groupValues[2].ifEmpty { "." }
            val fraction = match.groupValues[3]
            if (whole.isEmpty() && fraction.isEmpty()) {
                return Result.failure(IllegalArgumentException("That is not an amount"))
            }
            if (fraction.length == 3 && whole.any { it in '1'..'9' }) {
                return Result.failure(IllegalArgumentException(ambiguousAmountMessage(whole, separator, fraction)))
            }
            if (fraction.length > DECIMALS) {
                return Result.failure(IllegalArgumentException("$ticker has $DECIMALS decimals at most"))
            }
            val wholeBig = whole.ifEmpty { "0" }.toBigInteger()
            val fractionBig = fraction.padEnd(DECIMALS, '0').ifEmpty { "0" }.toBigInteger()
            val atoms = wholeBig * ATOMS_PER_ZKA.toBigInteger() + fractionBig
            if (atoms <= java.math.BigInteger.ZERO) {
                return Result.failure(IllegalArgumentException("The amount must be more than zero"))
            }
            if (atoms > MAX_SUPPLY_ATOMS.toBigInteger()) {
                return Result.failure(IllegalArgumentException("That is more $ticker than will ever exist"))
            }
            return Result.success(atoms.toLong())
        }

        private fun ambiguousAmountMessage(whole: String, separator: String, fraction: String): String {
            val units = whole.toBigInteger().toString()
            val cut = fraction.trimEnd('0')
            val decimals = when {
                cut.isEmpty() -> units
                cut.length < 3 -> "$units$separator$cut"
                else -> "$units$separator${fraction}0"
            }
            return "Write it without a thousands separator: $units$fraction. If you meant decimals, write $decimals"
        }

        /** Atoms back as plain input text that [parseZkaResult] reads unambiguously. */
        fun atomsToInput(atoms: Long): String {
            val whole = atoms / ATOMS_PER_ZKA
            val fraction = (atoms % ATOMS_PER_ZKA).toString().padStart(DECIMALS, '0').trimEnd('0')
            val text = if (fraction.isEmpty()) whole.toString() else "$whole.$fraction"
            return if (Regex("^[1-9]\\d*\\.\\d{3}$").matches(text)) "${text}0" else text
        }

        /**
         * Normalize a `zoka:` URI amount for the input field. Links are machine-
         * written with a decimal point and no thousands separator, so `"1.234"`
         * means one and a fraction and becomes `"1.2340"`. Invalid text stays
         * intact for [parseZkaResult] to explain.
         */
        fun linkAmountToInput(amount: String): String {
            val match = Regex("^(\\d*)(?:\\.(\\d*))?$").matchEntire(amount.trim()) ?: return amount
            val whole = match.groupValues[1]
            val fraction = match.groupValues[2]
            if ((whole.isEmpty() && fraction.isEmpty()) || fraction.length > DECIMALS) return amount
            val atoms = whole.ifEmpty { "0" }.toBigInteger() * ATOMS_PER_ZKA.toBigInteger() +
                fraction.padEnd(DECIMALS, '0').ifEmpty { "0" }.toBigInteger()
            return if (atoms > java.math.BigInteger.ZERO && atoms <= MAX_SUPPLY_ATOMS.toBigInteger()) {
                atomsToInput(atoms.toLong())
            } else {
                amount
            }
        }

        /** "12.5" → átomos; null si no es un monto válido con hasta 6 decimales. */
        fun parseZka(text: String): Long? = parseZkaResult(text).getOrNull()
    }
}
