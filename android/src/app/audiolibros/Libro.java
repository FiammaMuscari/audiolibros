package app.audiolibros;

import android.app.Activity;
import android.app.AlertDialog;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.View;
import android.widget.AdapterView;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.ImageButton;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Spinner;
import android.widget.TextView;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.TreeSet;

/**
 * Un libro: la compu genera el audio y el Aura lo baja, por capítulo (ícono al lado de cada uno)
 * o el libro entero en un solo archivo.
 */
public class Libro extends Activity implements Bajador.Oyente {
    private File archivo;
    private String id;
    private JSONObject libro;
    private JSONArray voces;
    private final Handler reloj = new Handler(Looper.getMainLooper());
    private boolean visible;

    private LinearLayout raiz, contenido;
    private TextView estado, libre, enteroDetalle;
    private Button enteroBoton, detener;
    private CheckBox traducir;
    private Spinner voz;
    private final List<TextView> detalles = new ArrayList<>();
    private final List<ImageButton> iconos = new ArrayList<>();
    private final List<Integer> iconoActual = new ArrayList<>();

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        archivo = new File(getIntent().getStringExtra("ruta"));
        ScrollView desplazable = new ScrollView(this);
        desplazable.setBackgroundColor(Ui.BLANCO);
        raiz = Ui.columna(this);
        int m = Ui.dp(this, 16);
        raiz.setPadding(m, m, m, m);
        desplazable.addView(raiz);
        raiz.addView(Ui.texto(this, Datos.nombreSinExtension(archivo), 22, true));
        estado = Ui.texto(this, "Preparando…", 17, false);
        raiz.addView(estado, Ui.ancho(this, 8));
        contenido = Ui.columna(this);
        raiz.addView(contenido, Ui.ancho(this, 8));
        setContentView(desplazable);
        cargar();
    }

    @Override
    protected void onResume() {
        super.onResume();
        visible = true;
        Bajador.escuchar(this);
        reloj.post(latido);
    }

    @Override
    protected void onPause() {
        super.onPause();
        visible = false;
        Bajador.dejar(this);
        reloj.removeCallbacks(latido);
    }

    private void mostrarEstado(String s) {
        runOnUiThread(() -> {
            estado.setVisibility(s == null ? View.GONE : View.VISIBLE);
            if (s != null) estado.setText(s);
        });
    }

    // ---------- carga: huella, compu, subida ----------
    private void cargar() {
        new Thread(() -> {
            try {
                id = Datos.idGuardado(this, archivo);
                if (id == null) {
                    mostrarEstado("Leyendo el archivo…");
                    id = Red.huella(archivo);
                    Datos.idGuardado(this, archivo, id);
                }
                String compu = Datos.servidor(this);
                if (compu == null) {
                    mostrarEstado("Buscando la compu en el Wi-Fi…");
                    compu = Red.buscarCompu(this);
                    if (compu == null) throw new java.io.IOException("No encuentro la compu. Revisa que esté prendida, con la app Audiolibros abierta y en el mismo Wi-Fi.");
                    Datos.servidor(this, compu);
                }
                JSONObject l;
                try {
                    l = Red.get(compu + "/api/libros/" + id);
                } catch (Red.ErrorCompu e) {
                    if (e.codigo != 404) throw e;
                    mostrarEstado("Enviando el libro a la compu…");
                    l = Red.subir(compu + "/api/libros", archivo, (hecho, total) -> {
                        int p = (int) (hecho * 100 / Math.max(1, total));
                        mostrarEstado(p < 100 ? "Enviando el libro a la compu… " + p + "%" : "La compu está leyendo el libro…");
                    });
                }
                try { voces = Red.get(compu + "/api/voces").getJSONArray("lista"); } catch (Exception ignored) {}
                Datos.libro(this, id, l);
                libro = l;
                mostrarEstado(null);
                runOnUiThread(this::pintar);
            } catch (Exception e) {
                Datos.servidor(this, null);
                JSONObject guardado = id == null ? null : Datos.libro(this, id);
                if (guardado != null) {
                    libro = guardado;
                    mostrarEstado("Sin conexión con la compu: se muestra lo último que se sabe.");
                    runOnUiThread(this::pintar);
                } else {
                    mostrarEstado(e.getMessage());
                    runOnUiThread(() -> contenido.addView(Ui.boton(this, "Reintentar", v -> { contenido.removeAllViews(); cargar(); }), Ui.ancho(this, 12)));
                }
            }
        }).start();
    }

    // ---------- pantalla ----------
    private JSONArray caps() { return libro.optJSONArray("capitulos"); }

    private boolean ingles() { return "en".equals(libro.optString("idioma")); }

    private void pintar() {
        contenido.removeAllViews();
        detalles.clear();
        iconos.clear();
        iconoActual.clear();
        String autor = libro.optString("autor");
        int total = caps().length();
        contenido.addView(Ui.gris(this, (autor.isEmpty() ? "" : autor + " · ") + total + " capítulos · "
                + (ingles() ? "en inglés" : "en español")));
        libre = Ui.gris(this, "");
        contenido.addView(libre);

        // --- idioma y voz ---
        LinearLayout opciones = Ui.caja(this);
        if (ingles()) {
            traducir = new CheckBox(this);
            traducir.setText("Traducir al español (si no, se lee en inglés)");
            traducir.setTextSize(17);
            traducir.setTextColor(Ui.NEGRO);
            traducir.setChecked(libro.optBoolean("traducir"));
            traducir.setOnCheckedChangeListener((v, si) -> cambiarTraduccion(si));
            opciones.addView(traducir);
        }
        if (voces != null) {
            opciones.addView(Ui.gris(this, "Voz"), Ui.ancho(this, 6));
            voz = new Spinner(this);
            opciones.addView(voz);
            pintarVoces();
        }
        contenido.addView(opciones, Ui.ancho(this, 10));

        // --- libro entero ---
        LinearLayout caja = Ui.caja(this);
        caja.addView(Ui.texto(this, "Libro entero en un archivo", 19, true));
        enteroDetalle = Ui.texto(this, "", 16, false);
        caja.addView(enteroDetalle, Ui.ancho(this, 4));
        enteroBoton = Ui.principal(this, "Bajar el libro entero", v -> pedirEntero());
        caja.addView(enteroBoton, Ui.ancho(this, 8));
        detener = Ui.boton(this, "Detener la conversión", v -> detener());
        caja.addView(detener, Ui.ancho(this, 8));
        contenido.addView(caja, Ui.ancho(this, 10));

        // --- capítulos ---
        contenido.addView(Ui.texto(this, "Por capítulo", 19, true), Ui.ancho(this, 16));
        contenido.addView(Ui.gris(this, "Toca el ícono para generar y bajar ese capítulo. Se guardan en Música › Audiolibros."));
        for (int i = 0; i < total; i++) {
            JSONObject c = caps().optJSONObject(i);
            final int n = c.optInt("n");
            LinearLayout fila = Ui.fila(this);
            LinearLayout textos = Ui.columna(this);
            textos.addView(Ui.texto(this, n + ". " + c.optString("titulo"), 16, false));
            TextView d = Ui.gris(this, "");
            detalles.add(d);
            textos.addView(d);
            fila.addView(textos, Ui.peso(this, 1, 0));
            ImageButton icono = new ImageButton(this);
            icono.setBackgroundColor(Ui.BLANCO);
            icono.setImageResource(R.drawable.bajar);
            icono.setContentDescription("Bajar el capítulo " + n);
            icono.setMinimumWidth(Ui.dp(this, 56));
            icono.setMinimumHeight(Ui.dp(this, 56));
            icono.setOnClickListener(v -> tocarCapitulo(n));
            iconos.add(icono);
            iconoActual.add(R.drawable.bajar);
            fila.addView(icono);
            fila.setPadding(0, Ui.dp(this, 6), 0, Ui.dp(this, 6));
            contenido.addView(Ui.linea(this));
            contenido.addView(fila);
        }
        contenido.addView(Ui.boton(this, "Borrar del Aura los audios de este libro", v -> borrarLocales()), Ui.ancho(this, 20));
        refrescarEstados();
    }

    private void pintarVoces() {
        boolean espanol = !ingles() || libro.optBoolean("traducir");
        List<String> nombres = new ArrayList<>();
        final List<String> ids = new ArrayList<>();
        int actual = 0;
        for (int i = 0; i < voces.length(); i++) {
            JSONObject v = voces.optJSONObject(i);
            if (espanol != "es".equals(v.optString("idioma"))) continue;
            if (v.optString("id").equals(libro.optString("voz"))) actual = ids.size();
            ids.add(v.optString("id"));
            nombres.add(v.optString("nombre"));
        }
        ArrayAdapter<String> a = new ArrayAdapter<>(this, android.R.layout.simple_spinner_item, nombres);
        a.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        voz.setOnItemSelectedListener(null);
        voz.setAdapter(a);
        voz.setSelection(actual, false);
        voz.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            public void onItemSelected(AdapterView<?> p, View v, int pos, long x) {
                if (ids.get(pos).equals(libro.optString("voz"))) return;
                enviar("PUT", "/voz", objeto("voz", ids.get(pos)), "Voz cambiada. Se usa en lo que falta generar.");
            }
            public void onNothingSelected(AdapterView<?> p) {}
        });
    }

    // ---------- tamaños ----------
    private long bytesCap(JSONObject c) {
        if ("listo".equals(c.optString("estado"))) return c.optLong("bytes");
        long b = c.optLong("bytes_estimados");
        return libro.optBoolean("traducir") ? b * 115 / 100 : b; // el español es algo más largo
    }

    private double segCap(JSONObject c) {
        if ("listo".equals(c.optString("estado"))) return c.optDouble("segundos", 0);
        double s = c.optDouble("segundos_estimados", 0);
        return libro.optBoolean("traducir") ? s * 1.15 : s;
    }

    private long bytesEntero() {
        long b = 0;
        for (int i = 0; i < caps().length(); i++) b += bytesCap(caps().optJSONObject(i));
        return b;
    }

    /** null si hay lugar; si no, el aviso para mostrar. */
    private String faltaEspacio(long bytes) {
        long l = Datos.espacioLibre();
        if (l < 0 || bytes <= l - Datos.MARGEN) return null;
        return "No alcanza el espacio: hacen falta unos " + Ui.tamano(bytes) + " y quedan " + Ui.tamano(Math.max(0, l - Datos.MARGEN))
                + " (se dejan " + Ui.tamano(Datos.MARGEN) + " libres). Borra audios que ya escuchaste.";
    }

    // ---------- acciones ----------
    private void tocarCapitulo(int n) {
        if (Datos.audioExistente(this, id, n) != null) { borrarCapitulo(n); return; }
        if (Datos.pendientes(this, id).contains(n)) { mostrarEstado("Ese capítulo ya está pedido: baja solo cuando la compu lo termine."); return; }
        JSONObject c = caps().optJSONObject(n - 1);
        String aviso = faltaEspacio(bytesCap(c));
        if (aviso != null) { mostrarEstado(aviso); return; }
        TreeSet<Integer> pend = Datos.pendientes(this, id);
        pend.add(n);
        Datos.pendientes(this, id, pend);
        refrescarEstados();
        if ("listo".equals(c.optString("estado"))) { Bajador.despertar(this); return; }
        convertir(Collections.singletonList(n), "La compu está generando el capítulo " + n + ". Baja solo cuando termine.");
    }

    private void pedirEntero() {
        if (Datos.audioEntero(this, id).exists()) { mostrarEstado("El libro entero ya está en el Aura."); return; }
        String aviso = faltaEspacio(bytesEntero());
        if (aviso != null) { mostrarEstado(aviso); return; }
        List<Integer> faltan = new ArrayList<>();
        for (int i = 0; i < caps().length(); i++) {
            JSONObject c = caps().optJSONObject(i);
            if (!"listo".equals(c.optString("estado"))) faltan.add(c.optInt("n"));
        }
        Datos.entero(this, id, true);
        refrescarEstados();
        if (faltan.isEmpty()) { Bajador.despertar(this); return; }
        convertir(faltan, "La compu está generando los " + faltan.size() + " capítulos que faltan. "
                + "Cuando termine, el libro entero baja solo como un archivo.");
    }

    private void convertir(List<Integer> numeros, String ok) {
        new Thread(() -> {
            try {
                actualizar(Red.enviar(Datos.servidor(this) + "/api/libros/" + id + "/convertir", "POST", Bajador.pedido(numeros)));
                mostrarEstado(ok);
            } catch (Exception e) {
                mostrarEstado(e.getMessage() != null ? e.getMessage() : "No se pudo hablar con la compu.");
            }
            Bajador.despertar(this);
        }).start();
    }

    private void detener() {
        TreeSet<Integer> pend = Datos.pendientes(this, id);
        for (int i = 0; i < caps().length(); i++) {
            JSONObject c = caps().optJSONObject(i);
            if (!"listo".equals(c.optString("estado"))) pend.remove(c.optInt("n"));
        }
        Datos.pendientes(this, id, pend);
        Datos.entero(this, id, false);
        enviar("POST", "/cancelar", new JSONObject(), "Conversión detenida.");
    }

    private void cambiarTraduccion(boolean si) {
        enviar("PUT", "/traducir", objeto("traducir", si),
                si ? "Lo que falta generar saldrá en español." : "Lo que falta generar se leerá en inglés.");
    }

    private void enviar(String metodo, String ruta, JSONObject cuerpo, String ok) {
        new Thread(() -> {
            try {
                actualizar(Red.enviar(Datos.servidor(this) + "/api/libros/" + id + ruta, metodo, cuerpo));
                runOnUiThread(() -> { if (voz != null && voces != null) pintarVoces(); });
                mostrarEstado(ok);
            } catch (Exception e) {
                mostrarEstado(e.getMessage() != null ? e.getMessage() : "No se pudo hablar con la compu.");
            }
        }).start();
    }

    private static JSONObject objeto(String clave, Object valor) {
        try { return new JSONObject().put(clave, valor); } catch (org.json.JSONException e) { throw new RuntimeException(e); }
    }

    private void borrar(File f) {
        if (f != null && f.delete()) {
            android.media.MediaScannerConnection.scanFile(this, new String[]{f.getAbsolutePath()}, null, null);
        }
    }

    private void borrarCapitulo(int n) {
        new AlertDialog.Builder(this)
                .setMessage("¿Borrar del Aura el capítulo " + n + "? En la compu sigue guardado y se puede volver a bajar.")
                .setPositiveButton("Borrar", (d, w) -> { borrar(Datos.audioExistente(this, id, n)); refrescarEstados(); })
                .setNegativeButton("Cancelar", null)
                .show();
    }

    private void borrarLocales() {
        TreeSet<Integer> locales = Datos.locales(this, id);
        File entero = Datos.audioEntero(this, id);
        if (locales.isEmpty() && !entero.exists()) { mostrarEstado("No hay audios de este libro en el Aura."); return; }
        new AlertDialog.Builder(this)
                .setMessage("¿Borrar del Aura los audios de este libro? En la compu siguen guardados y se pueden volver a bajar.")
                .setPositiveButton("Borrar", (d, w) -> {
                    for (int n : locales) borrar(Datos.audioExistente(this, id, n));
                    borrar(entero);
                    Datos.pendientes(this, id, new TreeSet<Integer>());
                    Datos.entero(this, id, false);
                    refrescarEstados();
                })
                .setNegativeButton("Cancelar", null)
                .show();
    }

    // ---------- actualización periódica ----------
    private void actualizar(JSONObject l) {
        if (l == null || !l.has("capitulos")) return;
        libro = l;
        Datos.libro(this, id, l);
        runOnUiThread(this::refrescarEstados);
    }

    private final Runnable latido = new Runnable() {
        @Override
        public void run() {
            if (!visible) return;
            if (libro != null && id != null && Datos.servidor(Libro.this) != null
                    && (trabajando() || !Datos.pendientes(Libro.this, id).isEmpty() || Datos.entero(Libro.this, id))) {
                new Thread(() -> {
                    try { actualizar(Red.get(Datos.servidor(Libro.this) + "/api/libros/" + id)); } catch (Exception ignored) {}
                }).start();
            }
            reloj.postDelayed(this, 3000);
        }
    };

    private boolean trabajando() {
        JSONArray c = libro.optJSONArray("capitulos");
        for (int i = 0; c != null && i < c.length(); i++) {
            String e = c.optJSONObject(i).optString("estado");
            if ("convirtiendo".equals(e) || "en_cola".equals(e)) return true;
        }
        return false;
    }

    private String etiqueta(JSONObject c, TreeSet<Integer> locales, TreeSet<Integer> pend) {
        int n = c.optInt("n");
        if (locales.contains(n)) return "En el Aura";
        if ((id + ":" + n).equals(Bajador.bajando)) return "Bajando " + Bajador.porcentaje + "%";
        switch (c.optString("estado")) {
            case "convirtiendo": return "Generando en la compu " + Math.round(c.optDouble("progreso", 0) * 100) + "%";
            case "en_cola": return "En espera en la compu";
            case "listo": return pend.contains(n) ? "Listo, por bajar" : "Listo en la compu";
            case "error": return "Error: " + c.optString("mensaje");
            default: return pend.contains(n) ? "Pedido" : "";
        }
    }

    /** Cambia solo lo que cambió: en tinta electrónica cada redibujo parpadea. */
    private void refrescarEstados() {
        if (libro == null || enteroDetalle == null) return;
        TreeSet<Integer> locales = Datos.locales(this, id);
        TreeSet<Integer> pend = Datos.pendientes(this, id);
        long l = Datos.espacioLibre();
        poner(libre, l >= 0 ? "Espacio libre en el Aura: " + Ui.tamano(l) : "");

        double seg = 0;
        int listos = 0;
        for (int i = 0; i < detalles.size() && i < caps().length(); i++) {
            JSONObject c = caps().optJSONObject(i);
            int n = c.optInt("n");
            boolean listo = "listo".equals(c.optString("estado"));
            if (listo) listos++;
            seg += segCap(c);
            String et = etiqueta(c, locales, pend);
            poner(detalles.get(i), Ui.duracion(segCap(c)) + " · " + (listo || locales.contains(n) ? "" : "unos ")
                    + Ui.tamano(bytesCap(c)) + (et.isEmpty() ? "" : " · " + et));
            int ic = locales.contains(n) ? R.drawable.listo
                    : pend.contains(n) || "convirtiendo".equals(c.optString("estado")) || "en_cola".equals(c.optString("estado"))
                    ? R.drawable.espera : R.drawable.bajar;
            if (iconoActual.get(i) != ic) {
                iconoActual.set(i, ic);
                iconos.get(i).setImageResource(ic);
                iconos.get(i).setContentDescription(ic == R.drawable.listo ? "Capítulo " + n + " en el Aura (tocar para borrar)"
                        : ic == R.drawable.espera ? "Capítulo " + n + " en camino" : "Bajar el capítulo " + n);
            }
        }

        // libro entero
        int total = caps().length();
        String base = Ui.duracion(seg) + " de audio · unos " + Ui.tamano(bytesEntero());
        boolean enAura = Datos.audioEntero(this, id).exists();
        String est;
        if (enAura) est = "Está en el Aura.";
        else if ((id + ":entero").equals(Bajador.bajando)) est = "Bajando al Aura " + Bajador.porcentaje + "%";
        else if (Datos.entero(this, id)) est = listos == total ? "Listo, por bajar." : "Generando en la compu: " + listos + " de " + total + " capítulos.";
        else est = listos > 0 ? listos + " de " + total + " capítulos ya generados en la compu." : "";
        poner(enteroDetalle, base + (est.isEmpty() ? "" : "\n" + est));
        boolean pedido = Datos.entero(this, id);
        enteroBoton.setEnabled(!enAura && !pedido);
        String tb = enAura ? "Ya está en el Aura" : pedido ? "En camino…" : "Bajar el libro entero";
        if (!tb.contentEquals(enteroBoton.getText())) enteroBoton.setText(tb);

        detener.setVisibility(trabajando() ? View.VISIBLE : View.GONE);
        if (traducir != null && traducir.isChecked() != libro.optBoolean("traducir")) {
            traducir.setOnCheckedChangeListener(null); // que no vuelva a mandar el cambio a la compu
            traducir.setChecked(libro.optBoolean("traducir"));
            traducir.setOnCheckedChangeListener((v, si) -> cambiarTraduccion(si));
        }
    }

    private static void poner(TextView t, String s) {
        if (t != null && !s.contentEquals(t.getText())) t.setText(s);
    }

    @Override
    public void cambio() {
        if (Bajador.mensaje != null && (Bajador.mensaje.startsWith("No queda espacio") || Bajador.mensaje.startsWith("No se pudo"))) {
            mostrarEstado(Bajador.mensaje);
            Bajador.mensaje = null;
        }
        refrescarEstados();
    }
}
