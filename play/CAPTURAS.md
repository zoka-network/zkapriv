# Gráficos de la ficha de Play

Todo está en [graficos/](graficos/), listo para subir.

| Archivo | Para qué | Medida |
| --- | --- | --- |
| `icono-512.png` | Ícono de la app en Play | 512 × 512, el logo del ícono del teléfono sobre negro, sin esquinas redondeadas (las pone Play) |
| `grafico-1024x500.png` | Gráfico de funciones (feature graphic) | 1024 × 500 |
| `telefono-1-welcome.png` | Captura 1: bienvenida, crear o importar billetera | 1080 × 1920 |
| `telefono-2-home.png` | Captura 2: inicio con el saldo y el Zoka ID | 1080 × 1920 |
| `telefono-3-receive.png` | Captura 3: recibir, con el QR | 1080 × 1920 |
| `telefono-4-send.png` | Captura 4: enviar, con el memo cifrado | 1080 × 1920 |
| `telefono-5-review.png` | Captura 5: revisar el pago y el Zoka ID de quien recibe | 1080 × 1920 |
| `telefono-6-proof.png` | Captura 6: la prueba que se arma en el teléfono | 1080 × 1920 |
| `telefono-7-accepted.png` | Captura 7: pago aceptado | 1080 × 1920 |
| `telefono-8-settings.png` | Captura 8: ajustes (frase, claves de vista, PIN, Tor) | 1080 × 1920 |

## De dónde salen

- **Capturas:** la vista de diseño de la variante de ensayo
  (`com.zoka.zkapriv.mainnet.benchmark`, build de depuración), con datos de
  ejemplo y direcciones `ZQSampleOnly…` que no existen. Las pantallas de la app
  real no se pueden capturar (FLAG_SECURE), y la app real del teléfono no se
  tocó.
  ```text
  adb shell am start -S -n com.zoka.zkapriv.mainnet.benchmark/com.zoka.zkapriv.MainActivity \
      --es screen wallet-preview --es scenario <welcome|home|receive|send|review|proof|accepted|settings> --es theme dark
  ```
  Las de envío, recepción y ajustes tardan unos 10 s en dibujarse.
- **Formato:** pantalla de 1080 × 2408 sin las barras del sistema (arriba 70 px,
  abajo 144 px), llevada a 1920 de alto y centrada sobre negro. Play pide como
  máximo 2:1 entre lado largo y corto, y el teléfono es más alargado.
- **Ícono y gráfico:** salen de los vectores de la app
  (`ic_launcher_logo_foreground.xml` y `zkapriv_logo_mark.xml`), dibujados con
  Chrome sin ventana. Rosa solo en «QUANTIC» y en el logo, negro y vidrio como
  el resto.

## Lo que quedó afuera, y por qué

- **Actividad:** el ejemplo tiene un movimiento «Mining reward» (el pago de un
  minero a la billetera). La app no mina, pero esa palabra en una captura puede
  hacer que el revisor pregunte por la minería en el teléfono, que Play
  prohíbe.
- **Red:** muestra el hashrate de la red. Es un dato de la red, no del
  teléfono, pero tiene el mismo problema.
- **Vista de la testnet:** la ficha describe la app de la mainnet. Los testers
  ven la misma ficha y abren «ZKAPriv Preview»; las novedades de la versión
  explican que es la testnet.

Para una tableta no hace falta nada: la app es solo para teléfonos en
vertical.
