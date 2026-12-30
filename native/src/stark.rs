//! Puente JNI del motor de Zoka Quantic Testnet v2 (STARK) para ZKAPriv 3.
//!
//! Mismo contrato que el resto del puente: entra un JSON, sale un JSON, y un
//! error vuelve como `{"error": "..."}`.
//!
//! - La billetera es la misma que la de ZSilent: 24 palabras (BIP-39, 256
//!   bits) cuya entropía es la semilla de `Account::from_seed`.
//! - El estado de la billetera liviana (`zoka_pq_pool::light`) se guarda en
//!   el directorio privado de la app, cifrado con una clave que sale de la
//!   semilla: sin la frase, el archivo no dice nada.
//! - La cadena se lee por páginas: las que la app trae por HTTPS
//!   (`starkAddPages`, zokascan.cc con caché) o pedidas a una semilla por P2P
//!   (`starkSync`), directo o solo por Tor (el SOCKS de Arti).
//! - La prueba STARK se hace acá, en el teléfono. A la red solo va la
//!   transacción terminada.

use std::{
    fs,
    net::SocketAddr,
    path::{Path, PathBuf},
    sync::{atomic::{AtomicU32, AtomicU8, Ordering}, Mutex, OnceLock},
};

use bip39::{Language, Mnemonic};
use chacha20poly1305::{
    aead::{Aead, KeyInit},
    ChaCha20Poly1305, Key, Nonce,
};
use jni::objects::{JClass, JString};
use jni::sys::jstring;
use jni::JNIEnv;
use rand::RngCore;
use serde::Deserialize;
use serde_json::{json, Value};
use sha2::{Digest as _, Sha256};
use zeroize::Zeroizing;

use zoka::checkpoint_authority::{self, SignedCheckpoint, AUTHORITY_GENESIS_ENV};
use zoka::quantic::{
    stark::{
        protocol::{
            integrated::{tag_memo, zoka_id_input, IntegratedAddress},
            ledger::{conventional_fee, ATOMS},
            light::{LightWallet, Movement, MAX_ADDRESSES},
            scan::ScanPage2,
            wallet::{normalize_phrase, Account, Address, ShortAddress, MEMO_BYTES},
        },
        Profile,
    },
    stark_mobile::{self, PhonePeers, Route, Undelivered},
    stark_net::Client,
};

use super::{configure_mobile_prover_runtime, responder_json};

/// Páginas que pide una llamada a `starkSync` como mucho (100 bloques cada
/// una): la app vuelve a llamar mientras `in_sync` sea falso, y entre
/// llamadas puede mostrar el avance.
const PAGES_PER_CALL: usize = 20;
/// La versión del formato del estado. Uno de otra versión es una caché
/// vieja: se descarta y la billetera vuelve a leer la cadena.
const STATE_MAGIC: &[u8; 6] = b"ZKLW3\0";
/// Pila del hilo que prueba: la de los hilos de Android no alcanza para todo.
const PROVER_STACK: usize = 64 * 1024 * 1024;

// Solo una fase y avance públicos; nunca datos de la prueba ni de la billetera.
static SEND_PHASE: AtomicU8 = AtomicU8::new(0);
static SEND_STEP: AtomicU32 = AtomicU32::new(0);
static SEND_TOTAL: AtomicU32 = AtomicU32::new(0);
struct Sending;
impl Drop for Sending {
    fn drop(&mut self) {
        SEND_PHASE.store(0, Ordering::Relaxed);
        SEND_STEP.store(0, Ordering::Relaxed);
        SEND_TOTAL.store(0, Ordering::Relaxed);
    }
}

fn err(e: impl std::fmt::Display) -> String {
    e.to_string()
}

fn runtime() -> Result<&'static tokio::runtime::Runtime, String> {
    static RUNTIME: OnceLock<tokio::runtime::Runtime> = OnceLock::new();
    if let Some(rt) = RUNTIME.get() {
        return Ok(rt);
    }
    let rt = tokio::runtime::Builder::new_multi_thread()
        .worker_threads(2)
        .thread_name("zoka-stark")
        .enable_all()
        .build()
        .map_err(err)?;
    Ok(RUNTIME.get_or_init(|| rt))
}

/// Una operación sobre el estado a la vez: sincronizar y enviar no se pisan.
fn state_lock() -> std::sync::MutexGuard<'static, ()> {
    static LOCK: Mutex<()> = Mutex::new(());
    LOCK.lock().unwrap_or_else(|poisoned| poisoned.into_inner())
}

// ── Pedido común ─────────────────────────────────────────────────────────────

#[derive(Clone, Copy, Default, Deserialize)]
#[serde(rename_all = "lowercase")]
enum ViewKeyKind {
    Incoming,
    // Los clientes anteriores que no mandan el campo siguen recibiendo su clave completa.
    #[default]
    Full,
}

#[derive(Deserialize)]
struct Request {
    #[serde(default)]
    phrase: Option<String>,
    #[serde(default = "default_network")]
    network: String,
    #[serde(default)]
    state_dir: Option<String>,
    /// Altura de nacimiento de una billetera nueva (la punta al crearla); 1
    /// para una restaurada.
    #[serde(default)]
    birth: Option<u32>,
    /// `127.0.0.1:PUERTO` del SOCKS de Arti: si viene, todo va por Tor.
    #[serde(default)]
    tor_proxy: Option<String>,
    #[serde(default)]
    pages_hex: Vec<String>,
    #[serde(default)]
    to: Option<String>,
    #[serde(default)]
    address: Option<String>,
    #[serde(default)]
    amount_atoms: Option<u64>,
    #[serde(default)]
    memo: Option<String>,
    /// Un checkpoint firmado, tal como lo da `/checkpoint` de la API.
    #[serde(default)]
    checkpoint: Option<Value>,
    #[serde(default)]
    view_key_kind: ViewKeyKind,
    /// Cuál de las direcciones de la billetera (0, la principal, si no viene).
    #[serde(default)]
    index: u32,
    /// Minimum receive addresses to open on a fresh, reset, or unread wallet (1..=8).
    #[serde(default)]
    addresses: Option<u32>,
}

fn default_network() -> String {
    "testnet".into()
}

impl Request {
    fn parse(json: &str) -> Result<Self, String> {
        serde_json::from_str(json).map_err(|e| format!("pedido invalido: {e}"))
    }
    fn profile(&self) -> Result<Profile, String> {
        Profile::named(&self.network)
    }
    fn seed(&self) -> Result<Zeroizing<[u8; 32]>, String> {
        seed_of(self.phrase.as_deref().ok_or("falta la frase")?)
    }
    fn account(&self) -> Result<(Account, Zeroizing<[u8; 32]>), String> {
        let seed = self.seed()?;
        let account = Account::from_seed(&seed, self.profile()?.network, 0).map_err(err)?;
        Ok((account, seed))
    }
    fn route(&self) -> Result<Route, String> {
        match &self.tor_proxy {
            None => Ok(Route::Direct),
            Some(proxy) => proxy
                .parse::<SocketAddr>()
                .map(Route::Tor)
                .map_err(|_| "tor_proxy no es ip:puerto".to_string()),
        }
    }
    fn state_path(&self) -> Result<PathBuf, String> {
        let dir = self.state_dir.as_deref().ok_or("falta state_dir")?;
        Ok(Path::new(dir).join(format!("stark-{}.bin", self.profile()?.chain_id)))
    }
    fn requested_addresses(&self) -> Result<Option<u32>, String> {
        match self.addresses {
            None => Ok(None),
            Some(count) if (1..=MAX_ADDRESSES).contains(&count) => Ok(Some(count)),
            Some(_) => Err(format!("addresses must be between 1 and {MAX_ADDRESSES}")),
        }
    }
}

/// La frase de ZSilent: 24 palabras en inglés; su entropía es la semilla.
/// Se limpia como en el nodo y la web (minúsculas, un espacio entre
/// palabras): el teclado del teléfono pone en mayúscula la primera.
fn seed_of(phrase: &str) -> Result<Zeroizing<[u8; 32]>, String> {
    let phrase = normalize_phrase(phrase);
    let mnemonic = Mnemonic::parse_in_normalized(Language::English, &phrase)
        .map_err(|_| "la frase de recuperacion no es valida".to_string())?;
    let entropy = Zeroizing::new(mnemonic.to_entropy());
    let seed: [u8; 32] = entropy
        .as_slice()
        .try_into()
        .map_err(|_| "Zoka Quantic v2 usa frases de 24 palabras".to_string())?;
    Ok(Zeroizing::new(seed))
}

// ── Estado cifrado ───────────────────────────────────────────────────────────

fn state_key(seed: &[u8; 32], network: u8) -> Zeroizing<[u8; 32]> {
    let mut hasher = Sha256::new();
    hasher.update(b"ZKAPriv light wallet state v2");
    hasher.update([network]);
    hasher.update(seed);
    Zeroizing::new(hasher.finalize().into())
}

fn seal_state(seed: &[u8; 32], network: u8, plain: &[u8]) -> Result<Vec<u8>, String> {
    let key = state_key(seed, network);
    let cipher = ChaCha20Poly1305::new(Key::from_slice(key.as_ref()));
    let mut nonce = [0u8; 12];
    rand::rngs::OsRng.fill_bytes(&mut nonce);
    let sealed = cipher
        .encrypt(Nonce::from_slice(&nonce), plain)
        .map_err(|_| "no se pudo cifrar el estado")?;
    let mut bytes = Vec::with_capacity(STATE_MAGIC.len() + 12 + sealed.len());
    bytes.extend_from_slice(STATE_MAGIC);
    bytes.extend_from_slice(&nonce);
    bytes.extend_from_slice(&sealed);
    Ok(bytes)
}

fn new_wallet(profile: Profile, birth: u32, addresses: Option<u32>) -> Result<LightWallet, String> {
    let mut wallet = LightWallet::new(profile.network, birth.max(1)).map_err(err)?;
    if let Some(count) = addresses {
        if !(1..=MAX_ADDRESSES).contains(&count) {
            return Err(format!("addresses must be between 1 and {MAX_ADDRESSES}"));
        }
        if count > wallet.addresses() {
            wallet.set_addresses(count).map_err(err)?;
        }
    }
    Ok(wallet)
}

#[cfg(test)]
fn load(path: &Path, seed: &[u8; 32], profile: Profile, birth: u32) -> Result<LightWallet, String> {
    load_with(path, seed, profile, birth, None)
}

fn load_with(
    path: &Path,
    seed: &[u8; 32],
    profile: Profile,
    birth: u32,
    addresses: Option<u32>,
) -> Result<LightWallet, String> {
    if let Some(count) = addresses {
        if !(1..=MAX_ADDRESSES).contains(&count) {
            return Err(format!("addresses must be between 1 and {MAX_ADDRESSES}"));
        }
    }
    let bytes = match fs::read(path) {
        Ok(bytes) => bytes,
        Err(e) if e.kind() == std::io::ErrorKind::NotFound => {
            return new_wallet(profile, birth, addresses)
        }
        Err(e) => return Err(err(e)),
    };
    let Some(body) = bytes.strip_prefix(STATE_MAGIC.as_slice()) else {
        // Only the known legacy envelope header (ZKLW2) may be discarded and
        // re-read; truncated current or future headers must never be wiped.
        if bytes.starts_with(b"ZKLW2\0") {
            return new_wallet(profile, birth, addresses);
        }
        return Err("el estado guardado no es de ZKAPriv".into());
    };
    if body.len() <= 12 {
        return Err("saved wallet state is truncated or damaged".into());
    }
    let key = state_key(seed, profile.network);
    let cipher = ChaCha20Poly1305::new(Key::from_slice(key.as_ref()));
    let plain = Zeroizing::new(
        cipher
            .decrypt(Nonce::from_slice(&body[..12]), &body[12..])
            .map_err(|_| "el estado guardado es de otra billetera o esta dañado")?,
    );
    let mut wallet = match LightWallet::decode(&plain) {
        Ok(wallet) => wallet,
        Err(_) if LightWallet::older_format(&plain) => {
            // Known older LightWallet format (1..=3): safe to re-read from chain.
            return new_wallet(profile, birth, addresses);
        }
        Err(_) => {
            return Err(
                "saved wallet state could not be decoded; refusing to reset it because a payment may be pending"
                    .into(),
            );
        }
    };
    if wallet.network() != profile.network {
        return Err("el estado guardado es de otra red".into());
    }
    if wallet.height() == 0 {
        if let Some(count) = addresses {
            if count > wallet.addresses() {
                wallet.set_addresses(count).map_err(err)?;
            }
        }
    }
    Ok(wallet)
}

/// Write to a temporary file, sync it to storage, and rename over the target
/// so a crash midway never leaves a damaged state file.
fn save(path: &Path, seed: &[u8; 32], wallet: &LightWallet) -> Result<(), String> {
    let plain = Zeroizing::new(wallet.encode().map_err(err)?);
    let bytes = seal_state(seed, wallet.network(), plain.as_slice())?;
    if let Some(dir) = path.parent() {
        fs::create_dir_all(dir).map_err(err)?;
    }
    let temporary = path.with_extension("tmp");
    let mut file = fs::File::create(&temporary).map_err(err)?;
    std::io::Write::write_all(&mut file, &bytes).map_err(err)?;
    file.sync_all().map_err(err)?;
    drop(file);
    fs::rename(&temporary, path).map_err(err)
}

// ── Pares aprendidos ─────────────────────────────────────────────────────────

/// Los pares que compartieron los nodos con los que habló la app
/// (`stark_mobile::PhonePeers`), junto al estado. Las semillas son solo la
/// primera puerta. No son secretos y no van cifrados; si el archivo falta o
/// no se entiende, se empieza con las semillas.
fn peers_path(request: &Request) -> Result<Option<PathBuf>, String> {
    let chain_id = request.profile()?.chain_id;
    Ok(request
        .state_dir
        .as_deref()
        .map(|dir| Path::new(dir).join(format!("peers-{chain_id}.json"))))
}

fn load_peers(path: Option<&Path>, profile: Profile) -> PhonePeers {
    path.and_then(|p| fs::read(p).ok())
        .map(|bytes| PhonePeers::decode(&bytes, profile))
        .unwrap_or_else(|| PhonePeers::new(profile))
}

/// Temporal y renombre, de a uno: `resolve` y `publish` no toman el candado
/// del estado. Un error no corta la operación: la lista es una ayuda.
fn save_peers(path: Option<&Path>, peers: &PhonePeers) {
    static FILE: Mutex<()> = Mutex::new(());
    let Some(path) = path else { return };
    let _file = FILE.lock().unwrap_or_else(|poisoned| poisoned.into_inner());
    if let Some(dir) = path.parent() {
        let _ = fs::create_dir_all(dir);
    }
    let temporary = path.with_extension("tmp");
    if fs::write(&temporary, peers.encode()).is_ok() {
        let _ = fs::rename(&temporary, path);
    }
}

// ── Respuestas ───────────────────────────────────────────────────────────────

fn zka(atoms: u64) -> String {
    format!("{}.{:06}", atoms / ATOMS, atoms % ATOMS)
}

fn movement(m: &Movement, tip: u32) -> Value {
    let kind = if m.coinbase {
        "mined"
    } else if m.spent > 0 {
        "sent"
    } else {
        "received"
    };
    let amount = if m.spent > 0 { m.paid() } else { m.received };
    json!({
        "txid": hex::encode(m.txid),
        "height": m.height,
        "timestamp": m.timestamp,
        "kind": kind,
        "amount_atoms": amount,
        "amount": zka(amount),
        "fee_atoms": m.fee,
        "memo": m.memo,
        "confirmations": tip.saturating_sub(m.height) + 1,
    })
}

fn status(wallet: &LightWallet) -> Value {
    let balance = wallet.balance();
    let history: Vec<Value> = wallet
        .history()
        .iter()
        .rev()
        .take(200)
        .map(|m| movement(m, balance.height))
        .collect();
    json!({
        "height": balance.height,
        "tip": balance.tip,
        "next": wallet.next(),
        "in_sync": wallet.in_sync(),
        "spendable_atoms": balance.spendable_atoms,
        "spendable": zka(balance.spendable_atoms),
        "immature_atoms": balance.immature_atoms,
        "immature": zka(balance.immature_atoms),
        "reserved_atoms": balance.reserved_atoms,
        "max_sendable_atoms": balance.max_sendable_atoms,
        "max_sendable_all_atoms": balance.max_sendable_all_atoms,
        "max_sendable_all_txs": balance.max_sendable_all_txs,
        "max_sendable_all_fee_atoms": balance.max_sendable_all_fee_atoms,
        "spendable_notes": balance.spendable_notes,
        "notes": balance.notes,
        "addresses": wallet.addresses(),
        // Hasta acá lo leído coincide con un checkpoint firmado por el
        // equipo con Ed25519 y ML-DSA-65.
        "verified": balance.verified,
        "pending": wallet.pending().map(|p| json!({
            "txid": hex::encode(p.txid),
            "expiry": p.expiry,
        })),
        "history": history,
    })
}

fn status_with_peers(wallet: &LightWallet, request: &Request) -> Result<Value, String> {
    let mut reply = status(wallet);
    let path = peers_path(request)?;
    reply["peers"] = json!(load_peers(path.as_deref(), request.profile()?).len());
    Ok(reply)
}

// ── Operaciones ──────────────────────────────────────────────────────────────

fn new_phrase() -> Result<String, String> {
    let mut entropy = Zeroizing::new([0u8; 32]);
    rand::rngs::OsRng.fill_bytes(entropy.as_mut());
    let mnemonic = Mnemonic::from_entropy_in(Language::English, entropy.as_ref()).map_err(err)?;
    Ok(json!({ "phrase": mnemonic.to_string() }).to_string())
}

fn wallet_info(json: &str) -> Result<String, String> {
    let request = Request::parse(json)?;
    let profile = request.profile()?;
    let (account, _) = request.account()?;
    let address = account.address();
    Ok(json!({
        "network": request.network,
        "chain_id": profile.chain_id,
        "address": address.encode().map_err(err)?,
        "short": address.short().map_err(err)?,
    })
    .to_string())
}

fn view_key(json: &str) -> Result<String, String> {
    let request = Request::parse(json)?;
    let (account, _) = request.account()?;
    let (key, kind) = match request.view_key_kind {
        ViewKeyKind::Incoming => (account.incoming_view_key().map_err(err)?.encode(), "incoming"),
        ViewKeyKind::Full => (account.view_key().map_err(err)?.encode(), "full"),
    };
    Ok(json!({ "view_key": key, "kind": kind }).to_string())
}

fn check_address(json: &str) -> Result<String, String> {
    let request = Request::parse(json)?;
    let network = request.profile()?.network;
    let text = request.address.as_deref().ok_or("falta address")?.trim();
    // Siempre con su forma corta canónica. El Zoka ID que la app muestra para
    // confirmar al destinatario sale de `zoka_id_input`: en la testnet es la
    // corta; en la mainnet, la dirección pública entera, código incluido
    // (docs/ZOKA-ID.md del nodo).
    let id_input = zoka_id_input(text, network);
    if let Ok(address) = Address::decode(text, network) {
        return Ok(json!({
            "valid": true,
            "kind": "full",
            "short": address.short().map_err(err)?,
            "zoka_id_input": id_input,
        })
        .to_string());
    }
    if let Ok(short) = ShortAddress::decode(text, network) {
        return Ok(json!({ "valid": true, "kind": "short", "short": short.encode(), "zoka_id_input": id_input }).to_string());
    }
    if let Ok(integrated) = IntegratedAddress::decode(text, network) {
        // La de un exchange: su corta y el código de cliente, que el pago
        // lleva al principio del memo. En texto: un u64 no entra en un Long
        // positivo de Kotlin.
        return Ok(json!({
            "valid": true,
            "kind": "integrated",
            "short": integrated.short.encode(),
            "tag": integrated.tag.to_string(),
            "zoka_id_input": id_input,
        })
        .to_string());
    }
    Ok(json!({ "valid": false }).to_string())
}

/// Lo guardado, sin red: saldo, historial y desde dónde sigue.
fn wallet_status(json: &str) -> Result<String, String> {
    let request = Request::parse(json)?;
    let requested = request.requested_addresses()?;
    let _lock = state_lock();
    let (_, seed) = request.account()?;
    let wallet = load_with(
        &request.state_path()?,
        &seed,
        request.profile()?,
        request.birth.unwrap_or(1),
        requested,
    )?;
    Ok(status_with_peers(&wallet, &request)?.to_string())
}

/// Las direcciones que lee la billetera: las cuentas `0..` de la semilla, en
/// orden. La 0 es la principal (y la del vuelto).
fn accounts(seed: &[u8; 32], profile: Profile, wallet: &LightWallet) -> Result<Vec<Account>, String> {
    (0..wallet.addresses())
        .map(|index| Account::from_seed(seed, profile.network, index).map_err(err))
        .collect()
}

fn address_json(index: u32, account: &Account) -> Result<Value, String> {
    let address = account.address();
    Ok(json!({
        "index": index,
        "address": address.encode().map_err(err)?,
        "short": address.short().map_err(err)?,
    }))
}

/// Las direcciones de la billetera, la principal primero.
fn addresses(json: &str) -> Result<String, String> {
    let request = Request::parse(json)?;
    let profile = request.profile()?;
    let requested = request.requested_addresses()?;
    let _lock = state_lock();
    let (_, seed) = request.account()?;
    let wallet = load_with(&request.state_path()?, &seed, profile, request.birth.unwrap_or(1), requested)?;
    let list = accounts(&seed, profile, &wallet)?
        .iter()
        .enumerate()
        .map(|(index, account)| address_json(index as u32, account))
        .collect::<Result<Vec<_>, _>>()?;
    Ok(json!({ "addresses": list }).to_string())
}

/// Una dirección más para dar a otra persona: quienes pagan a dos direcciones
/// no pueden saber que pagaron a la misma billetera. Hasta ocho; cada una es
/// un descifrado más por salida leída. Lee los pagos a la nueva desde el
/// próximo bloque: hay que crearla antes de darla.
fn add_address(json: &str) -> Result<String, String> {
    let request = Request::parse(json)?;
    let profile = request.profile()?;
    let requested = request.requested_addresses()?;
    let _lock = state_lock();
    let (_, seed) = request.account()?;
    let path = request.state_path()?;
    let mut wallet = load_with(&path, &seed, profile, request.birth.unwrap_or(1), requested)?;
    let index = wallet.addresses();
    let account = Account::from_seed(&seed, profile.network, index).map_err(err)?;
    wallet.set_addresses(index + 1).map_err(err)?;
    save(&path, &seed, &wallet)?;
    let mut reply = address_json(index, &account)?;
    reply["height"] = json!(wallet.height());
    reply["pending"] = json!(wallet.pending().is_some());
    Ok(reply.to_string())
}

/// Re-read the chain from block 1 while keeping every address created for this
/// wallet. Refused if the state cannot be loaded or while a payment is pending.
fn rescan(json: &str) -> Result<String, String> {
    let request = Request::parse(json)?;
    let profile = request.profile()?;
    let requested = request.requested_addresses()?;
    let _lock = state_lock();
    let (_, seed) = request.account()?;
    let path = request.state_path()?;
    let wallet = load_with(&path, &seed, profile, request.birth.unwrap_or(1), requested)?;
    if wallet.pending().is_some() {
        return Err("cannot rescan while a payment is pending".into());
    }
    let count = wallet.addresses().max(requested.unwrap_or(1));
    let fresh = new_wallet(profile, 1, Some(count))?;
    save(&path, &seed, &fresh)?;
    Ok(status_with_peers(&fresh, &request)?.to_string())
}

/// Páginas que la app trajo por HTTPS, en orden desde `next`.
fn add_pages(json: &str) -> Result<String, String> {
    let request = Request::parse(json)?;
    let profile = request.profile()?;
    let requested = request.requested_addresses()?;
    let _lock = state_lock();
    let (_, seed) = request.account()?;
    let path = request.state_path()?;
    let mut wallet = load_with(&path, &seed, profile, request.birth.unwrap_or(1), requested)?;
    let accounts = accounts(&seed, profile, &wallet)?;
    for page in &request.pages_hex {
        let bytes = hex::decode(page).map_err(|_| "pagina en hex invalida")?;
        let page = ScanPage2::decode(&bytes).map_err(err)?;
        if page.from != wallet.next() {
            // Un cambio de rama hizo volver a la billetera: lo que sigue ya no encaja.
            break;
        }
        wallet.add_page_for(&accounts, &page).map_err(err)?;
    }
    save(&path, &seed, &wallet)?;
    Ok(status_with_peers(&wallet, &request)?.to_string())
}

// ── Checkpoints ──────────────────────────────────────────────────────────────

/// El bloque 1 que firman los checkpoints de `profile`. Solo la mainnet firma
/// el suyo (`checkpoint_authority::signs_genesis`): el que el nodo trae
/// compilado desde el génesis y, antes, en un ensayo, el hash del bloque 1 del
/// ensayo en `ZOKA_CHECKPOINT_GENESIS`. Una app de ensayo la pone con
/// `android.system.Os.setenv` antes de la primera llamada al motor; con el
/// génesis compilado se ignora. La testnet no firma ninguno: `None`.
fn checkpoint_genesis(profile: Profile) -> Option<String> {
    if !checkpoint_authority::signs_genesis(profile.chain_id) {
        return None;
    }
    if let Some(genesis) = checkpoint_authority::compiled_genesis(profile.chain_id) {
        return Some(genesis.to_string());
    }
    std::env::var(AUTHORITY_GENESIS_ENV)
        .ok()
        .map(|value| value.trim().to_ascii_lowercase())
        .filter(|value| !value.is_empty())
}

/// Un checkpoint de `profile` con la firma verificada: su altura y su hash.
/// En la testnet, lo de siempre (`stark_mobile::verify_checkpoint`). En la
/// mainnet, atado a su génesis (`stark_mobile::verify_checkpoint_on`): uno
/// firmado sobre otro bloque 1, como el de un ensayo, no vale; sin génesis
/// conocido no vale ninguno.
fn verify_checkpoint(checkpoint: &SignedCheckpoint, profile: Profile) -> Result<(u32, String), String> {
    if !checkpoint_authority::signs_genesis(profile.chain_id) {
        return stark_mobile::verify_checkpoint(checkpoint, profile);
    }
    let genesis = checkpoint_genesis(profile).ok_or_else(|| {
        format!(
            "the mainnet's checkpoints sign its block 1, which this build does not know yet \
             (a rehearsal gives it in {AUTHORITY_GENESIS_ENV})"
        )
    })?;
    stark_mobile::verify_checkpoint_on(checkpoint, profile, Some(&genesis))
}

/// El último checkpoint que tiene el par, verificado con [`verify_checkpoint`].
/// Lo mismo que `stark_mobile::checkpoint`, con el génesis en la mainnet.
async fn latest_checkpoint(client: &mut Client, profile: Profile) -> Result<Option<(u32, String)>, String> {
    match client.checkpoint().await? {
        Some(checkpoint) => verify_checkpoint(&checkpoint, profile).map(Some),
        None => Ok(None),
    }
}

/// Páginas pedidas por P2P (directo o por Tor) a una semilla, hasta
/// [`PAGES_PER_CALL`]. De paso, el nodo comparte los pares que conoce. La
/// respuesta suma `peers`: cuántos conoce la app.
///
/// Bug bounty (ZB-KP32RG): el motor liviano le cree a quien le sirve las
/// páginas y el checkpoint, y antes podía ser cualquier nodo aprendido, que
/// así mostraba un cobro que no existe. La cadena se lee solo de las
/// semillas, con su clave ML-DSA fija en la app. Los pares aprendidos siguen
/// para lo que la billetera comprueba sola: mandar un pago y resolver una
/// dirección corta.
fn sync(json: &str) -> Result<String, String> {
    let request = Request::parse(json)?;
    let profile = request.profile()?;
    let route = request.route()?;
    let requested = request.requested_addresses()?;
    let _lock = state_lock();
    let (_, seed) = request.account()?;
    let path = request.state_path()?;
    let mut wallet = load_with(&path, &seed, profile, request.birth.unwrap_or(1), requested)?;
    let accounts = accounts(&seed, profile, &wallet)?;
    let seeds = stark_mobile::builtin_seeds(profile)?;
    let peers_path = peers_path(&request)?;
    let mut peers = load_peers(peers_path.as_deref(), profile);
    let outcome: Result<(), String> = runtime()?.block_on(async {
        let mut client = stark_mobile::connect(&seeds, route).await?;
        stark_mobile::learn_from(&mut client, &mut peers, &seeds).await;
        let step: Result<(), String> = async {
            for _ in 0..PAGES_PER_CALL {
                let page = stark_mobile::page(&mut client, wallet.next()).await?;
                let empty = page.blocks.is_empty();
                wallet.add_page_for(&accounts, &page).map_err(err)?;
                if empty || wallet.in_sync() {
                    break;
                }
            }
            // La cadena leída contra el último checkpoint del equipo.
            match latest_checkpoint(&mut client, profile).await {
                Ok(Some((height, hash))) => wallet.confirm_checkpoint(height, &hash).map(|_| ()).map_err(err),
                Ok(None) => Ok(()),
                Err(reason) => Err(format!("checkpoint: {reason}")),
            }
        }
        .await;
        client.close().await;
        step
    });
    save_peers(peers_path.as_deref(), &peers);
    // Lo leído hasta un error también vale.
    save(&path, &seed, &wallet)?;
    outcome?;
    let mut reply = status(&wallet);
    reply["peers"] = json!(peers.len());
    Ok(reply.to_string())
}

/// Un checkpoint traído por HTTPS (`/checkpoint`): se verifica su firma acá y
/// se confirma contra lo leído. Si no coincide, la billetera vuelve a empezar.
fn confirm_checkpoint(json: &str) -> Result<String, String> {
    let request = Request::parse(json)?;
    let profile = request.profile()?;
    let checkpoint: SignedCheckpoint =
        serde_json::from_value(request.checkpoint.clone().ok_or("falta checkpoint")?)
            .map_err(|e| format!("checkpoint invalido: {e}"))?;
    let (height, hash) = verify_checkpoint(&checkpoint, profile)?;
    let requested = request.requested_addresses()?;
    let _lock = state_lock();
    let (_, seed) = request.account()?;
    let path = request.state_path()?;
    let mut wallet = load_with(&path, &seed, profile, request.birth.unwrap_or(1), requested)?;
    let confirmed = wallet.confirm_checkpoint(height, &hash).map_err(err);
    save(&path, &seed, &wallet)?;
    confirmed?;
    Ok(status_with_peers(&wallet, &request)?.to_string())
}

fn quote(json: &str) -> Result<String, String> {
    let request = Request::parse(json)?;
    let requested = request.requested_addresses()?;
    let _lock = state_lock();
    let (_, seed) = request.account()?;
    let wallet = load_with(&request.state_path()?, &seed, request.profile()?, 1, requested)?;
    let amount = request.amount_atoms.ok_or("falta amount_atoms")?;
    let balance = wallet.balance();
    Ok(match wallet.quote_multi(amount) {
        Ok(q) => {
            let mut reply = json!({
                "enough": true,
                "fee_atoms": q.fee_atoms,
                "fee": zka(q.fee_atoms),
                "inputs": q.inputs,
                "transactions": q.transactions,
                "tx_fees_atoms": q.tx_fees_atoms,
                "max_sendable_atoms": balance.max_sendable_atoms,
                "max_sendable_all_atoms": balance.max_sendable_all_atoms,
                "max_sendable_all_txs": balance.max_sendable_all_txs,
                "spendable_notes": balance.spendable_notes,
            });
            if q.transactions > 1 {
                reply["note"] = format!(
                    "splits automatically into {} transactions (up to 8 notes each)",
                    q.transactions
                )
                .into();
            }
            reply
        }
        Err(reason) => json!({
            "enough": false,
            "reason": reason.to_string(),
            // Lo que costaría con una sola entrada, para mostrar algo.
            "fee_atoms": conventional_fee(1, 2),
            "max_sendable_atoms": balance.max_sendable_atoms,
            "max_sendable_all_atoms": balance.max_sendable_all_atoms,
            "max_sendable_all_txs": balance.max_sendable_all_txs,
            "spendable_notes": balance.spendable_notes,
        }),
    }
    .to_string())
}

/// La dirección completa de `text`: ella misma, o la que el directorio de
/// la red tiene para una corta o la corta de una integrada (comprobada contra
/// la corta).
async fn recipient(
    text: &str,
    profile: Profile,
    client: &mut zoka::quantic::stark_net::Client,
) -> Result<Address, String> {
    let text = text.trim();
    if let Ok(full) = Address::decode(text, profile.network) {
        return Ok(full);
    }
    let short = match IntegratedAddress::decode(text, profile.network) {
        Ok(integrated) => integrated.short,
        Err(_) => ShortAddress::decode(text, profile.network)
            .map_err(|_| "no es una direccion de esta red, ni completa ni corta".to_string())?,
    };
    stark_mobile::resolve(client, &short, profile.network)
        .await?
        .ok_or_else(|| {
            "la red no conoce esa direccion corta: pedi la completa o que la publiquen".to_string()
        })
}

/// Armar, probar (minutos en un teléfono lento: llamarla en segundo plano) y
/// mandar un pago. Si la conexión se corta en el camino, la misma transacción
/// sale otra vez por otro nodo (`stark_mobile::deliver`). Sus notas quedan
/// reservadas hasta que se mine o venza, salvo que ningún nodo haya
/// contestado: en ese caso no salió del teléfono y se liberan.
fn send(json: &str) -> Result<String, String> {
    let request = Request::parse(json)?;
    let profile = request.profile()?;
    let route = request.route()?;
    let amount = request.amount_atoms.filter(|a| *a > 0).ok_or("el monto tiene que ser positivo")?;
    let mut memo = request.memo.clone().unwrap_or_default();
    if memo.len() > MEMO_BYTES {
        return Err("el memo pasa de 512 bytes".into());
    }
    let to_text = request.to.clone().ok_or("falta el destinatario")?;
    // A una integrada (la de un exchange), el memo empieza con su código de
    // cliente: se arma antes de conectarse, así un memo largo falla rápido.
    let tag = IntegratedAddress::decode(to_text.trim(), profile.network)
        .ok()
        .map(|integrated| integrated.tag);
    if let Some(tag) = tag {
        memo = tag_memo(tag, &memo)
            .map_err(|_| "con el codigo de cliente de esa direccion, el memo pasa de 512 bytes".to_string())?;
    }
    let _lock = state_lock();
    let _sending = Sending;
    SEND_PHASE.store(1, Ordering::Relaxed);
    let (_, seed) = request.account()?;
    let path = request.state_path()?;
    let mut wallet = load_with(&path, &seed, profile, 1, request.requested_addresses()?)?;
    let seeds = stark_mobile::builtin_seeds(profile)?;
    let peers_path = peers_path(&request)?;
    let mut peers = load_peers(peers_path.as_deref(), profile);
    let rt = runtime()?;
    let to = rt.block_on(async {
        let (mut client, peer_id) = stark_mobile::connect_peer(&mut peers, &seeds, route).await?;
        let to = recipient(&to_text, profile, &mut client).await;
        client.close().await;
        if to.is_ok() {
            peers.mark_answered(peer_id);
        }
        to
    });
    save_peers(peers_path.as_deref(), &peers);
    let to = to?;
    let wallet_accounts = accounts(&seed, profile, &wallet)?;
    let plans = wallet
        .plan_multi_for(&wallet_accounts, to, amount, memo.as_bytes())
        .map_err(err)?;
    let total_txs = plans.len();
    SEND_TOTAL.store(total_txs as u32, Ordering::Relaxed);
    configure_mobile_prover_runtime();
    let mut txids: Vec<String> = Vec::with_capacity(total_txs);
    let mut total_fee: u64 = 0;
    let mut total_ms: u64 = 0;
    let mut last_expiry: u32 = 0;
    for (index, plan) in plans.into_iter().enumerate() {
        let step = (index + 1) as u32;
        SEND_STEP.store(step, Ordering::Relaxed);
        let fee = plan.fee;
        let expiry = plan.expiry;
        last_expiry = expiry;
        SEND_PHASE.store(2, Ordering::Relaxed);
        let started = std::time::Instant::now();
        let step_accounts = accounts(&seed, profile, &wallet)?;
        let tx = std::thread::Builder::new()
            .name("zoka-stark-prover".into())
            .stack_size(PROVER_STACK)
            .spawn(move || plan.prove_for(&step_accounts))
            .map_err(err)?
            .join()
            .map_err(|_| "la prueba entro en panico")?
            .map_err(|reason| {
                if txids.is_empty() {
                    err(reason)
                } else {
                    format!(
                        "enviadas {} de {total_txs} transacciones ({}) antes de fallar el paso {step}: {}",
                        txids.len(),
                        txids.join(", "),
                        err(reason)
                    )
                }
            })?;
        total_ms = total_ms.saturating_add(started.elapsed().as_millis() as u64);
        wallet.reserve(&tx).map_err(err)?;
        save(&path, &seed, &wallet)?;
        SEND_PHASE.store(3, Ordering::Relaxed);
        let sent = rt.block_on(stark_mobile::deliver(&mut peers, &seeds, route, &tx));
        save_peers(peers_path.as_deref(), &peers);
        match sent {
            Ok(txid) => {
                txids.push(hex::encode(txid));
                total_fee = total_fee.saturating_add(fee);
            }
            Err(undelivered) => {
                let prefix = if txids.is_empty() {
                    String::new()
                } else {
                    format!(
                        "enviadas {} de {total_txs} transacciones ({}); el paso {step} ",
                        txids.len(),
                        txids.join(", ")
                    )
                };
                return Err(match undelivered {
                    // Ningún nodo contestó: nada salió del teléfono.
                    Undelivered::NotSent(reason) => {
                        wallet.release_txid(&tx.txid());
                        save(&path, &seed, &wallet)?;
                        format!("{prefix}no se pudo conectar con la red ({reason}); el pago no salio y su saldo sigue disponible")
                    }
                    // Pudo haber llegado, aunque un nodo diga que no: liberar
                    // las notas dejaría pagar dos veces (bug bounty ZB-HXWB19,
                    // 26/12/2026).
                    Undelivered::Unconfirmed(reason) => {
                        format!("{prefix}no se pudo confirmar el envio ({reason}); el pago queda reservado hasta la altura {expiry}")
                    }
                });
            }
        }
    }
    let primary = txids.first().cloned().unwrap_or_default();
    Ok(json!({
        "txid": primary,
        "txids": txids,
        "transactions": txids.len(),
        "amount_atoms": amount,
        "fee_atoms": total_fee,
        "expiry": last_expiry,
        "proving_ms": total_ms,
        "tag": tag.map(|tag| tag.to_string()),
    })
    .to_string())
}

fn resolve(json: &str) -> Result<String, String> {
    let request = Request::parse(json)?;
    let profile = request.profile()?;
    let short = ShortAddress::decode(request.address.as_deref().ok_or("falta address")?.trim(), profile.network)
        .map_err(|_| "no es una direccion corta de esta red".to_string())?;
    let seeds = stark_mobile::builtin_seeds(profile)?;
    let peers_path = peers_path(&request)?;
    let mut peers = load_peers(peers_path.as_deref(), profile);
    let route = request.route()?;
    let found = runtime()?.block_on(async {
        let (mut client, peer_id) = stark_mobile::connect_peer(&mut peers, &seeds, route).await?;
        let found = stark_mobile::resolve(&mut client, &short, profile.network).await;
        client.close().await;
        match &found {
            Ok(_) => peers.mark_answered(peer_id),
            Err(_) => peers.mark_failed(peer_id),
        }
        found
    });
    save_peers(peers_path.as_deref(), &peers);
    let found = found?;
    Ok(match found {
        Some(full) => json!({ "address": full.encode().map_err(err)? }),
        None => json!({ "address": null }),
    }
    .to_string())
}

fn publish(json: &str) -> Result<String, String> {
    let request = Request::parse(json)?;
    let profile = request.profile()?;
    let (_, seed) = request.account()?;
    if request.index >= zoka::quantic::stark::protocol::light::MAX_ADDRESSES {
        return Err("una billetera tiene hasta ocho direcciones".into());
    }
    let account = Account::from_seed(&seed, profile.network, request.index).map_err(err)?;
    let seeds = stark_mobile::builtin_seeds(profile)?;
    let peers_path = peers_path(&request)?;
    let mut peers = load_peers(peers_path.as_deref(), profile);
    let route = request.route()?;
    let published = runtime()?.block_on(async {
        let (mut client, peer_id) = stark_mobile::connect_peer(&mut peers, &seeds, route).await?;
        // Una vez por semana también: si la semilla ya la tiene, alcanza con
        // preguntar (cuenta como uso); el sello se calcula solo si no la tiene.
        let published = stark_mobile::keep_published(&mut client, &account.address()).await;
        client.close().await;
        match &published {
            Ok(_) => peers.mark_answered(peer_id),
            Err(_) => peers.mark_failed(peer_id),
        }
        published
    });
    save_peers(peers_path.as_deref(), &peers);
    let published = published?;
    Ok(json!({ "published": published }).to_string())
}

// ── JNI: clase com.zoka.zkapriv.network.nativebridge.ZokaStark ──────────────

#[no_mangle]
pub extern "system" fn Java_com_zoka_zkapriv_network_nativebridge_ZokaStark_sendPhase0(
    _env: JNIEnv,
    _class: JClass,
) -> jni::sys::jint {
    SEND_PHASE.load(Ordering::Relaxed) as jni::sys::jint
}

#[no_mangle]
pub extern "system" fn Java_com_zoka_zkapriv_network_nativebridge_ZokaStark_sendStep0(
    _env: JNIEnv,
    _class: JClass,
) -> jni::sys::jint {
    SEND_STEP.load(Ordering::Relaxed) as jni::sys::jint
}

#[no_mangle]
pub extern "system" fn Java_com_zoka_zkapriv_network_nativebridge_ZokaStark_sendTotal0(
    _env: JNIEnv,
    _class: JClass,
) -> jni::sys::jint {
    SEND_TOTAL.load(Ordering::Relaxed) as jni::sys::jint
}

macro_rules! jni_json {
    ($name:ident, $what:literal, $f:path) => {
        #[no_mangle]
        pub extern "system" fn $name(mut env: JNIEnv, _class: JClass, request: JString) -> jstring {
            responder_json(&mut env, request, $what, $f)
        }
    };
}

jni_json!(Java_com_zoka_zkapriv_network_nativebridge_ZokaStark_walletInfo0, "la billetera entro en panico", wallet_info);
jni_json!(Java_com_zoka_zkapriv_network_nativebridge_ZokaStark_viewKey0, "la clave de vista entro en panico", view_key);
jni_json!(Java_com_zoka_zkapriv_network_nativebridge_ZokaStark_checkAddress0, "el chequeo de direccion entro en panico", check_address);
jni_json!(Java_com_zoka_zkapriv_network_nativebridge_ZokaStark_status0, "el estado entro en panico", wallet_status);
jni_json!(Java_com_zoka_zkapriv_network_nativebridge_ZokaStark_addPages0, "las paginas entraron en panico", add_pages);
jni_json!(Java_com_zoka_zkapriv_network_nativebridge_ZokaStark_sync0, "la sincronizacion entro en panico", sync);
jni_json!(Java_com_zoka_zkapriv_network_nativebridge_ZokaStark_quote0, "la comision entro en panico", quote);
jni_json!(Java_com_zoka_zkapriv_network_nativebridge_ZokaStark_confirmCheckpoint0, "el checkpoint entro en panico", confirm_checkpoint);
jni_json!(Java_com_zoka_zkapriv_network_nativebridge_ZokaStark_send0, "el envio entro en panico", send);
jni_json!(Java_com_zoka_zkapriv_network_nativebridge_ZokaStark_resolve0, "la direccion corta entro en panico", resolve);
jni_json!(Java_com_zoka_zkapriv_network_nativebridge_ZokaStark_publish0, "publicar la direccion entro en panico", publish);
jni_json!(Java_com_zoka_zkapriv_network_nativebridge_ZokaStark_addresses0, "las direcciones entraron en panico", addresses);
jni_json!(Java_com_zoka_zkapriv_network_nativebridge_ZokaStark_addAddress0, "la direccion nueva entro en panico", add_address);
jni_json!(Java_com_zoka_zkapriv_network_nativebridge_ZokaStark_rescan0, "la relectura entro en panico", rescan);

/// `{"phrase": "..."}`: 24 palabras nuevas, de la entropía del sistema.
#[no_mangle]
pub extern "system" fn Java_com_zoka_zkapriv_network_nativebridge_ZokaStark_newPhrase0(
    mut env: JNIEnv,
    _class: JClass,
) -> jstring {
    let response = new_phrase().unwrap_or_else(|e| json!({ "error": e }).to_string());
    super::java_string(&mut env, response)
}

#[cfg(test)]
mod tests {
    use super::*;

    const PHRASE: &str = "abandon abandon abandon abandon abandon abandon abandon abandon abandon abandon abandon abandon abandon abandon abandon abandon abandon abandon abandon abandon abandon abandon abandon art";

    #[test]
    fn view_key_scopes_are_explicit_and_legacy_clients_keep_the_full_key() {
        let account = Account::from_seed(&[0; 32], Profile::TESTNET.network, 0).unwrap();
        let incoming: Value = serde_json::from_str(&view_key(&json!({
            "phrase": PHRASE, "view_key_kind": "incoming"
        }).to_string()).unwrap()).unwrap();
        assert_eq!(incoming["kind"], "incoming");
        assert_eq!(incoming["view_key"], account.incoming_view_key().unwrap().encode());
        assert!(incoming["view_key"].as_str().unwrap().starts_with("zqtestviewin2"));

        let full: Value = serde_json::from_str(&view_key(&json!({
            "phrase": PHRASE, "view_key_kind": "full"
        }).to_string()).unwrap()).unwrap();
        let legacy: Value = serde_json::from_str(&view_key(&json!({
            "phrase": PHRASE
        }).to_string()).unwrap()).unwrap();
        assert_eq!(full, legacy);
        assert_eq!(full["kind"], "full");
        assert_eq!(full["view_key"], account.view_key().unwrap().encode());
        assert_ne!(incoming["view_key"], full["view_key"]);
        // Un alcance desconocido no se convierte silenciosamente en el completo.
        assert!(view_key(&json!({"phrase": PHRASE, "view_key_kind": "unknown"}).to_string()).is_err());
        assert!(view_key(&json!({"phrase": PHRASE, "view_key_kind": true}).to_string()).is_err());
    }

    #[test]
    fn the_phrase_gives_the_zsilent_wallet() {
        let seed = seed_of(PHRASE).unwrap();
        assert_eq!(*seed, [0u8; 32]);
        assert!(seed_of("abandon abandon abandon abandon abandon abandon abandon abandon abandon abandon abandon about").is_err());
        let info: Value = serde_json::from_str(&wallet_info(&json!({"phrase": PHRASE}).to_string()).unwrap()).unwrap();
        let account = Account::from_seed(&[0; 32], Profile::TESTNET.network, 0).unwrap();
        assert_eq!(info["address"], account.address().encode().unwrap());
        assert_eq!(info["short"], account.address().short().unwrap());
        let fresh: Value = serde_json::from_str(&new_phrase().unwrap()).unwrap();
        assert_eq!(fresh["phrase"].as_str().unwrap().split(' ').count(), 24);
        let checked: Value = serde_json::from_str(
            &check_address(&json!({"address": info["short"]}).to_string()).unwrap(),
        )
        .unwrap();
        assert_eq!(checked["kind"], "short");
        assert_eq!(checked["short"], info["short"]);
        // La completa también trae su corta: de ella sale el Zoka ID.
        let full: Value = serde_json::from_str(
            &check_address(&json!({"address": info["address"]}).to_string()).unwrap(),
        )
        .unwrap();
        assert_eq!(full["kind"], "full");
        assert_eq!(full["short"], info["short"]);
        // En la testnet el Zoka ID sale de la corta, como siempre.
        assert_eq!(checked["zoka_id_input"], info["short"]);
        assert_eq!(full["zoka_id_input"], info["short"]);
    }

    /// Los vectores fijos de la mainnet (`zoka-pq-pool`, integrated.rs): una
    /// sola dirección pública ZQ de 63 caracteres, con el código adentro. El
    /// Zoka ID se calcula sobre la dirección entera, código incluido.
    #[test]
    fn a_mainnet_address_keeps_its_customer_code_in_the_zoka_id() {
        let plain = "ZQ2ywrjCmqnKp8qSKRny1NtswTYki31scU9nqPJCKZuvzHvpP4AHbwYzSNheS9c";
        let tagged = "ZQ2ywrjCmqnKp8qSKRny1NtswTYki31scU9nqPJCKZuvzHvpP4AHbwYzX6arr8v";
        let check = |address: &str, network: &str| -> Value {
            serde_json::from_str(&check_address(&json!({"address": address, "network": network}).to_string()).unwrap())
                .unwrap()
        };
        let own = check(plain, "mainnet");
        assert_eq!(own["kind"], "short");
        assert_eq!(own["zoka_id_input"], plain);
        let deposit = check(tagged, "mainnet");
        assert_eq!(
            deposit,
            json!({"valid": true, "kind": "integrated", "short": plain, "tag": "42", "zoka_id_input": tagged})
        );
        // Una app de la testnet no la acepta.
        assert_eq!(check(plain, "testnet")["valid"], false);
    }

    /// El vector fijo del nodo (`zoka-pq-pool`, integrated.rs): la corta de
    /// testnet de la semilla de prueba 2 con el código de cliente 42.
    #[test]
    fn an_exchange_address_gives_its_short_address_and_customer_code() {
        let short = "zqtest22m1iDEYKpaemBFZMVj2k1SAzEV9BGL1uFXRZVABUrvAYuHQRbj";
        let integrated = "zqtesti23jYjdoHfKWvz5DDUPwYYXACN7eAWX8qdEVQRw5uAGAeCskj7rGtZtrKFb16E2";
        let checked: Value =
            serde_json::from_str(&check_address(&json!({ "address": integrated }).to_string()).unwrap()).unwrap();
        assert_eq!(
            checked,
            json!({"valid": true, "kind": "integrated", "short": short, "tag": "42", "zoka_id_input": short})
        );
        let other: Value = serde_json::from_str(
            &check_address(&json!({ "address": integrated.replace("zqtesti2", "zqi2") }).to_string()).unwrap(),
        )
        .unwrap();
        assert_eq!(other["valid"], false);
        assert_eq!(tag_memo(42, "hola").unwrap(), "zoka-tag:42\nhola");
    }

    /// Un par aprendido que contestó hace poco no sirve la cadena: sin
    /// semillas (regtest no trae ninguna), leer falla antes de marcarle.
    #[test]
    fn the_chain_is_never_read_from_a_learned_peer() {
        let dir = temp_dir("stark-solo-semillas");
        let mut peer = stark_mobile::builtin_seeds(Profile::TESTNET).unwrap().remove(0);
        peer.chain_id = Profile::REGTEST.chain_id.into();
        let id = peer.endpoint_addr.id;
        let mut peers = PhonePeers::new(Profile::REGTEST);
        peers.learn(vec![peer], &[]);
        peers.mark_answered(id);
        assert_eq!(peers.len(), 1);
        let path = dir.join(format!("peers-{}.json", Profile::REGTEST.chain_id));
        save_peers(Some(&path), &peers);
        let request = json!({"phrase": PHRASE, "network": "regtest", "state_dir": dir.to_str().unwrap()});
        assert_eq!(sync(&request.to_string()).unwrap_err(), "no seed to dial");
        assert_eq!(load_peers(Some(&path), Profile::REGTEST).len(), 1);
        let _ = fs::remove_dir_all(dir);
    }

    #[test]
    fn the_state_is_sealed_with_the_seed() {
        let dir = temp_dir("stark-state");
        let path = dir.join("state.bin");
        let wallet = LightWallet::new(Profile::TESTNET.network, 7).unwrap();
        save(&path, &[1; 32], &wallet).unwrap();
        assert!(!path.with_extension("tmp").exists(), "durable save leaves no temp file");
        let back = load(&path, &[1; 32], Profile::TESTNET, 1).unwrap();
        assert_eq!(back.next(), 1);
        assert!(load(&path, &[2; 32], Profile::TESTNET, 1).is_err(), "another seed opens nothing");
        let fresh = load(&dir.join("missing.bin"), &[1; 32], Profile::TESTNET, 9).unwrap();
        assert_eq!(fresh.height(), 0);
        // A state of an older format is a stale cache: the wallet reads again.
        fs::write(dir.join("old.bin"), b"ZKLW2\0older bytes of another layout").unwrap();
        assert_eq!(load(&dir.join("old.bin"), &[1; 32], Profile::TESTNET, 1).unwrap().height(), 0);
        fs::write(dir.join("junk.bin"), b"not a wallet state at all").unwrap();
        assert!(load(&dir.join("junk.bin"), &[1; 32], Profile::TESTNET, 1).is_err());
        let _ = fs::remove_dir_all(dir);
    }

    #[test]
    fn corrupted_or_unknown_states_are_refused_while_known_older_formats_reset() {
        let dir = temp_dir("stark-corrupt");
        let seed = [3u8; 32];

        // Undecodable plaintext that is not a known older format (1..=3) is refused.
        for (name, plain) in [
            ("empty.bin", &[][..]),
            ("zero.bin", &[0u8, 1, 2][..]),
            ("bad-v4.bin", &[4u8, 0xff, 0xff][..]),
            ("bad-v5.bin", &[5u8, 0xff, 0xff][..]),
            ("future-v99.bin", &[99u8, 1, 2][..]),
        ] {
            let path = dir.join(name);
            let sealed = seal_state(&seed, Profile::TESTNET.network, plain).unwrap();
            fs::write(&path, &sealed).unwrap();
            let err = load(&path, &seed, Profile::TESTNET, 1).err().expect("corrupted state must fail");
            assert!(err.contains("refusing to reset"), "{name}: {err}");
            assert_eq!(fs::read(&path).unwrap(), sealed, "{name} must not be overwritten");
        }

        // Known older LightWallet formats (1..=3) reset cleanly.
        for old_format in 1u8..=3u8 {
            let path = dir.join(format!("older-{old_format}.bin"));
            let sealed = seal_state(&seed, Profile::TESTNET.network, &[old_format, 9, 8]).unwrap();
            fs::write(&path, &sealed).unwrap();
            assert_eq!(load(&path, &seed, Profile::TESTNET, 1).unwrap().height(), 0);
        }

        // Truncated current header and unknown future header are refused.
        let truncated = dir.join("truncated.bin");
        fs::write(&truncated, [STATE_MAGIC.as_slice(), &[1, 2, 3]].concat()).unwrap();
        assert!(load(&truncated, &seed, Profile::TESTNET, 1).is_err());

        let future_header = dir.join("future-header.bin");
        fs::write(&future_header, b"ZKLW4\0some future state bytes").unwrap();
        assert!(load(&future_header, &seed, Profile::TESTNET, 1).is_err());

        // Tampered ciphertext is refused.
        let tampered = dir.join("tampered.bin");
        let wallet = LightWallet::new(Profile::TESTNET.network, 1).unwrap();
        save(&tampered, &seed, &wallet).unwrap();
        let mut bytes = fs::read(&tampered).unwrap();
        let last = bytes.len() - 1;
        bytes[last] ^= 0x01;
        fs::write(&tampered, &bytes).unwrap();
        assert!(load(&tampered, &seed, Profile::TESTNET, 1).is_err());

        let _ = fs::remove_dir_all(dir);
    }

    /// Una dirección más de la misma frase, guardada en el estado: la lista
    /// la trae después de la principal, y no pasan de ocho.
    #[test]
    fn a_second_address_is_kept_in_the_state() {
        let dir = std::env::temp_dir().join(format!("zkapriv-addresses-{}", std::process::id()));
        let _ = fs::remove_dir_all(&dir);
        fs::create_dir_all(&dir).unwrap();
        let request = json!({"phrase": PHRASE, "network": "testnet", "state_dir": dir.to_str().unwrap()})
            .to_string();
        let first: Value = serde_json::from_str(&addresses(&request).unwrap()).unwrap();
        assert_eq!(first["addresses"].as_array().unwrap().len(), 1);
        let added: Value = serde_json::from_str(&add_address(&request).unwrap()).unwrap();
        assert_eq!(added["index"], 1);
        let both: Value = serde_json::from_str(&addresses(&request).unwrap()).unwrap();
        let list = both["addresses"].as_array().unwrap();
        assert_eq!(list.len(), 2);
        assert_eq!(list[0], first["addresses"][0]);
        assert_eq!(list[1]["address"], added["address"]);
        assert_ne!(list[0]["address"], list[1]["address"]);
        for _ in 2..zoka::quantic::stark::protocol::light::MAX_ADDRESSES {
            add_address(&request).unwrap();
        }
        assert!(add_address(&request).is_err());
        let _ = fs::remove_dir_all(dir);
    }

    #[test]
    fn restore_address_count_is_opened_before_page_one_and_preserved_on_reset() {
        let dir = temp_dir("restore-addresses");
        let state_dir = dir.to_str().unwrap();
        let req_four = json!({
            "phrase": PHRASE,
            "network": "testnet",
            "state_dir": state_dir,
            "birth": 1,
            "addresses": 4,
        })
        .to_string();
        let status_before: Value = serde_json::from_str(&wallet_status(&req_four).unwrap()).unwrap();
        assert_eq!(status_before["addresses"], 4);
        let list_before: Value = serde_json::from_str(&addresses(&req_four).unwrap()).unwrap();
        assert_eq!(list_before["addresses"].as_array().unwrap().len(), 4);

        // Out-of-range counts are rejected.
        for bad in [0u32, MAX_ADDRESSES + 1] {
            let bad_req = json!({
                "phrase": PHRASE,
                "network": "testnet",
                "state_dir": state_dir,
                "addresses": bad,
            })
            .to_string();
            assert!(wallet_status(&bad_req).is_err());
        }

        // Persisted before the first page via add_pages (empty batch).
        let after_pages: Value = serde_json::from_str(
            &add_pages(&json!({
                "phrase": PHRASE,
                "network": "testnet",
                "state_dir": state_dir,
                "birth": 1,
                "addresses": 4,
                "pages_hex": [],
            }).to_string())
            .unwrap(),
        )
        .unwrap();
        assert_eq!(after_pages["addresses"], 4);

        // Reload without specifying addresses keeps all 4.
        let reloaded: Value = serde_json::from_str(
            &addresses(&json!({"phrase": PHRASE, "network": "testnet", "state_dir": state_dir}).to_string()).unwrap(),
        )
        .unwrap();
        assert_eq!(reloaded["addresses"].as_array().unwrap().len(), 4);

        // An existing unread (height 0) 1-address wallet grows when restored count is higher.
        let unread_dir = temp_dir("unread-addresses");
        let unread_path = unread_dir.join(format!("stark-{}.bin", Profile::TESTNET.chain_id));
        let seed = seed_of(PHRASE).unwrap();
        save(&unread_path, &seed, &LightWallet::new(Profile::TESTNET.network, 1).unwrap()).unwrap();
        let grown = load_with(&unread_path, &seed, Profile::TESTNET, 1, Some(3)).unwrap();
        assert_eq!(grown.addresses(), 3);

        // Rebuilding from a known older format (format 3 or ZKLW2) preserves the requested count.
        let older_path = unread_dir.join("older3.bin");
        fs::write(&older_path, seal_state(&seed, Profile::TESTNET.network, &[3, 1, 2]).unwrap()).unwrap();
        assert_eq!(load_with(&older_path, &seed, Profile::TESTNET, 1, Some(5)).unwrap().addresses(), 5);
        let zklw2_path = unread_dir.join("legacy.bin");
        fs::write(&zklw2_path, b"ZKLW2\0older bytes").unwrap();
        assert_eq!(load_with(&zklw2_path, &seed, Profile::TESTNET, 1, Some(6)).unwrap().addresses(), 6);

        let _ = fs::remove_dir_all(dir);
        let _ = fs::remove_dir_all(unread_dir);
    }

    #[test]
    fn rescan_keeps_addresses_resets_to_block_one_and_refuses_pending_or_corrupt() {
        let dir = temp_dir("rescan");
        let state_dir = dir.to_str().unwrap();
        let path = dir.join(format!("stark-{}.bin", Profile::TESTNET.chain_id));
        let seed = seed_of(PHRASE).unwrap();

        // Multi-address wallet starting at birth 500 rescans from block 1 keeping all 3 addresses.
        let mut initial = LightWallet::new(Profile::TESTNET.network, 500).unwrap();
        initial.set_addresses(3).unwrap();
        save(&path, &seed, &initial).unwrap();
        let req = json!({
            "phrase": PHRASE,
            "network": "testnet",
            "state_dir": state_dir,
        })
        .to_string();
        let reply: Value = serde_json::from_str(&rescan(&req).unwrap()).unwrap();
        assert_eq!(reply["next"], 1);
        assert_eq!(reply["addresses"], 3);
        let reloaded = load(&path, &seed, Profile::TESTNET, 500).unwrap();
        assert_eq!(reloaded.addresses(), 3);
        let reloaded_json = serde_json::to_value(&reloaded).unwrap();
        assert_eq!(reloaded_json["birth"], 1);

        // Rescan refuses when a payment is pending and leaves the file untouched.
        let mut with_pending_json = reloaded_json;
        with_pending_json["pending"] = json!([{
            "txid": vec![7u8; 32],
            "nullifiers": vec![zoka::quantic::stark::protocol::crypto::Digest::ZERO],
            "expiry": 999,
        }]);
        let with_pending: LightWallet = serde_json::from_value(with_pending_json).unwrap();
        save(&path, &seed, &with_pending).unwrap();
        let before = fs::read(&path).unwrap();
        let pending_err = rescan(&req).unwrap_err();
        assert!(pending_err.contains("pending"), "{pending_err}");
        assert_eq!(fs::read(&path).unwrap(), before);

        // Rescan refuses when the saved state is corrupted and leaves it untouched.
        let corrupt = seal_state(&seed, Profile::TESTNET.network, &[5, 0xff, 0xff]).unwrap();
        fs::write(&path, &corrupt).unwrap();
        assert!(rescan(&req).is_err());
        assert_eq!(fs::read(&path).unwrap(), corrupt);

        let _ = fs::remove_dir_all(dir);
    }

    /// A checkpoint of the live testnet (v3), as `/checkpoint` of
    /// api.zokascan.cc gave it on 22/12/2026: signed by two of the three
    /// authority keys (signers 1 and 2, the seeds on node 5.5.0).
    const TESTNET_CHECKPOINT: &str = include_str!("testdata/checkpoint-testnet-v3-29505.json");

    /// The checkpoint tests set the authority and genesis variables, which
    /// every verification reads: one of them at a time.
    fn checkpoint_env() -> std::sync::MutexGuard<'static, ()> {
        static ENV: Mutex<()> = Mutex::new(());
        ENV.lock().unwrap_or_else(|poisoned| poisoned.into_inner())
    }

    /// Sets environment variables for one test and takes them away at the
    /// end, even if it fails.
    struct EnvVars(Vec<&'static str>);
    impl EnvVars {
        fn set(&mut self, name: &'static str, value: &str) {
            std::env::set_var(name, value);
            if !self.0.contains(&name) {
                self.0.push(name);
            }
        }
        fn unset(&mut self, name: &'static str) {
            std::env::remove_var(name);
        }
    }
    impl Drop for EnvVars {
        fn drop(&mut self) {
            for name in &self.0 {
                std::env::remove_var(name);
            }
        }
    }

    fn temp_dir(name: &str) -> PathBuf {
        let dir = std::env::temp_dir().join(format!("zkapriv-{name}-{}", std::process::id()));
        let _ = fs::remove_dir_all(&dir);
        fs::create_dir_all(&dir).unwrap();
        dir
    }

    /// The testnet signs no genesis and verifies what it always did: the real
    /// checkpoint holds through the engine, the bridge and the node's own
    /// function alike, with or without a rehearsal's genesis in the
    /// environment. Changed in any way, it does not.
    #[test]
    fn a_real_testnet_checkpoint_still_verifies_as_before() {
        let _env = checkpoint_env();
        let mut vars = EnvVars(Vec::new());
        let real: SignedCheckpoint = serde_json::from_str(TESTNET_CHECKPOINT).unwrap();
        assert_eq!((real.version, real.chain_id.as_str()), (3, Profile::TESTNET.chain_id));
        let expected = (29505, real.block_hash.clone());
        assert_eq!(stark_mobile::verify_checkpoint(&real, Profile::TESTNET).unwrap(), expected);
        assert_eq!(verify_checkpoint(&real, Profile::TESTNET).unwrap(), expected);
        assert_eq!(checkpoint_genesis(Profile::TESTNET), None);

        // A rehearsal's genesis in the environment changes nothing on the testnet.
        vars.set(AUTHORITY_GENESIS_ENV, &"ab".repeat(32));
        assert_eq!(checkpoint_genesis(Profile::TESTNET), None);
        assert_eq!(verify_checkpoint(&real, Profile::TESTNET).unwrap(), expected);
        vars.unset(AUTHORITY_GENESIS_ENV);

        // Another block, one signature short or relabeled for the mainnet: refused.
        let mut other = real.clone();
        other.block_hash = "0".repeat(64);
        assert!(verify_checkpoint(&other, Profile::TESTNET).is_err());
        let mut partial = real.clone();
        partial.cosignatures.truncate(1);
        assert!(verify_checkpoint(&partial, Profile::TESTNET).is_err());
        let mut mainnet = real.clone();
        mainnet.chain_id = Profile::MAINNET.chain_id.into();
        assert!(verify_checkpoint(&mainnet, Profile::MAINNET).is_err());
        assert!(verify_checkpoint(&real, Profile::MAINNET).is_err(), "another chain");

        // Through the bridge, as the app sends what /checkpoint gave: the
        // signature holds; a wallet that has read nothing yet cannot tell.
        let dir = temp_dir("checkpoint-testnet");
        let request = |checkpoint: &SignedCheckpoint| {
            json!({
                "phrase": PHRASE,
                "network": "testnet",
                "state_dir": dir.to_str().unwrap(),
                "checkpoint": checkpoint,
            })
            .to_string()
        };
        let status: Value = serde_json::from_str(&confirm_checkpoint(&request(&real)).unwrap()).unwrap();
        assert_eq!(status["verified"], 0);
        assert!(confirm_checkpoint(&request(&other)).is_err());
        let _ = fs::remove_dir_all(dir);
    }

    /// On the mainnet a checkpoint signs its block 1. One signed over the
    /// genesis A holds over A only: not over B, not without a genesis, and
    /// the same keys signing without one (as the testnet does) count for
    /// nothing. Before the genesis is fixed, a rehearsal gives its keys and
    /// its block 1 in the environment, as here.
    #[test]
    fn a_mainnet_checkpoint_holds_only_over_its_genesis() {
        if Profile::MAINNET.genesis.is_some() {
            // With the genesis in the binary the variables are ignored: the
            // compiled authority and block 1 are the only ones.
            return;
        }
        let _env = checkpoint_env();
        let mut vars = EnvVars(Vec::new());
        let dir = temp_dir("checkpoint-mainnet");
        let chain = Profile::MAINNET.chain_id;

        // A rehearsal authority: two of three throwaway hybrid keys.
        let mut keys = Vec::new();
        let mut listed = Vec::new();
        for index in 0..3 {
            let ed25519_path = dir.join(format!("authority-{index}.ed25519"));
            let mldsa_path = dir.join(format!("authority-{index}.mldsa"));
            let ed25519 = checkpoint_authority::generate_signing_key(&ed25519_path).unwrap();
            let mldsa65 = zoka::hybrid_signature::generate_mldsa_seed(&mldsa_path).unwrap();
            keys.push(
                zoka::hybrid_signature::HybridSigningKey::from_parts(
                    checkpoint_authority::load_signing_key(&ed25519_path).unwrap(),
                    zoka::hybrid_signature::load_mldsa_seed(&mldsa_path).unwrap().as_slice(),
                )
                .unwrap(),
            );
            listed.push(json!({"label": format!("rehearsal-{index}"), "ed25519": ed25519, "mldsa65": mldsa65}));
        }
        let file = dir.join("authority.json");
        fs::write(
            &file,
            json!({
                "schema": "zoka-quantic-checkpoint-authority-v1",
                "chain_id": chain,
                "threshold": 2,
                "keys": listed,
            })
            .to_string(),
        )
        .unwrap();
        vars.set(checkpoint_authority::AUTHORITY_FILE_ENV, file.to_str().unwrap());

        let genesis_a = "a1".repeat(32);
        let genesis_b = "b2".repeat(32);
        let block = "c3".repeat(32);
        let sign = |genesis: Option<&str>, signers: &[u8]| {
            let mut checkpoint: Option<SignedCheckpoint> = None;
            for &signer in signers {
                let one = SignedCheckpoint::cosign_on_genesis(&keys[signer as usize], signer, chain, genesis, 40, &block);
                match checkpoint.as_mut() {
                    Some(held) => assert!(held.merge(&one)),
                    None => checkpoint = Some(one),
                }
            }
            checkpoint.unwrap()
        };
        let over_a = sign(Some(&genesis_a), &[0, 2]);

        // No genesis known: refused, and the error says how a rehearsal gives it.
        vars.unset(AUTHORITY_GENESIS_ENV);
        assert_eq!(checkpoint_genesis(Profile::MAINNET), None);
        let refused = verify_checkpoint(&over_a, Profile::MAINNET).unwrap_err();
        assert!(refused.contains(AUTHORITY_GENESIS_ENV), "{refused}");

        // Over its own genesis it holds (the variable is read as the node
        // reads it: case and spaces aside).
        vars.set(AUTHORITY_GENESIS_ENV, &format!(" {} ", genesis_a.to_ascii_uppercase()));
        assert_eq!(checkpoint_genesis(Profile::MAINNET), Some(genesis_a.clone()));
        assert_eq!(verify_checkpoint(&over_a, Profile::MAINNET).unwrap(), (40, block.clone()));
        // The node's own function says the same with the genesis given.
        assert!(stark_mobile::verify_checkpoint_on(&over_a, Profile::MAINNET, Some(&genesis_a)).is_ok());
        assert!(stark_mobile::verify_checkpoint_on(&over_a, Profile::MAINNET, Some(&genesis_b)).is_err());
        // Signed without a genesis, as on the testnet, or by one key alone: refused.
        assert!(verify_checkpoint(&sign(None, &[0, 2]), Profile::MAINNET).is_err());
        assert!(verify_checkpoint(&sign(Some(&genesis_a), &[1]), Profile::MAINNET).is_err());
        // The testnet profile never takes a mainnet checkpoint.
        assert!(verify_checkpoint(&over_a, Profile::TESTNET).is_err());

        // Over another genesis (another rehearsal, or the real mainnet): refused.
        vars.set(AUTHORITY_GENESIS_ENV, &genesis_b);
        assert!(verify_checkpoint(&over_a, Profile::MAINNET).is_err());
        assert!(verify_checkpoint(&sign(Some(&genesis_b), &[0, 1]), Profile::MAINNET).is_ok());

        // Through the bridge, as a mainnet build sends it.
        let state = temp_dir("checkpoint-mainnet-state");
        let request = |checkpoint: &SignedCheckpoint| {
            json!({
                "phrase": PHRASE,
                "network": "mainnet",
                "state_dir": state.to_str().unwrap(),
                "checkpoint": checkpoint,
            })
            .to_string()
        };
        assert!(confirm_checkpoint(&request(&over_a)).is_err(), "signed over A, verified over B");
        vars.set(AUTHORITY_GENESIS_ENV, &genesis_a);
        let status: Value = serde_json::from_str(&confirm_checkpoint(&request(&over_a)).unwrap()).unwrap();
        assert_eq!(status["verified"], 0);
        drop(vars);
        let _ = fs::remove_dir_all(state);
        let _ = fs::remove_dir_all(dir);
    }
}
