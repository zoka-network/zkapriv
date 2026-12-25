package com.zoka.zkapriv.network.quantic

import com.zoka.zkapriv.network.nativebridge.ZokaStark
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

/** El alcance se comprueba también al volver de JNI: un motor anterior no debe ampliarlo. */
enum class ViewKeyScope(
    val wireName: String,
    val title: String,
    private val testnetPrefix: String,
    private val mainnetPrefix: String,
) {
    INCOMING("incoming", "Incoming view key", "zqtestviewin2", "zqviewin2"),
    FULL("full", "Full view key", "zqtestview2", "zqview2");

    /** Cómo empieza la clave en la red de esta build (`view_key_prefix` del nodo). */
    private val prefix: String get() = prefixOn(ZokaStark.NETWORK)

    internal fun prefixOn(network: String): String = if (network == "mainnet") mainnetPrefix else testnetPrefix

    fun validateExport(kind: String, key: String): String {
        check(kind == wireName && key.startsWith(prefix) && key.length > prefix.length) {
            "The wallet engine could not export the requested view key. Update ZKAPriv and try again."
        }
        return key
    }
}

/** Se llama con el candado de la billetera tomado, incluso después de esperar una sincronización. */
internal suspend fun exportViewKeyForWallet(
    expectedWalletId: String,
    activeWalletId: () -> String,
    scope: ViewKeyScope,
    export: (ViewKeyScope) -> String,
): String {
    currentCoroutineContext().ensureActive()
    check(expectedWalletId == activeWalletId()) { "The active wallet changed. Open its view key again." }
    val key = export(scope)
    currentCoroutineContext().ensureActive()
    check(expectedWalletId == activeWalletId()) { "The active wallet changed. Open its view key again." }
    return key
}
