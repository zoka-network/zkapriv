package com.zoka.zkapriv.network.nativebridge

import android.system.Os
import android.util.Log
import com.zoka.zkapriv.network.BuildConfig
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.security.MessageDigest

/**
 * Lo que esta build cree de los checkpoints de la mainnet, puesto en el
 * entorno del proceso para el motor.
 *
 * Desde el nodo 5.5.0 los checkpoints de la mainnet firman también el hash del
 * bloque 1. El motor (`native/src/stark.rs`, `checkpoint_genesis`) usa el que
 * trae compilado desde el génesis; antes, en un ensayo, lee el bloque 1 de
 * `ZOKA_CHECKPOINT_GENESIS` y las claves del archivo que nombra
 * `ZOKA_CHECKPOINT_AUTHORITY_FILE`. Los dos salen de la build
 * (`-Pzkapriv.checkpointGenesis` y `-Pzkapriv.checkpointAuthority`, en
 * network/build.gradle.kts), nunca de un servidor. Con el génesis compilado el
 * motor ignora las dos variables. La build de la testnet no trae ninguna y
 * [install] no pone nada.
 */
object CheckpointTrust {
    const val GENESIS_ENV = "ZOKA_CHECKPOINT_GENESIS"
    const val AUTHORITY_FILE_ENV = "ZOKA_CHECKPOINT_AUTHORITY_FILE"
    const val AUTHORITY_FILE_NAME = "checkpoint-authority.json"
    private const val AUTHORITY_RESOURCE = "/zoka/checkpoint-authority.json"
    private const val TAG = "CheckpointTrust"

    /**
     * Pone las variables. Va en `Application.attachBaseContext`, antes de que
     * cualquier hilo cargue `zoka_mobile`: `setenv` no es seguro con otro hilo
     * leyendo el entorno, y el motor lo lee en cada checkpoint. `dir` es una
     * carpeta privada de la app (`noBackupFilesDir`), donde queda el archivo
     * de autoridad del ensayo.
     */
    fun install(dir: File) {
        try {
            install(
                dir = dir,
                genesis = BuildConfig.ZOKA_CHECKPOINT_GENESIS,
                authoritySha256 = BuildConfig.ZOKA_CHECKPOINT_AUTHORITY_SHA256,
                openAuthority = { CheckpointTrust::class.java.getResourceAsStream(AUTHORITY_RESOURCE) },
                setenv = { name, value -> Os.setenv(name, value, true) },
            )
        } catch (error: Exception) {
            // El motor rechaza entonces los checkpoints con su propio mensaje.
            Log.e(TAG, "Could not set up the checkpoint authority for the engine", error)
        }
    }

    internal fun install(
        dir: File,
        genesis: String,
        authoritySha256: String,
        openAuthority: () -> InputStream?,
        setenv: (String, String) -> Unit,
    ) {
        if (genesis.isNotEmpty()) setenv(GENESIS_ENV, genesis)
        val file = File(dir, AUTHORITY_FILE_NAME)
        if (authoritySha256.isEmpty()) {
            // El de un ensayo anterior, si esta build vino encima de una de ensayo.
            file.delete()
            return
        }
        // La variable va aunque el archivo no se pueda dejar: así el motor dice
        // que no puede leerlo, en vez de seguir con las claves compiladas.
        setenv(AUTHORITY_FILE_ENV, file.absolutePath)
        try {
            val bytes = openAuthority()?.use { it.readBytes() }
                ?: throw IOException("this build has no checkpoint authority file")
            if (sha256(bytes) != authoritySha256) {
                throw IOException("the packaged checkpoint authority file is not the one this build was made with")
            }
            dir.mkdirs()
            val temp = File(dir, "$AUTHORITY_FILE_NAME.tmp")
            temp.writeBytes(bytes)
            if (!temp.renameTo(file)) {
                temp.delete()
                throw IOException("cannot write ${file.absolutePath}")
            }
        } catch (error: IOException) {
            file.delete()
            throw error
        }
    }

    private fun sha256(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
}
