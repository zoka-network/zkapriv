# Guía de Play Console para ZKAPriv (com.zoka.zkapriv.mainnet)

Pasos para hacer en tu Play Console, en este orden. Lo que dice «me pasás» o
«lo armo yo» es trabajo de Claude: vos no tenés que tocar claves ni compilar.
Los nombres de los menús pueden variar un poco según el idioma de la consola;
entre paréntesis va el nombre en inglés.

Archivos de esta carpeta:

- [FICHA.md](FICHA.md): textos de la ficha (en-US y es-419), novedades, categoría y contacto.
- [DECLARACIONES.md](DECLARACIONES.md): respuestas de Contenido de la app.
- [CAPTURAS.md](CAPTURAS.md): los gráficos y capturas.
- [PRUEBA-CERRADA.md](PRUEBA-CERRADA.md): qué se sube, por qué sobre la testnet, el texto para los testers y el día L.

## Paso 0. Tu cuenta: qué ve la gente

Antes de crear la app, revisá **Configuración → Detalles de la cuenta de
desarrollador** (Developer account → Account details):

- **Nombre del desarrollador.** Es lo que aparece debajo del nombre de la app,
  en la ficha pública. Si hoy es tu nombre real, ZKAPriv queda asociada a tu
  nombre para siempre en Play. Podés cambiarlo por «Zoka Network»: es el
  nombre del proyecto y no imita a nadie.
- **Correo, sitio web y teléfono de contacto.** El correo y el sitio de la
  ficha se cargan por app (paso 6): `zokanetwork@proton.me` y
  `https://zoka.network`. Fijate que la cuenta no muestre tu correo personal.
- **Estado de comerciante de la UE** (Ley de Servicios Digitales, «trader
  status»). La consola pide declarar si sos comerciante:
  - **Sí:** Google muestra a los usuarios de la UE tu nombre, dirección,
    teléfono y correo verificados.
  - **No:** no se muestran, pero la ficha avisa en la UE que las leyes de
    protección al consumidor no se aplican.

  ZKAPriv es gratis, sin compras ni anuncios. Decidilo vos; si tenés dudas,
  consultalo con un contador o abogado antes de contestar. Si no se contesta,
  Google saca la app de las tiendas de la UE.
- **Verificación de desarrollador de Android** (si la consola la muestra).
  Google está pidiendo registrar los paquetes y sus certificados también para
  las apps que se instalan fuera de Play, como el APK de GitHub. Con la clave
  propia del paso 3, Play y GitHub tienen el mismo certificado, y alcanza con
  uno.

## Paso 1. La política de privacidad en línea

La ficha y Contenido de la app piden `https://zoka.network/privacy`. La
página está lista en la rama `privacidad` de zokaweb, sin publicar. Decime
«publicá la política» y la subo. Tiene que estar en línea antes del paso 5.

## Paso 2. Crear la app

**Inicio → Crear app** (Create app):

| Campo | Qué poner |
| --- | --- |
| Nombre | `ZKAPriv: Zoka Quantic Wallet` |
| Idioma predeterminado | English (United States) – en-US |
| App o juego | App |
| Gratis o pagada | Gratis (después no se puede cambiar a pagada) |
| Declaraciones | Aceptar las políticas y las leyes de exportación |

El nombre del paquete no se pide acá. Lo fija el primer AAB que subas
(`com.zoka.zkapriv.mainnet`) y **no se puede cambiar nunca**.

## Paso 3. La clave de firma (antes de subir el primer AAB)

Play vuelve a firmar lo que entrega con la «clave de firma de la app». Hay
dos caminos:

| | Clave propia, la del APK de la mainnet (**recomendado**) | Clave que genera Google |
| --- | --- | --- |
| APK de GitHub y app de Play | La misma app: se actualizan entre sí | Apps distintas: para pasar de una a otra hay que desinstalar (con las 24 palabras no se pierde nada) |
| Certificados para la verificación de Android | Uno | Dos |
| Trabajo | Un paso más ahora (lo hago yo) | Ninguno |

**Para la clave propia:**

1. Entrá a **Prueba y lanzamiento → Configuración → Integridad de la app →
   Firma de apps** (Test and release → Setup → App integrity → App signing).
   También aparece al crear la primera versión, como **Cambiar clave de firma
   de apps** o **Elegir clave de firma**.
2. Elegí **Exportar y subir una clave desde un almacén de claves Java**
   (Export and upload a key from Java keystore).
3. La consola muestra dos descargas: la herramienta **PEPK** (`pepk.jar`) y la
   **clave pública de cifrado** (`encryption_public_key.pem`). Bajalas a
   Descargas y avisame. Las dos son públicas.
4. Con eso armo el archivo cifrado con la clave del APK de la mainnet (su
   contraseña sale de DPAPI y no la ve nadie) y te lo dejo en Descargas. Vos
   lo subís en esa misma pantalla.
5. En la misma pantalla, marcá la opción de usar **una clave de subida nueva**
   (upload key) y subí el certificado `zkapriv-play-upload.pem`, que te dejo
   también en Descargas. Es la clave con la que firmo los AAB; si alguna vez se
   pierde, se cambia desde la consola.
6. Guardá. En **Firma de apps** tienen que quedar estas huellas SHA-256:
   - **Certificado de la clave de subida:**
     `3D:DE:FD:08:BD:19:86:D3:43:F3:1F:83:8B:E3:4E:9D:CC:3C:B5:D9:E2:C3:90:65:31:B5:23:8D:63:5D:A6:8E`
   - **Certificado de la clave de firma de la app:** la del APK de la
     mainnet. Te la confirmo cuando la consola la muestre.

Hacelo **antes de subir el primer AAB**. Si la consola ya hubiera elegido la
clave de Google, mientras la app esté solo en pruebas suele dejar cambiarla
en esa misma pantalla. Una vez en producción, ya no.

## Paso 4. La prueba cerrada

1. **Prueba y lanzamiento → Pruebas → Prueba cerrada** (Closed testing). Usá
   la pista que viene creada o creá una, y entrá a **Administrar pista**.
2. **Testers:** creá una lista de correos (o usá un Grupo de Google) con al
   menos **12 cuentas de Google**. Mejor 15 o más: si alguno se va, el conteo
   de 14 días no se corta. Guardá y copiá el **enlace para unirse desde la
   web**.
3. **Países o regiones:** todos los que quieras ofrecer.
4. **Crear versión:**
   - subí el AAB de la prueba (ruta y hash abajo);
   - nombre de la versión: `1 (4.2.4-preview)`;
   - novedades: las de la sección «Novedades» de FICHA.md, en-US y es-419.
5. Antes de mandarla a revisión, la consola pide terminar lo de **Configurar
   tu app**: los pasos 5 y 6.
6. **Revisar versión → Iniciar el lanzamiento en Prueba cerrada.** La primera
   revisión puede tardar de unas horas a unos días.
7. Cuando esté aprobada, mandales a los testers el enlace con el texto de
   PRUEBA-CERRADA.md.

**AAB de la prueba:** `C:\tmp\zoka-wt\zkapriv-play\app\build\outputs\bundle\playPreview\app-playPreview.aab`
(el hash SHA-256 está en el informe de esta tarea). Si lo borra una limpieza,
lo vuelvo a armar igual.

## Paso 5. Contenido de la app

**Política y programas → Contenido de la app** (Policy and programs → App
content). Las respuestas están en [DECLARACIONES.md](DECLARACIONES.md):

- **Política de privacidad:** `https://zoka.network/privacy`.
- **Acceso a la app:** todas las funciones sin acceso especial, con el texto
  para los revisores.
- **Anuncios:** No.
- **Clasificación del contenido:** el cuestionario IARC, con
  `zokanetwork@proton.me`.
- **Público objetivo:** 18 años o más.
- **Seguridad de los datos:** las dos tablas. La dirección corta que la app
  anota sola en el directorio de la red, y los diagnósticos que el lector de QR
  (ML Kit de Google) le manda a Google cuando se usa.
- **Apps gubernamentales:** No.
- **Funciones financieras:** billetera de criptomonedas **sin custodia**.
  Nada de exchange, compra ni venta.
- **Salud:** No.
- **ID de publicidad:** No. La app no pide `com.google.android.gms.permission.AD_ID`
  (revisado en el manifiesto del AAB).

## Paso 6. La ficha de Play Store

**Crecer usuarios → Presencia en Play Store → Ficha principal de Play Store**
(Grow users → Store presence → Main store listing):

- Textos en inglés: los de [FICHA.md](FICHA.md). Después, **Agregar
  traducción → Español (Latinoamérica) – es-419**, con los textos de esa
  sección.
- **Ícono:** `play/graficos/icono-512.png`.
- **Gráfico de funciones:** `play/graficos/grafico-1024x500.png`.
- **Capturas de teléfono:** las 8 de `play/graficos/telefono-*.png`, en ese
  orden (ver [CAPTURAS.md](CAPTURAS.md)).
- **Configuración de la ficha** (Store settings): categoría **Finanzas**,
  correo `zokanetwork@proton.me`, sitio `https://zoka.network`, teléfono
  vacío.

## Paso 7. Los 14 días

- Google cuenta **12 testers inscriptos durante 14 días seguidos**. El
  **Panel** muestra el avance.
- Cada arreglo durante la prueba lo armo con el número siguiente
  (`-VersionCode 2`, `3`…) y vos lo subís a la misma pista como versión
  nueva.
- Juntá lo que digan los testers (Discord o correo): lo vas a necesitar en el
  paso 8.

## Paso 8. Pedir acceso a producción

Cuando el Panel lo habilite: **Panel → Solicitar acceso a producción** (Apply
for production). Son tres partes. Contestá con lo que pasó de verdad; estos
borradores son para completar con los datos reales al final de la prueba.

**Sobre la prueba cerrada**

- *¿Qué tan fácil fue conseguir testers?* La opción que corresponda.
- *Describí la participación de los testers:*
  ```text
  [N] testers installed the closed-test build and used it on the Zoka Quantic Testnet for [N] days. They created and restored wallets, received free test coins from our faucet, sent private payments to each other (the proof is built on the phone), added memos, used several addresses and wallets, looked at view keys and turned Tor mode on and off. We followed each payment on our public explorer.
  ```
- *Resumí los comentarios y cómo los juntaste:*
  ```text
  Testers reported through our Discord server and by email. The main points were: [lo que digan, por ejemplo: proof time on older phones, wording of the backup screen, ...].
  ```

**Sobre la app**

- *¿Para quién es?*
  ```text
  Adults who want a private, self-custody wallet for the Zoka Quantic network. No account is needed and the keys never leave the phone.
  ```
- *¿Qué valor les da?*
  ```text
  ZKAPriv lets people receive and send private payments on Zoka Quantic from their phone. The zero-knowledge proof of each payment is generated on the device, the recovery phrase and keys stay on the device, and the app checks every page it reads against signed network checkpoints. It does not buy, sell or exchange cryptocurrency and holds nobody's funds.
  ```
- *¿Cuántas instalaciones esperás el primer año?* La franja que te parezca
  (sugerencia: la más baja que cubra a la comunidad de Discord).

**Preparación para producción**

- *¿Qué cambiaste por lo que aprendiste en la prueba?*
  ```text
  [Los arreglos de las versiones 2, 3... de la prueba.] The production release moves the app from the testnet to the Zoka Quantic mainnet; the wallet code is the same one the testers used.
  ```
- *¿Cómo decidiste que está lista?*
  ```text
  Every feature was used by testers on a live network, the reported problems were fixed and re-tested, and the same engine already runs in our desktop wallet and full nodes.
  ```

Google contesta en **7 días o menos**. Si dice que no, pide más días de
prueba: se siguen con los mismos testers y se vuelve a pedir.

## Paso 9. El día L

- Con el génesis creado, armo `app-play.aab` (`versionCode` 29) con el hash
  del bloque 1. Vos lo subís a **Producción**, con novedades escritas ese día.
- La versión de Play aparece cuando Google termina de revisarla: horas, a
  veces días. El hash del bloque 1 recién existe ese día, así que no se puede
  mandar a revisión antes. El APK de GitHub sale en el momento.
- Los testers reciben la versión de la mainnet como una actualización
  (29 > 1…28). No tienen que desinstalar: la app arranca limpia en la mainnet
  y conserva sus billeteras (ver PRUEBA-CERRADA.md).

## Números de versión

| Build | `versionCode` | `versionName` |
| --- | --- | --- |
| Prueba cerrada, primera subida | 1 | 4.2.4-preview |
| Cada arreglo de la prueba | 2, 3… (hasta 28) | 4.2.4-preview |
| Mainnet del día L (Play y GitHub) | 29 | 4.2.4 |
| Actualizaciones de la mainnet | 30 en adelante | la que toque |

Play no acepta dos subidas con el mismo número, ni una más baja que la que ya
tienen los usuarios de una pista.
