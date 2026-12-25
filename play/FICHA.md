# Ficha de Google Play: ZKAPriv (com.zoka.zkapriv.mainnet)

Borradores para pegar en Play Console → **Crecimiento → Presencia en Play
Store → Ficha principal de Play Store**. Inglés (en-US) como idioma
predeterminado y español de Latinoamérica (es-419) como traducción. La ficha
describe la app de la mainnet: es la que ven los testers de la prueba cerrada
y la que queda en producción el día L. Las notas de cada versión van aparte
(«Novedades», más abajo).

Límites de Play: título 30 caracteres, descripción corta 80, descripción
completa 4000. Los de acá están contados.

## Inglés (en-US, predeterminado)

**Título** (28):

```text
ZKAPriv: Zoka Quantic Wallet
```

**Descripción corta** (80):

```text
Private payments on Zoka Quantic, proved on your phone. Your keys stay with you.
```

**Descripción completa:**

```text
ZKAPriv is the self-custodial Android wallet of Zoka Quantic, a blockchain with private payments by default and a post-quantum private pool.

PRIVATE BY DEFAULT
• Amounts, senders and recipients are not public on the chain.
• Your phone builds the STARK proof of every payment in seconds. Your 24 recovery words and your keys never leave it.

SELF-CUSTODIAL
• No account, no sign-up, no email. Only you hold your keys.
• The same 24 words open your wallet in ZSilent for Windows, in the web wallet and in ZKAPriv.
• Several wallets in one app, opened with a 6-digit PIN and optional biometrics. Screenshots of the wallet are blocked.

VERIFIED READS
• The wallet reads public block pages and checks them against the block headers and the network's signed checkpoints. A server cannot invent a balance.
• Its requests name block heights, never your addresses.

ADDRESSES AND ZOKA ID
• One public address form, ZQ…, always 63 characters, with a standard QR code.
• Every address has a Zoka ID: a mosaic and a short code, the same in every Zoka wallet and in the ZokaScan explorer. Compare it before you pay.
• Pays exchange deposit addresses and writes the customer code into the encrypted memo.

OPTIONAL TOR
• Tor mode runs an embedded Tor client (Arti) inside the app and never falls back to a direct connection.

VIEW KEYS
• Export a full or an incoming-only view key to show your history, for example to your accountant or in ZokaScan. A view key cannot spend.

POST-QUANTUM BY DESIGN
• Payment proofs are STARKs, built only on hashes. Notes are encrypted with X-Wing (ML-KEM-768 and X25519). Checkpoints carry Ed25519 and ML-DSA-65 signatures together.

OPEN SOURCE
• The code is public at github.com/zoka-network/zkapriv. Every release on GitHub comes with signed checksums.
• Privacy policy: zoka.network/privacy

Keep your 24 words safe and offline. Nobody, not even the Zoka team, can recover them for you.

ZKAPriv does not buy, sell or exchange cryptocurrency, and it never holds funds for you.
```

## Español de Latinoamérica (es-419)

**Título** (23):

```text
ZKAPriv: billetera Zoka
```

**Descripción corta** (79):

```text
Pagos privados en Zoka Quantic con pruebas hechas en el teléfono. Sin custodia.
```

**Descripción completa:**

```text
ZKAPriv es la billetera de Android sin custodia de Zoka Quantic, una cadena de bloques con pagos privados por defecto y un pool privado postcuántico.

PRIVADA POR DEFECTO
• Los montos, los emisores y los destinatarios no son públicos en la cadena.
• El teléfono arma en segundos la prueba STARK de cada pago. Las 24 palabras de recuperación y las claves nunca salen de él.

SIN CUSTODIA
• Sin cuenta, sin registro, sin correo. Las claves son solo de quien usa la billetera.
• Las mismas 24 palabras abren la billetera en ZSilent para Windows, en la billetera web y en ZKAPriv.
• Varias billeteras en una app, con un PIN de 6 dígitos y huella opcional. Las capturas de pantalla de la billetera están bloqueadas.

LECTURAS VERIFICADAS
• La billetera lee páginas públicas de bloques y las compara con los encabezados de bloque y con los checkpoints firmados de la red. Un servidor no puede inventar un saldo.
• Sus pedidos nombran alturas de bloque, nunca direcciones.

DIRECCIONES Y ZOKA ID
• Una sola forma de dirección pública, ZQ…, siempre de 63 caracteres, con un código QR común.
• Cada dirección tiene su Zoka ID: un mosaico y un código corto, los mismos en todas las billeteras de Zoka y en el explorador ZokaScan. Conviene compararlo antes de pagar.
• Paga direcciones de depósito de exchanges y escribe el código de cliente en el memo cifrado.

TOR OPCIONAL
• El modo Tor usa un cliente Tor integrado (Arti) dentro de la app y nunca vuelve a una conexión directa.

CLAVES DE VISTA
• Se puede exportar una clave de vista completa o solo de entradas para mostrar el historial, por ejemplo a un contador o en ZokaScan. Una clave de vista no puede gastar.

POSTCUÁNTICA DESDE EL DISEÑO
• Las pruebas de pago son STARK, hechas solo con funciones hash. Las notas se cifran con X-Wing (ML-KEM-768 y X25519). Los checkpoints llevan firmas Ed25519 y ML-DSA-65 juntas.

CÓDIGO ABIERTO
• El código es público en github.com/zoka-network/zkapriv. Cada versión en GitHub trae sumas de verificación firmadas.
• Política de privacidad: zoka.network/privacy

Las 24 palabras se guardan en un lugar seguro y sin conexión. Nadie, ni siquiera el equipo de Zoka, puede recuperarlas.

ZKAPriv no compra, no vende ni intercambia criptomonedas, y nunca guarda fondos de nadie.
```

## Novedades (notas de cada versión)

**Prueba cerrada (versión `4.2.4-preview`, «ZKAPriv Preview»):**

```text
<en-US>
Closed test. This version runs on the Zoka Quantic Testnet, whose coins have no value: get test coins at faucet.zoka.network. At the mainnet launch an update turns it into the mainnet app, which starts clean; the same 24 words open the same wallet there.
</en-US>
<es-419>
Prueba cerrada. Esta versión usa la Zoka Quantic Testnet, cuyas monedas no tienen valor: hay monedas de prueba en faucet.zoka.network. En el lanzamiento de la mainnet, una actualización la convierte en la app de la mainnet, que arranca limpia; las mismas 24 palabras abren ahí la misma billetera.
</es-419>
```

**Día L (la versión de la mainnet):** se escribe ese día, sin fecha de
antemano.

## Datos de contacto y categoría

| Campo | Valor |
| --- | --- |
| Categoría | Finanzas (aplicación) |
| Etiquetas | Billetera de criptomonedas, Privacidad (las que ofrezca la consola) |
| Correo | zokanetwork@proton.me |
| Sitio web | https://zoka.network |
| Teléfono | Vacío (es opcional) |
| Política de privacidad | https://zoka.network/privacy (rama `privacidad` de zokaweb; publicarla antes de mandar la app a revisión) |

## Gráficos

Ver [CAPTURAS.md](CAPTURAS.md).
