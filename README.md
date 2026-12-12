# Audiolibros

Convierte EPUB y PDF en audiolibros con la voz de Kokoro. La conversión se hace en la compu
(con la placa de video, unas 17 veces más rápido que escucharlo) y el celular solo descarga
y reproduce, sin conexión.

## En la compu

1. `instalar.bat` (solo la primera vez: Python, librerías y modelo de Kokoro, ~3 GB).
2. `iniciar.bat` deja el servidor andando en http://localhost:8765.

Para que arranque solo al prender la compu: `Win + R` → `shell:startup` → poner ahí un
acceso directo a `iniciar.bat`.

## Conectar el celular (gratis, con Tailscale)

1. Instalar Tailscale en la compu (`winget install Tailscale.Tailscale`) y en el celular
   (Google Play). Entrar con la misma cuenta en los dos.
2. En https://login.tailscale.com/admin/dns activar **MagicDNS** y **HTTPS Certificates**.
3. En la compu: `tailscale serve --bg 8765`. Muestra una dirección del tipo
   `https://nombre-compu.algo.ts.net`.
4. Abrir esa dirección en Chrome del celular → menú ⋮ → **Instalar app**.

Hace falta HTTPS para que el celular pueda guardar los capítulos; por eso se usa `tailscale serve`
y no la IP directa. El servidor solo escucha en la propia compu: nadie de afuera de tu cuenta
de Tailscale lo puede ver.

## Cómo se usa

- **Agregar un libro**: se sube el EPUB o PDF desde el celular (o desde la compu en localhost).
- **Preparar para escuchar**: los próximos N capítulos desde donde vas, el libro completo, o
  los que elijas. Antes de empezar muestra cuánto va a ocupar y si alcanza el espacio; si no
  alcanza, ofrece preparar solo los que caben. Siempre deja 100 MB libres en el celular.
- Los capítulos bajan solos al celular **mientras la app está abierta**.
- **Borrar los ya escuchados** o activar que cada capítulo se borre al terminarlo.
- El reproductor recuerda por dónde ibas, cambia de velocidad y se controla desde la
  pantalla bloqueada.

## Límites

- PDF escaneados (fotos de páginas) no tienen texto: hay que pasarlos por OCR antes.
- EPUB con DRM (comprados en tiendas) no se pueden leer.
- El "espacio libre" es el que Chrome le permite usar a la app, que depende del espacio libre
  real del celular. Es una estimación, por eso se deja un margen.
- Audio en Opus (~11 MB por hora). Anda en Chrome y Firefox; Safari de iPhone viejo puede no
  reproducirlo.
