# Prueba cerrada de Google Play: qué se sube y qué pasa el día L

## La build de la prueba

| Campo | Valor |
| --- | --- |
| Paquete | `com.zoka.zkapriv.mainnet` (el de la mainnet, para siempre) |
| Nombre en el teléfono | «ZKAPriv Preview» |
| Red | Zoka Quantic **Testnet**, la que está en vivo |
| Tipo de armado | `playPreview` (el `release` de la testnet con el id de la mainnet), no depurable |
| Versión | `4.2.4-preview`, `versionCode` 1 (la subida siguiente, 2; tope 28) |
| Firma | clave de subida de Play (`scripts/clave-subida-play.ps1`) |
| Motor | el congelado de la mainnet (nodo `b42af67c`), el mismo binario que sale el día L |
| Cómo se arma | `.\scripts\clave-subida-play.ps1 -Preview -VersionCode 1` |

El motor (`native/jniLibs/*/libzoka_mobile.so`) no está en el repositorio en
su versión congelada: se copia antes de armar, como para la build del ensayo.
Con T1, la testnet sigue con la prueba versión 4 y sus claves de vista; la
versión 5 es solo de la mainnet (commit `805689d2` del nodo). Así la prueba
cerrada usa el motor del día L sobre una red en la que de verdad se paga.

## Por qué la testnet y no el ensayo 4

1. **En el ensayo 4 no mina nadie.** Los VPS no minan (Contabo lo prohíbe) y
   la PC no queda prendida para eso. Los pagos de los testers no se
   confirmarían nunca, y Google, al pedir producción, pregunta si los testers
   usaron todas las funciones.
2. **Se apaga el 3/2**, y la prueba dura 14 días como mínimo: si algo se
   atrasa, los testers se quedan sin red en el medio.
3. **Tiene el mismo id de cadena que la mainnet** (`zoka-quantic-mainnet`) y
   su estado quedaría pegado en la app real (ver abajo).
4. **Usa claves de autoridad de ensayo**, que el armado solo admite en builds
   de depuración, y Play no acepta builds depurables.

La testnet tiene mineros, faucet (faucet.zoka.network) y explorador: se
pueden probar todas las funciones de la app.

## Qué pasa con los datos cuando llega la versión de la mainnet

Lo revisé en el código (punto 3 del pedido).

**Estado de la cadena: arranca limpio.** El motor guarda lo que leyó en
`files/stark/stark-<chain_id>.bin` y los pares en `peers-<chain_id>.json`
(`native/src/stark.rs`, líneas 173 y 271). El nombre lleva solo el id de la
cadena, no el génesis:

- **testnet → mainnet (la prueba cerrada):** otro id, otro archivo. La versión
  de la mainnet no encuentra estado y lee desde el bloque 1. El de la testnet
  queda en el teléfono sin usarse.
- **ensayo 4 → mainnet:** el mismo id (`zoka-quantic-mainnet`), el mismo
  archivo. La billetera se creería más adelante que la punta real y mostraría
  el saldo del ensayo. Solo se reinicia cuando `confirm_checkpoint` ve otro
  hash a una altura que ya tiene (`crates/zoka-pq-pool/src/light.rs` del
  nodo), o sea cuando la cadena real llega a esas alturas. El motor está
  congelado, así que no se toca: por eso la prueba no usa el ensayo. La
  variante del ensayo que está en el teléfono (`com.zoka.zkapriv.mainnet.benchmark`)
  es otro paquete y no afecta a nadie.

**Lo que pasa intacto, y está bien que pase:**

- la frase de 24 palabras y las billeteras, con sus nombres;
- el PIN, la biometría y el Modo Tor.

Son las mismas billeteras, ahora con direcciones `ZQ`. Las monedas de la
testnet no pasan: son de otra cadena.

**Lo que quedaba pegado y se arregló en la capa de la app** (no en el
motor):

- **Las marcas de «dirección anotada en el directorio»** (`QuanticVault`).
  - El problema: la versión de la mainnet veía como anotadas las direcciones
    que la prueba había anotado en la testnet, y no las anotaba en la mainnet
    hasta una semana después (`REPUBLISH_MILLIS`). En ese tiempo la dirección
    corta no servía para recibir en la mainnet.
  - El arreglo: la build de la prueba guarda esas marcas con otro nombre.
    `app/src/playPreview/AndroidManifest.xml` declara
    `com.zoka.zkapriv.publish_scope = testnet-preview`, y la versión de la
    mainnet anota las direcciones apenas abre.
  - Las demás builds no tienen ese dato y usan las claves de siempre
    (prueba `PublishScopeTest`).
- **La identidad pública guardada** (`public_account_v1`, la corta principal):
  se corrige sola cuando la mainnet lee sus direcciones
  (`QuanticWallet.kt`, línea 445). Hasta entonces, unos segundos, el mosaico
  del Zoka ID puede ser el de la testnet.
- **El archivo de autoridad de checkpoints:** la prueba no tiene, y la
  mainnet trae la suya compilada. Si quedara uno de ensayo, `CheckpointTrust`
  lo borra.

Con esto **los testers no tienen que desinstalar nada**. Play les manda la
versión de la mainnet como una actualización más, porque tiene un
`versionCode` mayor (29 contra 1…28).

## El día L

1. Copiar el motor congelado de los dos ABI a `native/jniLibs/`.
2. Armar desde esta rama:
   ```powershell
   .\scripts\clave-subida-play.ps1 -Mainnet -Api https://api.zoka.network -Explorer https://explorer.zoka.network -Genesis <hash del bloque 1>
   ```
   Sale `app\build\outputs\bundle\play\app-play.aab`, con `versionCode` 29.
3. Subirlo a **Producción** y escribir sus novedades ese día, sin fecha de
   antemano.
4. El APK de GitHub de la mainnet también conviene armarlo desde esta rama
   (`scripts\clave-apk-mainnet.ps1 -Compilar …`): con AGP 8.5.1 sale alineado
   a 16 KB, y con la clave propia es la misma app que la de Play
   (ver [GUIA-CONSOLA.md](GUIA-CONSOLA.md), paso 3).

Esta rama es el código congelado de la app (`d2f0048`) más el armado de Play
(AGP 8.5.1, Gradle 8.7, los tipos `play` y `playPreview`), el arreglo de las
marcas de arriba, las direcciones de ejemplo de la vista de diseño y dos
bibliotecas al día para las páginas de 16 KB: CameraX 1.3.0 → 1.4.2 y ML Kit
barcode-scanning 17.2.0 → 17.3.0. Sus `.so` de 64 bits estaban alineadas a
4 KB y Play las rechaza; con estas versiones todas las de `arm64-v8a` quedan
en 16 KB. El lector de QR se probó en el teléfono con la variante del ensayo:
abre la cámara y carga el decodificador. En una
build de la mainnet, el arreglo no cambia nada: no hay meta-dato y las claves
son las mismas.

## Texto para los testers

Para mandar por mail o Discord junto con el enlace de la prueba.

```text
<en>
Thanks for testing ZKAPriv!

1. Open the test link with the Google account you gave us and accept the invitation to join the test.
2. Install "ZKAPriv Preview" from Google Play (the same link has the button).
3. Create a wallet, write down the 24 words and confirm them, then set a PIN.
4. Get free test coins: open Receive, copy your address and paste it at https://faucet.zoka.network.
5. Please try everything at least once:
   - receive coins from the faucet;
   - send a payment to another tester (the proof is built on your phone; keep the app open until it is sent);
   - add a memo to a payment;
   - check Activity;
   - add a second address and a second wallet;
   - look at the view keys;
   - turn Tor mode on and off;
   - lock the app and open it with your PIN.
6. Keep the app installed and open it every few days for 14 days. Google counts these days before it lets us publish.
7. Tell us what broke or confused you on Discord (discord.gg/uZRPcNb3m7) or at zokanetwork@proton.me.

These are test coins on the Zoka Quantic Testnet and have no value. When the mainnet opens, the app updates to "ZKAPriv" and starts clean. Your 24 words open the same wallet there; the test coins stay on the testnet.
</en>
<es>
¡Gracias por probar ZKAPriv!

1. Abrí el enlace de la prueba con la cuenta de Google que nos diste y aceptá unirte a la prueba.
2. Instalá «ZKAPriv Preview» desde Google Play (el mismo enlace tiene el botón).
3. Creá una billetera, anotá las 24 palabras, confirmalas y poné un PIN.
4. Pedí monedas de prueba gratis: abrí Recibir, copiá tu dirección y pegala en https://faucet.zoka.network.
5. Probá todo al menos una vez:
   - recibir monedas del faucet;
   - mandarle un pago a otro tester (la prueba se arma en tu teléfono; dejá la app abierta hasta que salga);
   - poner un memo en un pago;
   - mirar la Actividad;
   - agregar una segunda dirección y una segunda billetera;
   - ver las claves de vista;
   - prender y apagar el Modo Tor;
   - bloquear la app y abrirla con el PIN.
6. Dejá la app instalada y abrila cada tantos días durante 14 días. Google cuenta esos días antes de dejarnos publicar.
7. Contanos qué falló o qué no se entendió en Discord (discord.gg/uZRPcNb3m7) o a zokanetwork@proton.me.

Son monedas de prueba de la Zoka Quantic Testnet y no tienen valor. Cuando abra la mainnet, la app se actualiza a «ZKAPriv» y arranca limpia. Tus 24 palabras abren ahí la misma billetera; las monedas de prueba quedan en la testnet.
</es>
```
