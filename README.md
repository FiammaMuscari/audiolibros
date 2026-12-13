# Audiolibros

Dos apps que se encuentran solas por el Wi-Fi de casa:

- **Audiolibros para PC (Windows):** genera el audio con la voz de Kokoro y, si quieres, traduce
  del inglés al español (NLLB-200, sin internet). Con placa NVIDIA va unas 17 veces más rápido que
  escucharlo; sin placa usa el procesador.
- **Audiolibros para el Noax (o cualquier Android 5+):** lista los libros EPUB/PDF del dispositivo,
  deja elegir cuánto generar según el espacio libre y baja los MP3 a `Música/Audiolibros/<libro>/`.
  Detecta si el libro está en inglés o en español y usa la voz de Kokoro de ese idioma.

Todo es gratis y corre en tu compu: nada se sube a internet.

**Con qué lo probé:** una PC con Windows 11 y un eReader Noax (Android) 📖

<p>
  <img src="capturas/aura-libro.jpg" width="190" alt="Elegir voz y bajar el libro en el Aura">
  <img src="capturas/aura-capitulos.jpg" width="190" alt="Capítulos generándose en la compu">
  <img src="capturas/pc-ventana.jpg" width="190" alt="Ventana de Audiolibros en la PC">
  <img src="capturas/aura-musica.jpg" width="190" alt="Capítulos en la app de música">
  <img src="capturas/aura-reproductor.jpg" width="190" alt="Escuchando un capítulo">
</p>

## Instalar

Descargas: la última versión en *Releases* de este repo (privado).

**PC:** en una compu que ya tenga la app, su página (`http://IP:8765`) muestra una línea para pegar
en PowerShell en la otra compu: `irm http://IP:8765/instalar | iex`. Abre la ventana del instalador
con el botón Instalar. Desde *Releases*: bajar `Instalar-Audiolibros.cmd`, clic derecho > Propiedades >
Desbloquear, y doble clic. (Windows bloquea los instaladores bajados que no tienen firma digital paga.)

**Noax:** bajar `Audiolibros.apk` en el dispositivo y abrirlo. Con la app de PC abierta, también se
baja desde el navegador del Noax en `http://IP-DE-LA-COMPU:8765` (la ventana de la app muestra la IP).

## Cómo se usa

1. En la PC, la app queda abierta (o escondida: arranca con Windows; abrirla muestra la ventana).
2. En el Noax, abre Audiolibros y toca un libro. La primera vez se envía a la compu.
3. Toca el ícono de descarga al lado de un capítulo, o "Bajar el libro entero" para un solo archivo
   con todo. Antes revisa si alcanza el espacio. Un libro en inglés puede, si quieres, traducirse.
4. La compu genera el audio y el Noax lo baja solo mientras la app está abierta. Se escucha con la
   app de música.

## Entrar desde el celular

1. Compu y celular en el mismo Wi-Fi.
2. En el celular, abre la dirección que muestra la app en la compu (ej. `http://192.168.1.25:8765`).
3. Si no carga, ejecuta `permitir-red.ps1` en la compu.

## Para desarrollar

- `Audiolibros.pyw`: ventana de Windows + servidor (`servidor.py`, puerto 8765; aviso UDP 8766).
- `libros.py` lee EPUB/PDF por capítulos; `conversor.py` genera MP3 con Kokoro; `traductor.py`
  traduce; `pronunciar.py` pasa símbolos a palabras.
- `android/`: app en Java sin Gradle. `android\compilar.ps1` la compila (Java 17 + SDK de Android 28).
- `empaquetar.ps1 [-Publicar]` arma `dist/` y publica una versión nueva.

## Límites

- PDF escaneados no tienen texto (hace falta OCR antes). EPUB con DRM no se pueden leer.
- Las fórmulas largas se leen mal; las simples (E = mc²) se leen en palabras.
