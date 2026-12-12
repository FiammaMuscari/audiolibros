"use strict";

// ---------- utilidades ----------
const $ = (s) => document.querySelector(s);
const CACHE_AUDIOS = "audios-v1";
const MARGEN = 100 * 1024 * 1024; // espacio que siempre dejamos libre en el dispositivo
const guardado = {
  leer(clave, porDefecto) {
    try { const v = localStorage.getItem(clave); return v === null ? porDefecto : JSON.parse(v); } catch { return porDefecto; }
  },
  escribir(clave, valor) { localStorage.setItem(clave, JSON.stringify(valor)); },
};
const esc = (t) => String(t ?? "").replace(/[&<>"']/g, (c) => ({ "&": "&amp;", "<": "&lt;", ">": "&gt;", '"': "&quot;", "'": "&#39;" }[c]));
function tamano(bytes) {
  if (bytes >= 1e9) return (bytes / 1e9).toLocaleString("es", { maximumFractionDigits: 1 }) + " GB";
  if (bytes >= 1e6) return Math.round(bytes / 1e6).toLocaleString("es") + " MB";
  return Math.max(1, Math.round(bytes / 1e3)) + " KB";
}
function duracion(seg) {
  const min = Math.round(seg / 60);
  if (min < 60) return `${Math.max(1, min)} min`;
  const h = Math.floor(min / 60), m = min % 60;
  return m ? `${h} h ${m} min` : `${h} h`;
}
function reloj(seg) {
  seg = Math.max(0, Math.floor(seg || 0));
  const h = Math.floor(seg / 3600), m = Math.floor((seg % 3600) / 60), s = seg % 60;
  return (h ? h + ":" + String(m).padStart(2, "0") : m) + ":" + String(s).padStart(2, "0");
}
let temporizadorAviso;
function avisar(texto, ms = 4000) {
  const a = $("#aviso");
  a.textContent = texto;
  a.hidden = false;
  clearTimeout(temporizadorAviso);
  temporizadorAviso = setTimeout(() => (a.hidden = true), ms);
}

// ---------- servidor (la compu) ----------
let enLinea = true;
function marcarConexion(ok) {
  enLinea = ok;
  $("#conexion").hidden = ok;
}
async function api(ruta, opciones = {}) {
  let r;
  try {
    r = await fetch("/api" + ruta, opciones);
  } catch {
    marcarConexion(false);
    throw new Error("No hay conexión con la compu. ¿Está prendida?");
  }
  marcarConexion(true);
  if (!r.ok) {
    let mensaje = "Algo salió mal en la compu.";
    try { mensaje = (await r.json()).detail || mensaje; } catch {}
    throw new Error(mensaje);
  }
  return r.json();
}
const enviarJSON = (metodo, cuerpo) => ({ method: metodo, headers: { "Content-Type": "application/json" }, body: JSON.stringify(cuerpo) });

async function traerLibros() {
  try {
    const libros = await api("/libros");
    guardado.escribir("meta:libros", libros);
    return libros;
  } catch (e) {
    const copia = guardado.leer("meta:libros", null);
    if (copia) return copia;
    throw e;
  }
}
async function traerLibro(id) {
  try {
    const libro = await api("/libros/" + id);
    guardado.escribir("meta:" + id, libro);
    return libro;
  } catch (e) {
    const copia = guardado.leer("meta:" + id, null);
    if (copia) return copia;
    throw e;
  }
}

// ---------- almacenamiento en el dispositivo ----------
const urlAudio = (id, n) => `/api/libros/${id}/audio/${n}`;
async function capitulosLocales(id) {
  const cache = await caches.open(CACHE_AUDIOS);
  const locales = new Set();
  for (const pedido of await cache.keys()) {
    const m = new URL(pedido.url).pathname.match(/^\/api\/libros\/([^/]+)\/audio\/(\d+)$/);
    if (m && m[1] === id) locales.add(Number(m[2]));
  }
  return locales;
}
async function espacio() {
  if (!navigator.storage?.estimate) return null;
  const { quota = 0, usage = 0 } = await navigator.storage.estimate();
  return { libre: Math.max(0, quota - usage), usado: usage, total: quota };
}
async function borrarLocal(id, n) {
  const cache = await caches.open(CACHE_AUDIOS);
  await cache.delete(urlAudio(id, n));
}

// ---------- descargas ----------
// Por cada libro, la lista de capítulos pedidos que todavía no bajaron al dispositivo.
const pendientes = (id) => guardado.leer("pend:" + id, []);
const fijarPendientes = (id, lista) => guardado.escribir("pend:" + id, [...new Set(lista)].sort((a, b) => a - b));
let sincronizando = false;
let descargandoAhora = null; // {id, n}

async function sincronizar() {
  if (sincronizando) return;
  sincronizando = true;
  try {
    const ids = Object.keys(localStorage).filter((k) => k.startsWith("pend:")).map((k) => k.slice(5));
    for (const id of ids) {
      let lista = pendientes(id);
      if (!lista.length) { localStorage.removeItem("pend:" + id); continue; }
      const libro = await api("/libros/" + id).catch(() => null);
      if (!libro) continue;
      guardado.escribir("meta:" + id, libro);
      const locales = await capitulosLocales(id);
      const reencolar = [];
      for (const n of lista) {
        const cap = libro.capitulos[n - 1];
        if (!cap || locales.has(n)) { lista = lista.filter((x) => x !== n); continue; }
        if (cap.estado === "sin_convertir") reencolar.push(n); // la compu se reinició
        if (cap.estado === "error") {
          avisar(`No se pudo convertir «${cap.titulo}»: ${cap.mensaje}`, 7000);
          lista = lista.filter((x) => x !== n);
        }
      }
      if (reencolar.length) await api(`/libros/${id}/convertir`, enviarJSON("POST", { capitulos: reencolar })).catch(() => {});
      fijarPendientes(id, lista);
      for (const n of lista) {
        const cap = libro.capitulos[n - 1];
        if (cap.estado !== "listo") continue;
        const ok = await descargar(id, n, cap.bytes);
        if (!ok) break;
        fijarPendientes(id, pendientes(id).filter((x) => x !== n));
      }
    }
  } finally {
    sincronizando = false;
    if (vistaActual) vistaActual.refrescar?.();
  }
}

async function descargar(id, n, bytes) {
  const lugar = await espacio();
  if (lugar && bytes > lugar.libre - MARGEN) {
    fijarPendientes(id, []);
    avisar("No queda espacio en el dispositivo. Borra capítulos ya escuchados y vuelve a intentarlo.", 8000);
    return false;
  }
  descargandoAhora = { id, n };
  vistaActual?.refrescar?.();
  try {
    const r = await fetch(urlAudio(id, n));
    if (!r.ok) throw new Error();
    const cache = await caches.open(CACHE_AUDIOS);
    await cache.put(urlAudio(id, n), r);
    return true;
  } catch (e) {
    if (e?.name === "QuotaExceededError") {
      fijarPendientes(id, []);
      avisar("Se llenó el espacio del dispositivo. Borra capítulos ya escuchados.", 8000);
    }
    return false;
  } finally {
    descargandoAhora = null;
  }
}
setInterval(() => { if (document.visibilityState === "visible") sincronizar(); }, 2500);

// ---------- vistas ----------
let vistaActual = null;

async function vistaBiblioteca() {
  const vista = $("#vista");
  vista.innerHTML = `<p class="sub">Cargando…</p>`;
  let libros = [];
  try { libros = await traerLibros(); } catch (e) { vista.innerHTML = `<p class="vacio">${esc(e.message)}</p>`; }
  const lugar = await espacio();
  vista.innerHTML = `
    <div class="panel">
      <h2>Agregar un libro</h2>
      <p class="sub">EPUB o PDF. Se sube a la compu y ahí se convierte en audio.</p>
      <label class="boton principal ancho" style="display:flex;align-items:center;justify-content:center">
        Elegir archivo<input id="archivo" type="file" accept=".epub,.pdf,application/epub+zip,application/pdf" hidden>
      </label>
    </div>
    ${lugar ? `<p class="sub">Espacio libre en este dispositivo: <b>${tamano(lugar.libre)}</b> · la app usa ${tamano(lugar.usado)}</p>` : ""}
    <div id="libros"></div>`;
  const cont = $("#libros");
  if (!libros.length) cont.innerHTML = `<p class="vacio">Todavía no hay libros.</p>`;
  for (const l of libros) {
    const locales = await capitulosLocales(l.id);
    const pos = guardado.leer("pos:" + l.id, null);
    const a = document.createElement("a");
    a.className = "panel libro";
    a.href = "#/libro/" + l.id;
    a.innerHTML = `<div class="titulo">${esc(l.titulo)}</div>
      <div class="datos">${l.autor ? esc(l.autor) + " · " : ""}${l.total} capítulos · ${locales.size} en el dispositivo${pos ? ` · vas por el ${pos.n}` : ""}</div>`;
    cont.append(a);
  }
  $("#archivo")?.addEventListener("change", async (ev) => {
    const archivo = ev.target.files[0];
    if (!archivo) return;
    const datos = new FormData();
    datos.append("archivo", archivo);
    avisar("Subiendo y leyendo el libro…", 60000);
    try {
      const libro = await api("/libros", { method: "POST", body: datos });
      avisar(`Listo: ${libro.capitulos.length} capítulos.`);
      location.hash = "#/libro/" + libro.id;
    } catch (e) {
      avisar(e.message, 8000);
    }
  });
  vistaActual = null;
}

async function vistaLibro(id) {
  const vista = $("#vista");
  vista.innerHTML = `<p class="sub">Cargando…</p>`;
  let libro;
  try { libro = await traerLibro(id); } catch (e) { vista.innerHTML = `<p class="vacio">${esc(e.message)}</p>`; return; }
  const voces = await api("/voces").catch(() => guardado.leer("meta:voces", []));
  guardado.escribir("meta:voces", voces);

  const prefs = guardado.leer("sel:" + id, { modo: "siguientes", cuantos: 3, elegidos: [] });
  const elegidos = new Set(prefs.elegidos);
  let locales = await capitulosLocales(id);
  let lugar = await espacio();

  vista.innerHTML = `
    <h1>${esc(libro.titulo)}</h1>
    <p class="sub">${libro.autor ? esc(libro.autor) + " · " : ""}${libro.capitulos.length} capítulos</p>
    <div class="fila-botones" style="margin-bottom:14px">
      <button id="escuchar" class="principal" style="flex:1"></button>
    </div>
    <div class="panel">
      <h2>Preparar para escuchar</h2>
      <div class="espacio"><span>Espacio libre en este dispositivo</span><b id="libre"></b></div>
      <div class="medidor"><div id="medidor"></div></div>
      <label class="opcion"><input type="radio" name="modo" value="siguientes">
        <span>Los próximos <input id="cuantos" type="number" min="1" inputmode="numeric"> capítulos</span></label>
      <label class="opcion"><input type="radio" name="modo" value="todo"> <span>El libro completo</span></label>
      <label class="opcion"><input type="radio" name="modo" value="elegir"> <span>Elegir capítulos de la lista</span></label>
      <div id="calculo" class="calculo"></div>
      <button id="preparar" class="principal ancho">Preparar y descargar</button>
      <button id="detener" class="ancho" style="margin-top:8px" hidden>Detener la conversión</button>
    </div>
    <div class="panel">
      <h2>Capítulos</h2>
      <ul id="capitulos" class="capitulos"></ul>
    </div>
    <div class="panel">
      <h2>Opciones</h2>
      <label for="voz" class="sub" style="display:block;margin-bottom:6px">Voz para los próximos capítulos</label>
      <select id="voz"></select>
      <label class="casilla" style="margin-top:8px"><input id="autoborrar" type="checkbox"> Borrar del dispositivo cada capítulo al terminar de escucharlo</label>
      <div class="fila-botones" style="margin-top:8px">
        <button id="borrar-escuchados">Borrar los ya escuchados</button>
        <button id="borrar-local">Borrar todo del dispositivo</button>
        <button id="borrar-compu" class="peligro">Quitar de la compu</button>
      </div>
    </div>`;

  const elVoz = $("#voz");
  elVoz.innerHTML = voces
    .filter((v) => v.idioma === libro.idioma || v.id === libro.voz)
    .concat(voces.filter((v) => v.idioma !== libro.idioma && v.id !== libro.voz))
    .map((v) => `<option value="${v.id}" ${v.id === libro.voz ? "selected" : ""}>${esc(v.nombre)}</option>`)
    .join("");
  elVoz.onchange = async () => {
    try { libro = await api(`/libros/${id}/voz`, enviarJSON("PUT", { voz: elVoz.value })); avisar("Voz cambiada. Se usa en los capítulos que falta convertir."); }
    catch (e) { avisar(e.message); }
  };
  $("#autoborrar").checked = guardado.leer("autoborrar:" + id, false);
  $("#autoborrar").onchange = (e) => guardado.escribir("autoborrar:" + id, e.target.checked);
  document.querySelector(`input[name=modo][value=${prefs.modo}]`).checked = true;
  $("#cuantos").value = prefs.cuantos;

  const tamCap = (c) => (c.estado === "listo" ? c.bytes : c.bytes_estimados) || 0;
  const durCap = (c) => (c.estado === "listo" ? c.segundos : c.segundos_estimados) || 0;
  const posicion = () => guardado.leer("pos:" + id, { n: 1, t: 0 });

  function seleccion() {
    const modo = document.querySelector("input[name=modo]:checked").value;
    const faltan = libro.capitulos.filter((c) => !locales.has(c.n));
    if (modo === "todo") return faltan;
    if (modo === "elegir") return faltan.filter((c) => elegidos.has(c.n));
    const desde = posicion().n;
    const cuantos = Math.max(1, parseInt($("#cuantos").value) || 1);
    return faltan.filter((c) => c.n >= desde).slice(0, cuantos);
  }

  function guardarPrefs() {
    guardado.escribir("sel:" + id, {
      modo: document.querySelector("input[name=modo]:checked").value,
      cuantos: Math.max(1, parseInt($("#cuantos").value) || 1),
      elegidos: [...elegidos],
    });
  }

  function calcular() {
    const sel = seleccion();
    const bytes = sel.reduce((s, c) => s + tamCap(c), 0);
    const seg = sel.reduce((s, c) => s + durCap(c), 0);
    const calculo = $("#calculo");
    const boton = $("#preparar");
    calculo.className = "calculo";
    if (!sel.length) {
      calculo.textContent = document.querySelector("input[name=modo]:checked").value === "elegir"
        ? "Marca en la lista los capítulos que quieres."
        : "Esos capítulos ya están en el dispositivo.";
      boton.disabled = true;
      return;
    }
    const disponible = lugar ? lugar.libre - MARGEN : Infinity;
    const texto = `${sel.length} ${sel.length === 1 ? "capítulo" : "capítulos"} · ${duracion(seg)} de audio · unos ${tamano(bytes)}.`;
    if (bytes <= disponible) {
      calculo.textContent = texto + (lugar ? ` Después quedarán ${tamano(lugar.libre - bytes)} libres.` : "");
      boton.disabled = false;
      return;
    }
    // No alcanza: cuántos caben en orden
    let suma = 0, caben = 0;
    for (const c of sel) { if (suma + tamCap(c) > disponible) break; suma += tamCap(c); caben++; }
    calculo.className = "calculo mal";
    calculo.innerHTML = `${esc(texto)} No alcanza el espacio: se pueden usar ${tamano(Math.max(0, disponible))} ` +
      `(se dejan ${tamano(MARGEN)} libres para el resto del dispositivo). ` +
      (caben ? `${caben === 1 ? "Cabe 1 capítulo" : `Caben ${caben} capítulos`}. <button class="boton-chico" id="usar-caben">Preparar ${caben}</button>`
             : "Borra capítulos ya escuchados para hacer lugar.");
    boton.disabled = true;
    $("#usar-caben")?.addEventListener("click", () => {
      const primeros = sel.slice(0, caben);
      if (document.querySelector("input[name=modo]:checked").value === "elegir") {
        elegidos.clear(); primeros.forEach((c) => elegidos.add(c.n));
      } else {
        document.querySelector("input[name=modo][value=siguientes]").checked = true;
        $("#cuantos").value = caben;
        // "los próximos" cuenta desde donde vas; si los elegidos no empiezan ahí, los marcamos a mano
        if (seleccion().map((c) => c.n).join() !== primeros.map((c) => c.n).join()) {
          document.querySelector("input[name=modo][value=elegir]").checked = true;
          elegidos.clear(); primeros.forEach((c) => elegidos.add(c.n));
        }
      }
      guardarPrefs(); pintar();
    });
  }

  function etiqueta(c) {
    if (locales.has(c.n)) return `<span class="etiqueta local">En el dispositivo</span>`;
    if (descargandoAhora && descargandoAhora.id === id && descargandoAhora.n === c.n) return `<span class="etiqueta trabajando">Descargando</span>`;
    if (c.estado === "convirtiendo") return `<span class="etiqueta trabajando">Convirtiendo ${Math.round(c.progreso * 100)}%</span>`;
    if (c.estado === "en_cola") return `<span class="etiqueta trabajando">En espera</span>`;
    if (c.estado === "listo") return pendientes(id).includes(c.n) ? `<span class="etiqueta trabajando">Por descargar</span>` : `<span class="etiqueta">En la compu</span>`;
    if (c.estado === "error") return `<span class="etiqueta error">Error</span>`;
    return "";
  }

  function pintar() {
    const modo = document.querySelector("input[name=modo]:checked").value;
    const pos = posicion();
    const escuchados = new Set(guardado.leer("esc:" + id, []));
    $("#libre").textContent = lugar ? tamano(lugar.libre) : "no se puede saber";
    $("#medidor").style.width = lugar && lugar.total ? Math.min(100, (lugar.usado / lugar.total) * 100) + "%" : "0";
    $("#escuchar").textContent = guardado.leer("pos:" + id, null) ? `Seguir escuchando (capítulo ${pos.n})` : "Empezar a escuchar";
    const trabajando = libro.capitulos.some((c) => c.estado === "convirtiendo" || c.estado === "en_cola");
    $("#detener").hidden = !trabajando;
    $("#capitulos").innerHTML = libro.capitulos.map((c) => {
      const clases = ["capitulo", c.n === pos.n ? "actual" : "", escuchados.has(c.n) ? "escuchado" : ""].join(" ");
      const casilla = modo === "elegir" && !locales.has(c.n)
        ? `<input type="checkbox" data-elegir="${c.n}" ${elegidos.has(c.n) ? "checked" : ""} aria-label="Elegir ${esc(c.titulo)}">` : "";
      const acciones = locales.has(c.n)
        ? `<button data-borrar="${c.n}" aria-label="Borrar del dispositivo">🗑</button>` : "";
      const puedeOir = locales.has(c.n) || (enLinea && c.estado === "listo");
      return `<li class="${clases}">${casilla}
        <div class="info" ${puedeOir ? `data-oir="${c.n}" role="button" tabindex="0"` : ""}>
          <div class="nombre">${c.n}. ${esc(c.titulo)}</div>
          <div class="detalle">${duracion(durCap(c))} · ${c.estado === "listo" ? "" : "unos "}${tamano(tamCap(c))} ${etiqueta(c)}</div>
        </div>${acciones}</li>`;
    }).join("");
    calcular();
  }

  $("#capitulos").addEventListener("click", async (ev) => {
    const elegir = ev.target.closest("[data-elegir]");
    if (elegir) { const n = Number(elegir.dataset.elegir); elegir.checked ? elegidos.add(n) : elegidos.delete(n); guardarPrefs(); calcular(); return; }
    const borrar = ev.target.closest("[data-borrar]");
    if (borrar) { await borrarLocal(id, Number(borrar.dataset.borrar)); await refrescar(); return; }
    const oir = ev.target.closest("[data-oir]");
    if (oir) reproducir(libro, Number(oir.dataset.oir), 0);
  });
  document.querySelectorAll("input[name=modo]").forEach((r) => (r.onchange = () => { guardarPrefs(); pintar(); }));
  $("#cuantos").oninput = () => { guardarPrefs(); calcular(); };

  $("#preparar").onclick = async () => {
    const sel = seleccion();
    if (!sel.length) return;
    $("#preparar").disabled = true;
    try {
      navigator.storage?.persist?.();
      fijarPendientes(id, [...pendientes(id), ...sel.map((c) => c.n)]);
      libro = await api(`/libros/${id}/convertir`, enviarJSON("POST", { capitulos: sel.map((c) => c.n) }));
      avisar("La compu está convirtiendo. Los capítulos bajan solos al dispositivo con la app abierta.", 6000);
      pintar();
      sincronizar();
    } catch (e) {
      avisar(e.message, 6000);
      $("#preparar").disabled = false;
    }
  };
  $("#detener").onclick = async () => {
    fijarPendientes(id, pendientes(id).filter((n) => libro.capitulos[n - 1]?.estado === "listo"));
    try { libro = await api(`/libros/${id}/cancelar`, { method: "POST" }); pintar(); } catch (e) { avisar(e.message); }
  };
  $("#escuchar").onclick = () => { const p = posicion(); reproducir(libro, p.n, p.t); };
  $("#borrar-escuchados").onclick = async () => {
    const escuchados = guardado.leer("esc:" + id, []);
    const actual = posicion().n;
    let liberado = 0;
    for (const n of escuchados) if (locales.has(n) && n !== actual) { await borrarLocal(id, n); liberado++; }
    avisar(liberado ? `Se borraron ${liberado} capítulos del dispositivo.` : "No hay capítulos escuchados en el dispositivo.");
    await refrescar();
  };
  $("#borrar-local").onclick = async () => {
    if (!confirm("¿Borrar de este dispositivo todos los capítulos de este libro? En la compu siguen guardados.")) return;
    for (const n of locales) await borrarLocal(id, n);
    fijarPendientes(id, []);
    await refrescar();
  };
  $("#borrar-compu").onclick = async () => {
    if (!confirm("¿Quitar este libro y sus audios de la compu? Lo que ya bajó al dispositivo se queda.")) return;
    try { await api("/libros/" + id, { method: "DELETE" }); localStorage.removeItem("pend:" + id); location.hash = "#/"; }
    catch (e) { avisar(e.message); }
  };

  async function refrescar() {
    try { libro = await traerLibro(id); } catch {}
    locales = await capitulosLocales(id);
    lugar = await espacio();
    if (document.activeElement?.id !== "cuantos") pintar(); else calcular();
  }
  vistaActual = { id, refrescar };
  pintar();
  // Mientras la compu convierte, actualizamos el progreso.
  const latido = setInterval(() => {
    if (vistaActual?.refrescar !== refrescar) return clearInterval(latido);
    if (document.visibilityState === "visible" && libro.capitulos.some((c) => ["convirtiendo", "en_cola"].includes(c.estado))) refrescar();
  }, 3000);
}

// ---------- reproductor ----------
const audio = $("#audio");
let sonando = null; // {libro, n}
let urlBlob = null;

async function reproducir(libro, n, desde = 0) {
  const cap = libro.capitulos[n - 1];
  if (!cap) return;
  const cache = await caches.open(CACHE_AUDIOS);
  const guardadoLocal = await cache.match(urlAudio(libro.id, n));
  let fuente;
  if (guardadoLocal) {
    if (urlBlob) URL.revokeObjectURL(urlBlob);
    urlBlob = URL.createObjectURL(await guardadoLocal.blob());
    fuente = urlBlob;
  } else if (enLinea && cap.estado === "listo") {
    fuente = urlAudio(libro.id, n);
  } else {
    avisar("Ese capítulo todavía no está en el dispositivo. Prepáralo primero.", 6000);
    return;
  }
  sonando = { libro, n };
  guardado.escribir("pos:" + libro.id, { n, t: desde });
  audio.src = fuente;
  audio.playbackRate = guardado.leer("velocidad", 1);
  audio.addEventListener("loadedmetadata", () => { if (desde) audio.currentTime = desde; }, { once: true });
  audio.play().catch(() => {});
  $("#reproductor").hidden = false;
  $("#rep-capitulo").textContent = `${n}. ${cap.titulo}`;
  $("#rep-libro").textContent = libro.titulo;
  if ("mediaSession" in navigator) {
    navigator.mediaSession.metadata = new MediaMetadata({ title: cap.titulo, artist: libro.autor || "", album: libro.titulo });
  }
  vistaActual?.refrescar?.();
}

function guardarPosicion() {
  if (sonando && audio.currentTime) guardado.escribir("pos:" + sonando.libro.id, { n: sonando.n, t: Math.floor(audio.currentTime) });
}
setInterval(() => { if (!audio.paused) guardarPosicion(); }, 5000);
audio.addEventListener("pause", guardarPosicion);
document.addEventListener("visibilitychange", guardarPosicion);

audio.addEventListener("timeupdate", () => {
  if (!audio.duration) return;
  if (!arrastrando) $("#rep-barra").value = Math.round((audio.currentTime / audio.duration) * 1000);
  $("#rep-actual").textContent = reloj(audio.currentTime);
  $("#rep-total").textContent = reloj(audio.duration);
});
audio.addEventListener("play", () => { $("#rep-play").textContent = "❚❚"; $("#rep-play").setAttribute("aria-label", "Pausar"); });
audio.addEventListener("pause", () => { $("#rep-play").textContent = "▶"; $("#rep-play").setAttribute("aria-label", "Reproducir"); });
audio.addEventListener("ended", async () => {
  if (!sonando) return;
  const { libro, n } = sonando;
  const escuchados = new Set(guardado.leer("esc:" + libro.id, []));
  escuchados.add(n);
  guardado.escribir("esc:" + libro.id, [...escuchados]);
  const siguiente = n + 1;
  if (siguiente > libro.capitulos.length) {
    guardado.escribir("pos:" + libro.id, { n, t: 0 });
    avisar("Terminaste el libro.");
    return;
  }
  guardado.escribir("pos:" + libro.id, { n: siguiente, t: 0 });
  await reproducir(guardado.leer("meta:" + libro.id, libro), siguiente, 0);
  if (guardado.leer("autoborrar:" + libro.id, false)) await borrarLocal(libro.id, n);
  vistaActual?.refrescar?.();
});

let arrastrando = false;
$("#rep-barra").addEventListener("input", () => (arrastrando = true));
$("#rep-barra").addEventListener("change", (e) => {
  arrastrando = false;
  if (audio.duration) audio.currentTime = (e.target.value / 1000) * audio.duration;
});
$("#rep-play").onclick = () => (audio.paused ? audio.play() : audio.pause());
$("#rep-atras").onclick = () => (audio.currentTime = Math.max(0, audio.currentTime - 15));
$("#rep-adelante").onclick = () => (audio.currentTime = Math.min(audio.duration || 0, audio.currentTime + 30));
$("#rep-siguiente").onclick = () => { if (sonando) reproducir(guardado.leer("meta:" + sonando.libro.id, sonando.libro), sonando.n + 1, 0); };
const VELOCIDADES = [0.8, 0.9, 1, 1.1, 1.25, 1.5, 1.75, 2];
function pintarVelocidad() { $("#rep-velocidad").textContent = String(guardado.leer("velocidad", 1)).replace(".", ",") + "×"; }
$("#rep-velocidad").onclick = () => {
  const actual = guardado.leer("velocidad", 1);
  const v = VELOCIDADES[(VELOCIDADES.indexOf(actual) + 1) % VELOCIDADES.length];
  guardado.escribir("velocidad", v);
  audio.playbackRate = v;
  pintarVelocidad();
};
pintarVelocidad();
if ("mediaSession" in navigator) {
  navigator.mediaSession.setActionHandler("play", () => audio.play());
  navigator.mediaSession.setActionHandler("pause", () => audio.pause());
  navigator.mediaSession.setActionHandler("seekbackward", () => (audio.currentTime = Math.max(0, audio.currentTime - 15)));
  navigator.mediaSession.setActionHandler("seekforward", () => (audio.currentTime += 30));
  navigator.mediaSession.setActionHandler("nexttrack", () => $("#rep-siguiente").click());
}

// ---------- navegación ----------
function navegar() {
  const m = location.hash.match(/^#\/libro\/([\w-]+)/);
  vistaActual = null;
  if (m) vistaLibro(m[1]); else vistaBiblioteca();
  window.scrollTo(0, 0);
}
window.addEventListener("hashchange", navegar);
window.addEventListener("online", () => sincronizar());
navegar();
sincronizar();
if ("serviceWorker" in navigator) navigator.serviceWorker.register("sw.js").catch(() => {});
