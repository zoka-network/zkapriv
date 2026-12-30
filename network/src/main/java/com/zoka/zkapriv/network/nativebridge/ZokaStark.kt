package com.zoka.zkapriv.network.nativebridge

import com.zoka.zkapriv.network.quantic.ViewKeyScope
import org.json.JSONArray
import org.json.JSONObject

/** Evita un Formatter y una cadena temporal por cada byte de /scan2. */
internal fun encodeScanPage(page: ByteArray): String {
    val digits = "0123456789abcdef"
    val encoded = CharArray(page.size * 2)
    for (index in page.indices) {
        val value = page[index].toInt() and 0xff
        encoded[index * 2] = digits[value ushr 4]
        encoded[index * 2 + 1] = digits[value and 15]
    }
    return String(encoded)
}

/**
 * Motor de Zoka Quantic Testnet v2 (STARK) dentro de `zoka_mobile`
 * (`native/src/stark.rs`, feature `quantic-pq`).
 *
 * Entra un JSON y sale un JSON; un error vuelve como `{"error": "..."}` y acá
 * se convierte en [StarkException]. Todas las funciones que tocan la red o
 * prueban (sync, send, resolve, publish) bloquean: llamarlas en un hilo de
 * fondo. `torProxy` es el `127.0.0.1:PUERTO` del SOCKS de Arti
 * ([ZokaNativeNetwork.startTor]): si viene, todo va solo por Tor.
 */
object ZokaStark {
    private val loadError: Throwable? = try {
        System.loadLibrary("zoka_mobile")
        null
    } catch (error: Throwable) {
        error
    }

    /**
     * La red de esta build (`Profile::named` del nodo): `testnet`, o `mainnet`
     * en la de la mainnet (`-Pzkapriv.network=mainnet`). Una app por red.
     */
    val NETWORK: String = com.zoka.zkapriv.network.BuildConfig.ZOKA_NETWORK

    /** Si esta build es la de la mainnet. */
    val MAINNET: Boolean get() = NETWORK == "mainnet"

    /**
     * La moneda: ZOKA en la mainnet y ZKA en la testnet (el `ticker` del API
     * del nodo). Los montos son los mismos; cambia lo que se lee.
     */
    val TICKER: String get() = if (MAINNET) "ZOKA" else "ZKA"

    /**
     * Cómo llama la app a las direcciones. En la mainnet hay una sola (`ZQ…`,
     * 63 caracteres; la de un exchange lleva el código adentro) y la larga es
     * la «full payment key». La testnet sigue con sus cortas y completas.
     */
    val SHORT_NAME: String get() = if (MAINNET) "Address" else "Short"
    val FULL_NAME: String get() = if (MAINNET) "Full payment key" else "Full address"

    /** El API HTTPS de la red (checkpoint, estado y páginas) y su explorador. */
    val API: String = com.zoka.zkapriv.network.BuildConfig.ZOKA_API
    val EXPLORER: String = com.zoka.zkapriv.network.BuildConfig.ZOKA_EXPLORER

    class StarkException(message: String) : Exception(message)

    private fun call(request: JSONObject, native: (String) -> String): JSONObject {
        val error = loadError
        check(error == null) { "The Zoka engine is not packaged for this device: ${error?.message}" }
        val reply = JSONObject(native(request.toString()))
        if (reply.has("error")) throw StarkException(reply.getString("error"))
        return reply
    }

    private fun base(phrase: String?, stateDir: String? = null, torProxy: String? = null) =
        JSONObject().apply {
            put("network", NETWORK)
            phrase?.let { put("phrase", it) }
            stateDir?.let { put("state_dir", it) }
            torProxy?.let { put("tor_proxy", it) }
        }

    /** 24 palabras nuevas: las mismas que entiende ZSilent. */
    fun newPhrase(): String {
        val error = loadError
        check(error == null) { "The Zoka engine is not packaged for this device: ${error?.message}" }
        val reply = JSONObject(newPhrase0())
        if (reply.has("error")) throw StarkException(reply.getString("error"))
        return reply.getString("phrase")
    }

    /** `address` (completa, ~1760 caracteres) y `short` (57). */
    fun walletInfo(phrase: String): JSONObject = call(base(phrase), ::walletInfo0)

    /** Derivación local. Por defecto comparte solo entrantes, nunca saldo ni gastos. */
    fun viewKey(phrase: String, scope: ViewKeyScope = ViewKeyScope.INCOMING): String {
        val reply = call(base(phrase).put("view_key_kind", scope.wireName), ::viewKey0)
        // Un .so anterior ignora el campo y devuelve la clave completa sin kind.
        // Fallar cerrado evita mostrarla como si tuviera el alcance reducido.
        return scope.validateExport(reply.optString("kind"), reply.getString("view_key"))
    }

    /** `valid` y `kind` (`full` o `short`). */
    fun checkAddress(address: String): JSONObject =
        call(base(null).put("address", address), ::checkAddress0)

    /** Lo guardado, sin red: saldo, historial y `next`. */
    fun status(phrase: String, stateDir: String, birth: Int? = null, addresses: Int? = null): JSONObject =
        call(
            base(phrase, stateDir).apply {
                birth?.let { put("birth", it) }
                addresses?.let { put("addresses", it) }
            },
            ::status0,
        )

    /** Páginas `/scan2` traídas por HTTPS, en orden desde `next`. */
    fun addPages(
        phrase: String,
        stateDir: String,
        pages: List<ByteArray>,
        birth: Int? = null,
        addresses: Int? = null,
    ): JSONObject {
        val hex = JSONArray()
        pages.forEach { page -> hex.put(encodeScanPage(page)) }
        return call(
            base(phrase, stateDir).put("pages_hex", hex).apply {
                birth?.let { put("birth", it) }
                addresses?.let { put("addresses", it) }
            },
            ::addPages0,
        )
    }

    /**
     * Hasta 20 páginas pedidas por P2P a una semilla; repetir mientras
     * `in_sync` sea falso. Nunca a un par aprendido: el motor le cree a quien
     * le sirve la cadena. El nodo comparte de paso los pares que conoce (se
     * guardan en `stateDir`), que sirven para mandar pagos y resolver
     * direcciones, y `peers` dice cuántos conoce la app.
     */
    fun sync(
        phrase: String,
        stateDir: String,
        torProxy: String?,
        birth: Int? = null,
        addresses: Int? = null,
    ): JSONObject = call(
        base(phrase, stateDir, torProxy).apply {
            birth?.let { put("birth", it) }
            addresses?.let { put("addresses", it) }
        },
        ::sync0,
    )

    /**
     * Confirma lo leído contra un checkpoint traído por HTTPS (el JSON de
     * `/checkpoint`): Rust verifica la firma híbrida (Ed25519 + ML-DSA-65) del
     * equipo. En la mainnet, firmada sobre el bloque 1 de esta build
     * ([CheckpointTrust]). Devuelve el estado, con `verified`; si no coincide,
     * la billetera vuelve a empezar y es una [StarkException].
     */
    fun confirmCheckpoint(
        phrase: String,
        stateDir: String,
        checkpointJson: String,
        addresses: Int? = null,
    ): JSONObject = call(
        base(phrase, stateDir).put("checkpoint", JSONObject(checkpointJson)).apply {
            addresses?.let { put("addresses", it) }
        },
        ::confirmCheckpoint0,
    )

    /** `enough`, `fee_atoms`, `inputs`, `max_sendable_atoms` (y `reason` si no alcanza). */
    fun quote(phrase: String, stateDir: String, amountAtoms: Long, addresses: Int? = null): JSONObject =
        call(
            base(phrase, stateDir).put("amount_atoms", amountAtoms).apply {
                addresses?.let { put("addresses", it) }
            },
            ::quote0,
        )

    /** Prueba y manda un pago: `txid`, `fee_atoms`, `expiry`, `proving_ms`. Tarda. */
    fun send(
        phrase: String,
        stateDir: String,
        to: String,
        amountAtoms: Long,
        memo: String,
        torProxy: String?,
    ): JSONObject = call(
        base(phrase, stateDir, torProxy)
            .put("to", to)
            .put("amount_atoms", amountAtoms)
            .put("memo", memo),
        ::send0,
    )

    /**
     * La dirección completa de una corta, o null si la red no la conoce. Con
     * `stateDir` usa (y amplía) los pares aprendidos.
     */
    fun resolve(short: String, torProxy: String?, stateDir: String? = null): String? {
        val reply = call(base(null, stateDir, torProxy).put("address", short), ::resolve0)
        return if (reply.isNull("address")) null else reply.getString("address")
    }

    /** Publica una dirección propia (`index`, 0 la principal) para que su forma corta sirva. */
    fun publish(phrase: String, torProxy: String?, stateDir: String? = null, index: Int = 0): Boolean =
        call(base(phrase, stateDir, torProxy).put("index", index), ::publish0).getBoolean("published")

    /**
     * Las direcciones de la billetera (`index`, `address`, `short`), la
     * principal primero.
     */
    fun addresses(phrase: String, stateDir: String, birth: Int? = null, addresses: Int? = null): JSONObject =
        call(
            base(phrase, stateDir).apply {
                birth?.let { put("birth", it) }
                addresses?.let { put("addresses", it) }
            },
            ::addresses0,
        )

    /**
     * Una dirección más para dar a otra persona: quienes pagan a dos
     * direcciones no pueden saber que pagaron a la misma billetera. Hasta ocho.
     * Hay que crearla antes de darla: lee los pagos desde el próximo bloque.
     */
    fun addAddress(phrase: String, stateDir: String, birth: Int? = null, addresses: Int? = null): JSONObject =
        call(
            base(phrase, stateDir).apply {
                birth?.let { put("birth", it) }
                addresses?.let { put("addresses", it) }
            },
            ::addAddress0,
        )

    /**
     * Re-read the chain from block 1 while keeping every address created for
     * this wallet. Refused by the native engine if a payment is pending.
     */
    fun rescan(phrase: String, stateDir: String, addresses: Int? = null): JSONObject =
        call(
            base(phrase, stateDir).apply { addresses?.let { put("addresses", it) } },
            ::rescan0,
        )

    /** 0: espera, 1: conexión, 2: prueba local, 3: envío a la red. Sin secretos. */
    fun sendPhase(): Int = sendPhase0()
    fun sendStep(): Int = sendStep0()
    fun sendTotal(): Int = sendTotal0()

    @JvmStatic private external fun sendPhase0(): Int
    @JvmStatic private external fun sendStep0(): Int
    @JvmStatic private external fun sendTotal0(): Int
    @JvmStatic private external fun newPhrase0(): String
    @JvmStatic private external fun walletInfo0(request: String): String
    @JvmStatic private external fun viewKey0(request: String): String
    @JvmStatic private external fun checkAddress0(request: String): String
    @JvmStatic private external fun status0(request: String): String
    @JvmStatic private external fun addPages0(request: String): String
    @JvmStatic private external fun sync0(request: String): String
    @JvmStatic private external fun quote0(request: String): String
    @JvmStatic private external fun confirmCheckpoint0(request: String): String
    @JvmStatic private external fun send0(request: String): String
    @JvmStatic private external fun resolve0(request: String): String
    @JvmStatic private external fun publish0(request: String): String
    @JvmStatic private external fun addresses0(request: String): String
    @JvmStatic private external fun addAddress0(request: String): String
    @JvmStatic private external fun rescan0(request: String): String
}
