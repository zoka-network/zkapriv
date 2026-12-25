# Declaraciones de Play Console para ZKAPriv

Lo que se contesta en **Política → Contenido de la app** (y en Data safety),
sacado de lo que hace el código de esta rama. Si la consola pregunta algo que
no está acá, la regla es la misma: contestar lo que la app hace, no lo que
quisiéramos que haga.

Revisado en el código el 25/12/2026:
- Permisos de la app: `INTERNET`, `ACCESS_NETWORK_STATE`, `CAMERA` (opcional,
  solo para leer QR) y `USE_BIOMETRIC` / `USE_FINGERPRINT` (opcional). El
  manifiesto del AAB suma `WAKE_LOCK`, `RECEIVE_BOOT_COMPLETED` y
  `FOREGROUND_SERVICE`, que trae WorkManager (`androidx.work`). No hay
  permisos `FOREGROUND_SERVICE_<tipo>`, así que la consola no pide la
  declaración de servicios en primer plano. El `LocalProverService` viejo se
  saca con `tools:node="remove"`. No está `AD_ID`.
- Sin bibliotecas de analítica, publicidad ni informes de fallos (ni Firebase,
  ni Crashlytics, ni Sentry). **Una excepción:** el lector de QR es ML Kit de
  Google (`com.google.mlkit:barcode-scanning`, incluido en la app), y ML Kit le
  manda a Google datos de diagnóstico cuando se usa. Va declarado abajo.
- La pantalla Quantic no pide precios. El módulo `price` viejo, con CoinGecko
  y CoinPaprika, no está en ninguna pantalla a la que se llegue.
- `android:allowBackup="false"`: Android no copia los datos de la app a la nube.
- Servidores a los que habla: la API pública de la red (en la testnet
  `api.zokascan.cc`; en la mainnet `api.zoka.network`), el explorador como
  alternativa, los pares de la red por P2P (iroh, con los relays
  relay1/relay2.zoka.network y los de n0) y, con el modo Tor, la red Tor.

## Seguridad de los datos (Data safety)

**¿La app recopila o comparte alguno de los tipos de datos del usuario
requeridos?** → **Sí**: la dirección publicada en el directorio (tabla 1) y
los diagnósticos de ML Kit (tabla 2).

**Tabla 1. La dirección en el directorio**

| Pregunta | Respuesta | Por qué |
| --- | --- | --- |
| ¿Todos los datos se cifran en tránsito? | Sí | La API va por HTTPS, el P2P por QUIC con TLS (iroh) y el modo Tor por Tor. |
| ¿Hay forma de pedir que se borren los datos? | No | No hay cuentas. Lo publicado en el directorio de direcciones y en la cadena es público por diseño y no se puede borrar (lo dice la política de privacidad). |
| Tipo de dato | **Información financiera → Otra información financiera** | La dirección completa de cada dirección de la billetera: la app la publica sola en el directorio de direcciones de la red, para que otros puedan pagar a la dirección corta (`WalletViewModel.keepAddressesPublished`, la vuelve a anotar cada semana). |
| ¿Se recopila, se comparte o las dos? | Recopilado | Va a los nodos de la red (los del equipo y los de cualquiera). No se le da a terceros para otra cosa. |
| ¿Es efímero? | No | El directorio lo guarda para que otros puedan pagar a la dirección corta. |
| ¿Es obligatorio u opcional? | Obligatorio | La app la publica sin preguntar; el usuario no la puede apagar. |
| Finalidad | Funcionalidad de la app | Que otros puedan pagar a la dirección corta. |

**Tabla 2. Los diagnósticos del lector de QR (ML Kit de Google)**

Según la página de Google sobre ML Kit y Data safety
(developers.google.com/ml-kit/android-data-disclosure), cuando se usa una
función de ML Kit la biblioteca manda: modelo, fabricante y versión de
Android; nombre y versión de la app; un identificador por instalación (no
identifica a la persona ni al aparato); tiempos, configuración, tamaños,
eventos y códigos de error. Lo usa para diagnóstico y estadísticas de uso. No
lo pasa a terceros y va por HTTPS.

| Pregunta | Respuesta |
| --- | --- |
| Tipos de dato | **Información y rendimiento de la app → Diagnóstico** y **Dispositivo u otros identificadores** |
| ¿Recopilado o compartido? | Recopilado (lo recibe Google como proveedor de la biblioteca; no se comparte con terceros) |
| ¿Es efímero? | No |
| ¿Obligatorio u opcional? | Obligatorio (la app no lo puede apagar; solo pasa si se usa el lector de QR) |
| Finalidad | Estadísticas (Analytics) |
| ¿Cifrado en tránsito? | Sí |

Si alguna vez se quiere sacar esta tabla, hay que cambiar el lector de QR por
uno sin ML Kit: la app ya trae ZXing para dibujar los códigos.

Lo que **no** se declara, y por qué:
- **Los pagos.** Salen del teléfono con su prueba y sus salidas cifradas para el
  destinatario: nadie más puede leer montos, emisor ni destinatario. Es dato
  cifrado de punta a punta, que Play exceptúa.
- **Las lecturas de la cadena.** Piden alturas de bloque, no direcciones ni
  claves de vista; las salidas se abren en el teléfono.
- **La consulta de la dirección corta de otro** (para pagarle): es efímera y
  no es un dato del usuario.
- **Las 24 palabras, las claves, el PIN, la huella y las claves de vista.**
  Nunca salen del teléfono.
- **La dirección IP.** La ven los servidores como en cualquier conexión, pero
  la app no la recopila ni la usa para ubicar a nadie.

Si en la revisión Google pide declarar algo más, se agrega; no se esconde nada
para que la ficha quede más linda.

## Funciones financieras

**Política → Contenido de la app → Funciones financieras:**
- Marcar **Billetera de criptomonedas** (o la opción equivalente que muestre la
  consola, «Cryptocurrency wallet»).
- Cuando pregunte por custodia: **billetera sin custodia** (non-custodial,
  software wallet). ZKAPriv no guarda claves ni fondos del usuario en ningún
  servidor.
- **No** marcar exchange, compra, venta ni intercambio de criptomonedas: la app
  no los ofrece.
- No pide licencia: las billeteras sin custodia quedan fuera de la política de
  exchanges y billeteras con licencia
  ([ayuda de Google](https://support.google.com/googleplay/android-developer/answer/16329703)).
- Minería en el teléfono: no (Play la prohíbe, y ZKAPriv no mina).

## Clasificación de contenido (cuestionario IARC)

- Categoría: **Todas las demás apps** (utilidad, productividad, comunicación u
  otra).
- Violencia, miedo, sexualidad, lenguaje, sustancias, humor grosero, apuestas
  (reales o simuladas): **No** a todo.
- ¿Los usuarios pueden interactuar o intercambiar contenido (texto, voz,
  imágenes)? **Sí**: un pago puede llevar un memo de texto cifrado de hasta 512
  bytes que lee el destinatario. Es la respuesta honesta; suma el descriptor
  «Los usuarios interactúan», no sube la edad.
- ¿Comparte la ubicación del usuario? **No.**
- ¿Permite comprar bienes digitales? **No.**
- ¿Es un navegador o buscador? **No.**

Resultado esperado: apta para todo público (PEGI 3 / Everyone) con «Los
usuarios interactúan».

## Público objetivo y contenido

| Pregunta | Respuesta |
| --- | --- |
| Público objetivo | 18 años o más |
| ¿Atrae a niños sin querer? | No |
| ¿Contiene anuncios? | No |
| ¿Usa el ID de publicidad? | No (ninguna biblioteca lo pide; se confirma en el manifiesto fusionado del AAB) |
| ¿Es una app de noticias? | No |
| ¿Es una app de salud? | No |
| ¿Es una app de un gobierno? | No |
| ¿Es una app de seguimiento de contactos o COVID-19? | No |

## Acceso a la app (para los revisores de Google)

**Todas las funciones están disponibles sin acceso especial**: no hay usuario
ni contraseña. Texto para el campo de instrucciones:

```text
No account is needed. Open the app, choose "Create wallet", write down the 24 recovery words, confirm them and set a 6-digit PIN. The wallet then reads the chain and shows its balance. To receive, open Receive (the address and its QR code). Sending needs coins: in the closed-test build ("ZKAPriv Preview", Zoka Quantic Testnet) free test coins are available at https://faucet.zoka.network for a published short address. Screenshots of the wallet screens are blocked on purpose (FLAG_SECURE).
```

## Clave de firma de la app

Ver [GUIA-CONSOLA.md](GUIA-CONSOLA.md), paso 3: la recomendación es usar la
clave propia del APK de la mainnet (la de `scripts/clave-apk-mainnet.ps1`), así
el APK de GitHub y el de Play son la misma app y se actualizan entre sí.
