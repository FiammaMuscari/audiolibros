# Audiolibros

Dos apps que se encuentran solas por el Wi-Fi de casa:

- **Audiolibros para PC (Windows):** genera el audio con la voz de Kokoro y, si quieres, traduce
  del inglés al español (NLLB-200, sin internet). Con placa NVIDIA va unas 17 veces más rápido que
  escucharlo; sin placa usa el procesador.
- **Audiolibros para el Noax (o cualquier Android 5+):** lista los libros EPUB/PDF del dispositivo,
  deja elegir cuánto generar según el espacio libre y baja los MP3 a `Música/Audiolibros/<libro>/`.
  También muestra la página del PDF (o el párrafo del EPUB) que está sonando.

Todo es gratis y corre en tu compu: nada se sube a internet.

## Instalar

Descargas: la última versión en *Releases* de este repo (privado).

**PC:** bajar `Audiolibros-PC.zip`, descomprimir y abrir `Instalar Audiolibros`: una ventana con botones
instala todo (Python si
falta, las librerías, la voz y el traductor (~2 GB), crea los accesos directos y pide permiso de
administrador para que el Noax pueda conectarse (solo en redes privadas).

**Noax:** bajar `Audiolibros.apk` en el dispositivo y abrirlo. Con la app de PC abierta, también se
baja desde el navegador del Noax en `http://IP-DE-LA-COMPU:8765` (la ventana de la app muestra la IP).

## Cómo se usa

1. En la PC, la app queda abierta (o escondida: arranca con Windows; abrirla muestra la ventana).
2. En el Noax, abre Audiolibros y toca un libro. La primera vez se envía a la compu.
3. Elige: una parte ("desde el capítulo X, N capítulos"), el libro completo o capítulos sueltos;
   y si quieres, "Traducir al español". Antes de empezar muestra cuánto ocupa y si alcanza el espacio.
4. Los capítulos bajan solos mientras la app está abierta. Escúchalos con la app de música o con
   "Leer y escuchar", que pasa las páginas al ritmo del audio.

## Para desarrollar

- `Audiolibros.pyw`: ventana de Windows + servidor (`servidor.py`, puerto 8765; aviso UDP 8766).
- `libros.py` lee EPUB/PDF por capítulos; `conversor.py` genera MP3 con Kokoro; `traductor.py`
  traduce; `pronunciar.py` pasa símbolos a palabras.
- `android/`: app en Java sin Gradle. `android\compilar.ps1` la compila (Java 17 + SDK de Android 28).
- `empaquetar.ps1 [-Publicar]` arma `dist/` y publica una versión nueva.

## Límites

- PDF escaneados no tienen texto (hace falta OCR antes). EPUB con DRM no se pueden leer.
- Las fórmulas largas se leen mal; las simples (E = mc²) se leen en palabras.
