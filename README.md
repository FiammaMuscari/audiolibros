<p align="center">
  <img src="android/res/drawable/icono.png" alt="Ícono de Audiolibros" width="110" />
</p>

<h1 align="center">Audiolibros</h1>

<p align="center">
  <b>Convierte tus eBooks en audiolibros con una voz natural, gratis y sin internet.</b><br/>
  Dos apps que se encuentran solas por el Wi-Fi de casa: la PC genera el audio y el eReader lo baja.
</p>

<p align="center">
  <a href="#-audiolibros-para-pc-windows"><b>💻 App de PC</b></a> ·
  <a href="#-audiolibros-para-el-noax-android"><b>📖 App del Noax</b></a> ·
  <a href="#qué-necesitas">Qué necesitas</a> ·
  <a href="#cómo-funciona">Cómo funciona</a> ·
  <a href="#-instalar-en-windows-con-powershell-recomendado">Instalar en Windows</a> ·
  <a href="#-conectar-por-wi-fi">Conectar por Wi-Fi</a> ·
  <a href="#-problemas-frecuentes">Problemas</a> ·
  <a href="#para-desarrollar">Para desarrollar</a> ·
  <a href="#límites">Límites</a>
</p>

---

<p align="center">
  <img src="capturas/aura-libro.jpg" alt="Elegir voz y bajar el libro en el Noax" width="23%" />
  <img src="capturas/pc-ventana.jpg" alt="La app de PC generando el audio" width="23%" />
  <img src="capturas/aura-capitulos.jpg" alt="Capítulos generándose en la compu" width="23%" />
  <img src="capturas/aura-reproductor.jpg" alt="Escuchando un capítulo" width="23%" />
</p>

Eliges un libro en el eReader, la compu lo lee en voz alta con [Kokoro](https://huggingface.co/hexgrad/Kokoro-82M)
y el eReader se baja los MP3 solo. Si el libro está en inglés, se puede traducir al español antes.
Todo corre en tu compu: nada se sube a internet y no cuesta nada.

> **Con qué lo probé:** una PC con Windows 11 y un eReader Noax (Android). 📖

## Qué necesitas

| | |
|---|---|
| 💻 **Una PC** | Windows 10 u 11, con 2,5 GB libres (5 GB si tiene placa NVIDIA) |
| 📖 **Un eReader o celular** | El Noax o cualquier Android 5 o más nuevo |
| 📶 **Wi-Fi** | Los dos en el mismo Wi-Fi de casa |
| 🌐 **Internet** | Solo para instalar. Después funciona sin internet |
| 📚 **Libros** | EPUB o PDF sin DRM |

**¿Hay que bajar algo antes?** Casi nada: el instalador baja Python (si no lo tienes), las
librerías, la voz y el traductor. En el Noax no hace falta nada más que la app. Solo revisa esto:

- 🎮 **Si tienes placa NVIDIA:** actualiza el driver desde [nvidia.com](https://www.nvidia.com/Download/index.aspx)
  o la app de NVIDIA. Hace falta CUDA 12.4 o más nuevo (un driver de 2024 en adelante). Con un
  driver viejo funciona igual, pero usa el procesador y es mucho más lento.
- 🪟 **Si tienes un Windows 10 viejo sin actualizar:** puede faltarle `winget`, que el instalador
  usa para bajar Python. Instala **Instalador de aplicaciones** desde Microsoft Store, o
  [Python 3.12](https://www.python.org/downloads/) a mano.

## Cómo funciona

```mermaid
flowchart LR
  A["📖 Noax<br/>eliges libro y capítulos"] -- "Wi-Fi: busca la compu<br/>(UDP 8766)" --> B["💻 PC<br/>servidor 8765"]
  B --> C["🌐 NLLB-200<br/>traduce (opcional)"]
  C --> D["🗣️ Kokoro<br/>genera los MP3"]
  D -- "Wi-Fi" --> E["🎧 Noax<br/>Música/Audiolibros"]
```

1. **En la PC** la app queda abierta (o escondida: arranca con Windows).
2. **En el Noax** abres Audiolibros y tocas un libro. La primera vez se envía a la compu.
3. Tocas ⬇️ al lado de un capítulo, o **Bajar el libro entero** para un solo archivo. Antes te
   avisa si alcanza el espacio.
4. La compu genera el audio y el Noax lo baja solo mientras la app está abierta.
5. Lo escuchas con la app de música del eReader. 🎶

---

## 💻 Audiolibros para PC (Windows)

<img src="capturas/pc-ventana.jpg" alt="Ventana de Audiolibros en la PC" width="220" align="right" />

**Qué hace**

- Lee EPUB y PDF por capítulos y los convierte en MP3 con la voz de Kokoro.
- Traduce del inglés al español con NLLB-200, sin internet.
- Con placa NVIDIA va unas **17 veces más rápido** que escucharlo; sin placa usa el procesador.
- Muestra qué está generando, qué espera y qué eReader está conectado.

<br clear="right" />

### 🪟 Instalar en Windows con PowerShell (recomendado)

Windows bloquea los instaladores que no tienen una firma digital paga. Por PowerShell no los
bloquea, así que es la forma más fácil.

**1. Abre PowerShell**

Toca la tecla <kbd>Windows</kbd>, escribe `PowerShell` y presiona <kbd>Enter</kbd>. Se abre una
ventana azul (o negra). No hace falta abrirla como administrador.

**2. Copia la línea que corresponda y pégala**

Pega con clic derecho dentro de la ventana (o <kbd>Ctrl</kbd> + <kbd>V</kbd>) y presiona
<kbd>Enter</kbd>.

- **Si es la primera compu de la casa** (baja la última versión de *Releases*):

  ```powershell
  $f = "$env:TEMP\Instalar-Audiolibros.cmd"; iwr https://github.com/FiammaMuscari/audiolibros/releases/latest/download/Instalar-Audiolibros.cmd -OutFile $f; & $f
  ```

- **Si otra compu de la casa ya tiene la app** (cámbiale las `x` por los números que muestra
  esa compu):

  ```powershell
  irm http://192.168.x.x:8765/instalar | iex
  ```

**3. Toca Instalar**

Se abre la ventana del instalador. Te muestra dónde se instala, el espacio que necesita
(unos 2,5 GB, o 5 GB con placa NVIDIA) y si encontró tu placa de video. Deja marcadas las
opciones (acceso directo, abrir con Windows y traductor) o desmarca las que no quieras, toca
**Instalar** y espera: baja Python si no lo tienes, la voz y el traductor, así que tarda unos minutos.

Al final Windows te pregunta si das permiso: toca **Sí**. Es para que el Noax pueda conectarse a la
compu por el Wi-Fi de casa.

**4. ¡Listo!** 🎉

Ya puedes cerrar la ventana de PowerShell. La app queda abierta y, si dejaste marcado
*Abrir con Windows*, arranca sola cada vez que prendes la compu.

> **¿Prefieres sin PowerShell?** Baja `Instalar-Audiolibros.cmd` de *Releases*, clic derecho →
> *Propiedades* → marca *Desbloquear* → *Aceptar*, y ábrelo con doble clic.

## 📖 Audiolibros para el Noax (Android)

<img src="capturas/aura-musica.jpg" alt="Capítulos en la app de música del Noax" width="220" align="right" />

**Qué hace**

- Lista los libros EPUB/PDF que tienes en el dispositivo.
- Te deja elegir cuánto generar según el espacio libre.
- Detecta si el libro está en inglés o en español y usa la voz de ese idioma.
- Guarda los MP3 en `Música/Audiolibros/<libro>/`, listos para la app de música.
- Funciona en el Noax y en cualquier Android 5 o más nuevo.

<br clear="right" />

### Instalar en el Noax

1. En el navegador del Noax, entra a `http://192.168.x.x:8765` (la ventana de la PC muestra la
   dirección) y toca **Descargar la app**. También puedes bajar `Audiolibros.apk` de *Releases*.
2. Abre **Audiolibros.apk** desde las descargas.
3. Si pide permiso para **instalar apps desconocidas**, actívalo para el navegador y vuelve.
4. Abre **Audiolibros** y dale permiso para usar los archivos.

### Dónde poner los libros

La app busca los EPUB y PDF en estas carpetas del Noax (y en sus subcarpetas):
`Books`, `Download`, `Documents`, `WifiTransfer` e `import`.

---

## 📶 Conectar por Wi-Fi

1. La compu y el Noax (o el celular) en el **mismo Wi-Fi**.
2. Abre la dirección que muestra la app en la compu, `http://192.168.x.x:8765` (las `x` son los números de tu compu).
3. Desde el navegador de un celular también puedes escuchar sin instalar nada, en
   `http://192.168.x.x:8765/web/`.

La dirección solo funciona dentro de tu Wi-Fi: nadie de afuera puede entrar.

## 🔄 Actualizar y desinstalar

- **Actualizar:** vuelve a pegar la línea de PowerShell de la instalación. El instalador cierra la
  app, la reemplaza y mantiene tus libros.
- **Desinstalar:** *Configuración* → *Aplicaciones* → **Audiolibros** → *Desinstalar*. Se borran la
  app, la voz, el traductor y los audios de la compu. Lo que ya bajaste al Noax se queda.

## 🛟 Problemas frecuentes

<details>
<summary><b>El Noax no encuentra la compu</b></summary>

- Revisa que la compu esté prendida, con la app abierta, y en el mismo Wi-Fi que el Noax.
- Si tocaste *No* cuando Windows pidió permiso al instalar: abre la carpeta
  `%LOCALAPPDATA%\Programs\Audiolibros`, clic derecho en `permitir-red.ps1` →
  *Ejecutar con PowerShell* y toca **Sí**. Marca tu Wi-Fi como *privada* y abre los puertos 8765 y
  8766 solo en redes privadas.
- En un Wi-Fi público (un bar, el trabajo) Windows bloquea la conexión a propósito.
</details>

<details>
<summary><b>Un libro no aparece en el Noax</b></summary>

Muévelo a una de las carpetas de [Dónde poner los libros](#dónde-poner-los-libros) y vuelve a
abrir la app.
</details>

<details>
<summary><b>Genera muy lento</b></summary>

Sin placa NVIDIA usa el procesador: funciona, pero tarda más. Puedes pedir de a un capítulo y
escucharlo mientras se generan los siguientes.
</details>

<details>
<summary><b>Un libro se escucha vacío o raro</b></summary>

Mira los [Límites](#límites): puede ser un PDF escaneado o un EPUB con DRM.
</details>

## Para desarrollar

| Parte | Qué hace | Dónde |
|---|---|---|
| Ventana y servidor | Ventana de Windows + servidor (puerto 8765; aviso UDP 8766) | [`Audiolibros.pyw`](Audiolibros.pyw), [`servidor.py`](servidor.py) |
| Lectura | Lee EPUB/PDF por capítulos | [`libros.py`](libros.py) |
| Voz | Genera los MP3 con Kokoro | [`conversor.py`](conversor.py) |
| Traducción | Inglés → español con NLLB-200 | [`traductor.py`](traductor.py) |
| Pronunciación | Pasa símbolos a palabras (E = mc² → palabras) | [`pronunciar.py`](pronunciar.py) |
| App Android | Java sin Gradle; `android\compilar.ps1` la compila (Java 17 + SDK de Android 28) | [`android/`](android) |
| Versiones | `empaquetar.ps1 [-Publicar]` arma `dist/` y publica una versión nueva | [`empaquetar.ps1`](empaquetar.ps1) |

## Límites

- Los PDF escaneados no tienen texto (hace falta OCR antes).
- Los EPUB con DRM no se pueden leer.
- Las fórmulas largas se leen mal; las simples (E = mc²) se leen en palabras.
