# Declaraciones de Play Console para ZKAPriv

Lo que se contesta en **Política → Contenido de la app** (y en Data safety),
sacado de lo que hace el código de esta rama. Si la consola pregunta algo que
no está acá, la regla es la misma: contestar lo que la app hace, no lo que
quisiéramos que haga.

Revisado en el código el 25/12/2026:
- Permisos del manifiesto: `INTERNET`, `ACCESS_NETWORK_STATE`, `CAMERA`
  (opcional, solo para leer QR) y `USE_BIOMETRIC` (opcional). Sin servicios en
  primer plano (el `LocalProverService` viejo se saca con `tools:node="remove"`).
- Sin bibliotecas de analítica, publicidad ni informes de fallos (ni Firebase,
  ni Crashlytics, ni Sentry). La pantalla Quantic no pide precios (el módulo
  `price` viejo, con CoinGecko y CoinPaprika, no está en ninguna pantalla a la
  que se llegue).
- `android:allowBackup="false"`: Android no copia los datos de la app a la nube.
- Servidores a los que habla: la API pública de la red (en la testnet
  `api.zokascan.cc`; en la mainnet `api.zoka.network`), el explorador como
  alternativa, los pares de la red por P2P (iroh, con los relays
  relay1/relay2.zoka.network y los de n0) y, con el modo Tor, la red Tor.

## Seguridad de los datos (Data safety)

**¿La app recopila o comparte alguno de los tipos de datos del usuario
requeridos?** → **Sí**, por un solo dato, y con estas respuestas:

| Pregunta | Respuesta | Por qué |
| --- | --- | --- |
| ¿Todos los datos se cifran en tránsito? | Sí | La API va por HTTPS, el P2P por QUIC con TLS (iroh) y el modo Tor por Tor. |
| ¿Hay forma de pedir que se borren los datos? | No | No hay cuentas. Lo publicado en el directorio de direcciones y en la cadena es público por diseño y no se puede borrar (lo dice la política de privacidad). |
| Tipo de dato | **Información financiera → Otra información financiera** | La dirección completa de cada dirección de la billetera: la app la publica sola en el directorio de direcciones de la red, para que otros puedan pagar a la dirección corta (`WalletViewModel.keepAddressesPublished`, la vuelve a anotar cada semana). |
| ¿Se recopila, se comparte o las dos? | Recopilado | Va a los nodos de la red (los del equipo y los de cualquiera). No se le da a terceros para otra cosa. |
| ¿Es efímero? | No | El directorio lo guarda para que otros puedan pagar a la dirección corta. |
| ¿Es obligatorio u opcional? | Obligatorio | La app la publica sin preguntar; el usuario no la puede apagar. |
| Finalidad | Funcionalidad de la app | Que otros puedan pagar a la dirección corta. |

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
