plugins {
    id("com.android.library")
    id("kotlin-android")
    id("kotlin-kapt")
    id("dagger.hilt.android.plugin")
}

import groovy.json.JsonSlurper
import java.security.MessageDigest

// Una app por red (D3 de docs/HOJA-MAINNET.md del nodo): `-Pzkapriv.network=mainnet`
// arma «ZKAPriv», la de la mainnet, que pide el API y el explorador de su red
// (`-Pzkapriv.api=https://…`, `-Pzkapriv.explorer=https://…`): sin ellos no
// compila, en vez de salir una app de mainnet que lee la testnet. Sin la
// propiedad sale la de la testnet, igual que siempre.
val zkaprivNetwork = (findProperty("zkapriv.network") as String?)?.trim()?.ifBlank { null } ?: "testnet"
if (zkaprivNetwork !in setOf("testnet", "mainnet")) {
    throw GradleException("zkapriv.network must be testnet or mainnet, not '$zkaprivNetwork'")
}
fun networkUrl(property: String, testnet: String): String {
    if (zkaprivNetwork != "mainnet") return testnet
    val url = (findProperty(property) as String?)?.trim()?.trimEnd('/').orEmpty()
    if (!Regex("^https://[A-Za-z0-9.-]+(:\\d+)?(/.*)?$").matches(url)) {
        throw GradleException("A mainnet build needs -P$property=https://… (got '$url')")
    }
    return url
}
val zokaApi = networkUrl("zkapriv.api", "https://api.zokascan.cc")
val zokaExplorer = networkUrl("zkapriv.explorer", "https://zokascan.cc")

// Lo que la app de la mainnet cree de sus checkpoints, que desde el nodo 5.5.0
// firman cadena ‖ bloque 1 ‖ altura ‖ hash (CheckpointTrust lo pone en el
// entorno del motor). Viene con la build, nunca de un servidor: uno que sirve
// otra cadena podría dar también el bloque 1 de esa cadena.
// - `-Pzkapriv.checkpointGenesis=<hash del bloque 1, 64 hex>`: obligatorio en
//   la mainnet, como el API y el explorador; sin él no compila, en vez de salir
//   una app que no confirma ningún checkpoint. En un ensayo, el bloque 1 del
//   ensayo; desde el día L, el de la mainnet (el motor ya lo trae compilado e
//   ignora el de la app).
// - `-Pzkapriv.checkpointAuthority=<archivo>` (ruta absoluta o desde la raíz
//   del repo): solo para un ensayo, el archivo de autoridad con las claves de
//   ensayo, en el formato de crates/zoka-light/authority/quantic-mainnet.json
//   del nodo. Va solo en el armado debug: un APK firmado nunca cree en claves
//   de ensayo.
// La testnet no usa ninguno de los dos y los rechaza.
val checkpointGenesis = (findProperty("zkapriv.checkpointGenesis") as String?)?.trim()?.lowercase().orEmpty()
val checkpointAuthorityPath = (findProperty("zkapriv.checkpointAuthority") as String?)?.trim().orEmpty()
if (zkaprivNetwork != "mainnet" && (checkpointGenesis.isNotEmpty() || checkpointAuthorityPath.isNotEmpty())) {
    throw GradleException("-Pzkapriv.checkpointGenesis and -Pzkapriv.checkpointAuthority are only for the mainnet build")
}
if (zkaprivNetwork == "mainnet" && !Regex("^[0-9a-f]{64}$").matches(checkpointGenesis)) {
    throw GradleException("A mainnet build needs -Pzkapriv.checkpointGenesis=<the 64-hex hash of block 1> (got '$checkpointGenesis')")
}

/** El archivo de autoridad del ensayo, revisado como lo lee el nodo (`AuthorityFile`). */
fun checkpointAuthorityBytes(path: String): ByteArray? {
    if (path.isEmpty()) return null
    val source = rootProject.file(path)
    fun fail(why: String): Nothing = throw GradleException("-Pzkapriv.checkpointAuthority ($source): $why")
    if (!source.isFile) fail("no such file")
    val bytes = source.readBytes()
    val root = try {
        JsonSlurper().parseText(String(bytes, Charsets.UTF_8)) as? Map<*, *>
    } catch (error: Exception) {
        fail("not JSON: ${error.message}")
    } ?: fail("not a JSON object")
    fun fields(value: Map<*, *>, allowed: Set<String>, where: String) {
        val unknown = value.keys.map { it.toString() } - allowed
        if (unknown.isNotEmpty()) fail("$where: unknown fields $unknown")
    }
    fun keySet(value: Map<*, *>, where: String) {
        val keys = value["keys"] as? List<*> ?: fail("$where: keys must be a list")
        if (keys.isEmpty()) fail("$where: no keys")
        keys.forEachIndexed { index, item ->
            val key = item as? Map<*, *> ?: fail("$where: key $index is not an object")
            fields(key, setOf("label", "ed25519", "mldsa65"), "$where, key $index")
            if (key["label"] !is String) fail("$where, key $index: no label")
            if (!Regex("^[0-9a-fA-F]{64}$").matches(key["ed25519"] as? String ?: "")) {
                fail("$where, key $index: ed25519 must be 64 hex")
            }
            if (!Regex("^[0-9a-fA-F]{3904}$").matches(key["mldsa65"] as? String ?: "")) {
                fail("$where, key $index: mldsa65 must be 3904 hex")
            }
        }
        val threshold = (value["threshold"] as? Number)?.toInt() ?: fail("$where: threshold must be a number")
        if (threshold < 1 || threshold > keys.size) fail("$where: threshold $threshold with ${keys.size} keys")
    }
    fields(root, setOf("schema", "chain_id", "threshold", "keys", "rotations", "notes"), "file")
    if (root["schema"] != "zoka-quantic-checkpoint-authority-v1") fail("schema must be zoka-quantic-checkpoint-authority-v1")
    if (root["chain_id"] != "zoka-quantic-mainnet") fail("chain_id must be zoka-quantic-mainnet")
    keySet(root, "file")
    val rotations = root["rotations"] ?: emptyList<Any>()
    (rotations as? List<*> ?: fail("rotations must be a list")).forEachIndexed { index, item ->
        val rotation = item as? Map<*, *> ?: fail("rotation $index is not an object")
        fields(rotation, setOf("from_height", "threshold", "keys", "note"), "rotation $index")
        if (rotation["from_height"] !is Number) fail("rotation $index: from_height must be a number")
        keySet(rotation, "rotation $index")
    }
    return bytes
}

// El archivo va como recurso de Java del armado debug (sin el tope de 64 KB de
// un campo de BuildConfig) y su SHA-256 en BuildConfig: CheckpointTrust lo
// copia a la app y comprueba que es el mismo. Se rehace en cada armado, así
// uno sin -Pzkapriv.checkpointAuthority nunca lleva el de un ensayo anterior.
val checkpointAuthority = checkpointAuthorityBytes(checkpointAuthorityPath)
val checkpointResources = layout.buildDirectory.dir("generated/zoka-checkpoint").get().asFile
val checkpointAuthorityResource = File(checkpointResources, "zoka/checkpoint-authority.json")
checkpointAuthorityResource.delete()
val checkpointAuthoritySha256 = checkpointAuthority?.let { bytes ->
    checkpointAuthorityResource.parentFile.mkdirs()
    checkpointAuthorityResource.writeBytes(bytes)
    MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
}.orEmpty()
if (checkpointAuthority != null) {
    gradle.taskGraph.whenReady {
        val signed = allTasks.filter { it.project == project && Regex("Release|Staging").containsMatchIn(it.name) }
        if (signed.isNotEmpty()) {
            throw GradleException(
                "-Pzkapriv.checkpointAuthority (rehearsal keys) goes only in a debug build, not in ${signed.first().path}",
            )
        }
    }
}

android {
    namespace = "com.zoka.zkapriv.network"
    compileSdk = 36

    defaultConfig {
        minSdk = 26
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        // Default for ALL builds (release + debug): prove on-device so the
        // recovery seed never leaves the phone. The transitional "remote-seed"
        // mode (server builds the proof) is retired now that v1 on-device
        // proving works end-to-end (~14s), which lets us disable the node's
        // /private/wallet/send-from-seed endpoint for release.
        buildConfigField("String", "ZOKA_PRIVATE_SEND_MODE", "\"local-self-custody\"")
        buildConfigField("int", "ZOKA_PRIVATE_PROOF_VERSION", "1")
        buildConfigField("String", "ZOKA_PRIVATE_PROOF_PROFILE", "\"private_tx\"")
        // La red del motor (`Profile::named` del nodo) y sus servidores HTTPS.
        buildConfigField("String", "ZOKA_NETWORK", "\"$zkaprivNetwork\"")
        buildConfigField("String", "ZOKA_API", "\"$zokaApi\"")
        buildConfigField("String", "ZOKA_EXPLORER", "\"$zokaExplorer\"")
        // El bloque 1 que firman los checkpoints ("" en la testnet) y el
        // SHA-256 del archivo de autoridad del ensayo ("" sin él; solo debug).
        buildConfigField("String", "ZOKA_CHECKPOINT_GENESIS", "\"$checkpointGenesis\"")
        buildConfigField("String", "ZOKA_CHECKPOINT_AUTHORITY_SHA256", "\"\"")
    }

    sourceSets {
        getByName("debug") {
            resources.srcDir(checkpointResources)
        }
    }

    buildTypes {
        debug {
            buildConfigField("String", "ZOKA_CHECKPOINT_AUTHORITY_SHA256", "\"$checkpointAuthoritySha256\"")
        }
        release {
            isMinifyEnabled = false
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
        create("staging") {
            initWith(getByName("release"))
            matchingFallbacks += listOf("release")
            buildConfigField("String", "ZOKA_PRIVATE_SEND_MODE", "\"local-self-custody\"")
            // Option B test: prove on-device with the v1 profile, which the nodes
            // already verify (they lack a matching v2-i1 CRS). The checked=false
            // param-load fix in the native lib still applies, so this measures
            // whether v1 on-device proving is fast enough without a node-side
            // CRS deployment. Flip back to 2 / private_tx_v2_i1 once the nodes
            // carry the v2-i1 bundle.
            buildConfigField("int", "ZOKA_PRIVATE_PROOF_VERSION", "1")
            buildConfigField("String", "ZOKA_PRIVATE_PROOF_PROFILE", "\"private_tx\"")
        }
    }

    buildFeatures {
        buildConfig = true
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
    }
}

dependencies {
    implementation(project(":core"))
    implementation(project(":security"))

    // Hilt
    implementation("com.google.dagger:hilt-android:2.47")
    kapt("com.google.dagger:hilt-android-compiler:2.47")

    // Retrofit & OkHttp
    implementation("com.squareup.retrofit2:retrofit:2.9.0")
    implementation("com.squareup.retrofit2:converter-gson:2.9.0")
    implementation("com.squareup.okhttp3:okhttp:4.11.0")
    implementation("com.squareup.okhttp3:logging-interceptor:4.11.0")

    // Coroutines
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.7.3")

    // Crypto - BouncyCastle for Ed25519 signing and Blake3 hashing
    implementation("org.bouncycastle:bcprov-jdk18on:1.78.1")

    // Testing
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.mockito:mockito-core:5.5.0")
}
