package app.audiolibros;

import android.app.Activity;
import android.app.AlertDialog;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.Editable;
import android.text.InputType;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.View;
import android.widget.AdapterView;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.RadioButton;
import android.widget.RadioGroup;
import android.widget.ScrollView;
import android.widget.Spinner;
import android.widget.TextView;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.TreeSet;

/** Un libro: elegir cuánto convertir, mandarlo a la compu y bajar los capítulos al Aura. */
public class Libro extends Activity implements Bajador.Oyente {
    private static final int PARTE = 1, TODO = 2, ELEGIR = 3;

    private File archivo;
    private String id;
    private JSONObject libro;
    private JSONArray voces;
    private final TreeSet<Integer> elegidos = new TreeSet<>();
    private final Handler reloj = new Handler(Looper.getMainLooper());
    private boolean visible;

    private LinearLayout raiz, contenido;
    private TextView estado;
    // vistas del libro ya cargado
    private RadioGroup modos;
    private EditText desde, cuantos;
    private TextView calculo, libre;
    private Button generar, detener;
    private CheckBox traducir;
    private Spinner voz;
    private final List<TextView> detalles = new ArrayList<>();
    private final List<CheckBox> casillas = new ArrayList<>();
    private boolean pintando;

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
                    if (compu == null) throw new java.io.IOException("No encuentro la compu. Revisa que esté prendida y en el mismo Wi-Fi.");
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

    private void pintar() {
        pintando = true;
        contenido.removeAllViews();
        detalles.clear();
        casillas.clear();
        String autor = libro.optString("autor");
        int total = caps().length();
        contenido.addView(Ui.gris(this, (autor.isEmpty() ? "" : autor + " · ") + total + " capítulos · "
                + ("en".equals(libro.optString("idioma")) ? "en inglés" : "en español")));

        // --- generar ---
        LinearLayout caja = Ui.caja(this);
        caja.addView(Ui.texto(this, "Generar audiolibro", 19, true));
        libre = Ui.texto(this, "", 16, false);
        caja.addView(libre, Ui.ancho(this, 6));

        modos = new RadioGroup(this);
        RadioButton parte = radio("", PARTE);
        modos.addView(parte);
        LinearLayout filaParte = Ui.fila(this);
        filaParte.setPadding(Ui.dp(this, 32), 0, 0, 0);
        filaParte.addView(Ui.texto(this, "Desde el ", 17, false));
        desde = numero(siguienteSugerido());
        filaParte.addView(desde);
        filaParte.addView(Ui.texto(this, ", ", 17, false));
        cuantos = numero(Datos.p(this).getInt("cuantos", 3));
        filaParte.addView(cuantos);
        filaParte.addView(Ui.texto(this, " capítulos", 17, false));
        modos.addView(filaParte);
        modos.addView(radio("El libro completo", TODO));
        modos.addView(radio("Elegir capítulos de la lista", ELEGIR));
        modos.check(PARTE);
        modos.setOnCheckedChangeListener((g, idModo) -> { pintarCasillas(); calcular(); });
        caja.addView(modos, Ui.ancho(this, 6));
        parte.setText("Una parte:");

        if ("en".equals(libro.optString("idioma"))) {
            traducir = new CheckBox(this);
            traducir.setText("Traducir al español");
            traducir.setTextSize(17);
            traducir.setTextColor(Ui.NEGRO);
            traducir.setChecked(libro.optBoolean("traducir"));
            traducir.setOnCheckedChangeListener((v, si) -> cambiarTraduccion(si));
            caja.addView(traducir, Ui.ancho(this, 8));
        }
        if (voces != null) {
            caja.addView(Ui.gris(this, "Voz"), Ui.ancho(this, 8));
            voz = new Spinner(this);
            caja.addView(voz);
            pintarVoces();
        }

        calculo = Ui.texto(this, "", 16, false);
        caja.addView(calculo, Ui.ancho(this, 10));
        generar = Ui.principal(this, "Generar y bajar al Aura", v -> generar(null));
        caja.addView(generar, Ui.ancho(this, 8));
        detener = Ui.boton(this, "Detener la conversión", v -> detener());
        caja.addView(detener, Ui.ancho(this, 8));
        contenido.addView(caja, Ui.ancho(this, 10));

        // --- leer y escuchar ---
        if (!Datos.locales(this, id).isEmpty()) {
            int[] pos = Datos.posicion(this, id);
            int desde = pos != null && Datos.audioExistente(this, id, pos[0]) != null ? pos[0] : Datos.locales(this, id).first();
            contenido.addView(Ui.principal(this, (pos != null ? "Seguir leyendo y escuchando" : "Leer y escuchar") + " (capítulo " + desde + ")",
                    v -> abrirLector(desde, true)), Ui.ancho(this, 12));
        }

        // --- capítulos ---
        contenido.addView(Ui.texto(this, "Capítulos", 19, true), Ui.ancho(this, 16));
        contenido.addView(Ui.gris(this, "Toca un capítulo que ya está en el Aura para leerlo mientras lo escuchas."));
        for (int i = 0; i < total; i++) {
            JSONObject c = caps().optJSONObject(i);
            final int n = c.optInt("n");
            LinearLayout fila = Ui.fila(this);
            CheckBox casilla = new CheckBox(this);
            casilla.setChecked(elegidos.contains(n));
            casilla.setOnCheckedChangeListener((v, si) -> { if (si) elegidos.add(n); else elegidos.remove(n); calcular(); });
            casillas.add(casilla);
            fila.addView(casilla);
            LinearLayout textos = Ui.columna(this);
            textos.addView(Ui.texto(this, n + ". " + c.optString("titulo"), 16, false));
            TextView d = Ui.gris(this, "");
            detalles.add(d);
            textos.addView(d);
            fila.addView(textos, Ui.peso(this, 1, 0));
            fila.setPadding(0, Ui.dp(this, 8), 0, Ui.dp(this, 8));
            fila.setOnClickListener(v -> {
                if (modos.getCheckedRadioButtonId() == ELEGIR) casilla.toggle();
                else if (Datos.audioExistente(this, id, n) != null) abrirLector(n, true);
            });
            contenido.addView(Ui.linea(this));
            contenido.addView(fila);
        }

        contenido.addView(Ui.boton(this, "Borrar del Aura los audios de este libro", v -> borrarLocales()), Ui.ancho(this, 20));
        pintarCasillas();
        pintando = false;
        refrescarEstados();
    }

    private RadioButton radio(String texto, int idModo) {
        RadioButton r = new RadioButton(this);
        r.setId(idModo);
        r.setText(texto);
        r.setTextSize(17);
        r.setTextColor(Ui.NEGRO);
        r.setMinHeight(Ui.dp(this, 48));
        return r;
    }

    private EditText numero(int valor) {
        EditText e = new EditText(this);
        e.setInputType(InputType.TYPE_CLASS_NUMBER);
        e.setText(String.valueOf(valor));
        e.setTextSize(17);
        e.setTextColor(Ui.NEGRO);
        e.setGravity(Gravity.CENTER);
        e.setMinWidth(Ui.dp(this, 64));
        e.setSelectAllOnFocus(true);
        e.addTextChangedListener(new TextWatcher() {
            public void beforeTextChanged(CharSequence s, int a, int b, int c) {}
            public void onTextChanged(CharSequence s, int a, int b, int c) {}
            public void afterTextChanged(Editable s) {
                if (modos != null && modos.getCheckedRadioButtonId() != PARTE) modos.check(PARTE);
                calcular();
            }
        });
        return e;
    }

    private void pintarCasillas() {
        boolean elegir = modos.getCheckedRadioButtonId() == ELEGIR;
        TreeSet<Integer> locales = Datos.locales(this, id);
        for (int i = 0; i < casillas.size(); i++) {
            casillas.get(i).setVisibility(elegir && !locales.contains(i + 1) ? View.VISIBLE : View.GONE);
        }
    }

    private void pintarVoces() {
        boolean espanol = "es".equals(libro.optString("idioma")) || libro.optBoolean("traducir");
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
        voz.setAdapter(a);
        voz.setSelection(actual, false);
        voz.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            public void onItemSelected(AdapterView<?> p, View v, int pos, long x) {
                if (ids.get(pos).equals(libro.optString("voz"))) return;
                enviar("PUT", "/voz", objeto("voz", ids.get(pos)), "Voz cambiada. Se usa en los capítulos que falta generar.");
            }
            public void onNothingSelected(AdapterView<?> p) {}
        });
    }

    // ---------- cálculo de tamaño y espacio ----------
    private int siguienteSugerido() {
        int mayor = 0;
        for (int n : Datos.locales(this, id)) mayor = Math.max(mayor, n);
        for (int n : Datos.pendientes(this, id)) mayor = Math.max(mayor, n);
        return Math.min(mayor + 1, Math.max(1, caps().length()));
    }

    private static int entero(EditText e, int porDefecto) {
        try { return Integer.parseInt(e.getText().toString().trim()); } catch (Exception x) { return porDefecto; }
    }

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

    private List<JSONObject> seleccion() {
        TreeSet<Integer> locales = Datos.locales(this, id);
        TreeSet<Integer> pend = Datos.pendientes(this, id);
        List<JSONObject> sel = new ArrayList<>();
        int modo = modos.getCheckedRadioButtonId();
        int d = entero(desde, 1), k = Math.max(1, entero(cuantos, 1));
        for (int i = 0; i < caps().length(); i++) {
            JSONObject c = caps().optJSONObject(i);
            int n = c.optInt("n");
            if (locales.contains(n) || pend.contains(n)) continue;
            if (modo == TODO || (modo == ELEGIR && elegidos.contains(n)) || (modo == PARTE && n >= d && n < d + k)) sel.add(c);
        }
        return sel;
    }

    private void calcular() {
        if (calculo == null || pintando) return;
        long espacioLibre = Datos.espacioLibre();
        libre.setText(espacioLibre >= 0 ? "Espacio libre en el Aura: " + Ui.tamano(espacioLibre) : "");
        List<JSONObject> sel = seleccion();
        long bytes = 0;
        double seg = 0;
        for (JSONObject c : sel) { bytes += bytesCap(c); seg += segCap(c); }
        if (sel.isEmpty()) {
            calculo.setText(modos.getCheckedRadioButtonId() == ELEGIR
                    ? "Marca en la lista los capítulos que quieres."
                    : "Esos capítulos ya están en el Aura o en camino.");
            generar.setEnabled(false);
            generar.setText("Generar y bajar al Aura");
            return;
        }
        long disponible = espacioLibre < 0 ? Long.MAX_VALUE : espacioLibre - Datos.MARGEN;
        String texto = sel.size() + (sel.size() == 1 ? " capítulo" : " capítulos") + " · " + Ui.duracion(seg)
                + " de audio · unos " + Ui.tamano(bytes) + ".";
        if (bytes <= disponible) {
            calculo.setText(texto + (espacioLibre >= 0 ? " Después quedarán " + Ui.tamano(espacioLibre - bytes) + " libres." : ""));
            generar.setEnabled(true);
            generar.setText("Generar y bajar al Aura");
            generar.setOnClickListener(v -> generar(sel));
            return;
        }
        int caben = 0;
        long suma = 0;
        for (JSONObject c : sel) { if (suma + bytesCap(c) > disponible) break; suma += bytesCap(c); caben++; }
        calculo.setText(texto + " No alcanza el espacio: se pueden usar " + Ui.tamano(Math.max(0, disponible))
                + " (se dejan " + Ui.tamano(Datos.MARGEN) + " libres para el Aura)."
                + (caben == 0 ? " Borra audios que ya escuchaste para hacer lugar." : ""));
        final List<JSONObject> primeros = sel.subList(0, caben);
        generar.setEnabled(caben > 0);
        generar.setText(caben > 0 ? "Generar solo " + (caben == 1 ? "1 capítulo, que cabe" : "los " + caben + " que caben") : "No alcanza el espacio");
        generar.setOnClickListener(v -> generar(new ArrayList<>(primeros)));
    }

    // ---------- acciones ----------
    private void abrirLector(int numero, boolean reproducir) {
        android.content.Intent i = new android.content.Intent(this, Lector.class);
        i.putExtra("id", id);
        i.putExtra("n", numero);
        i.putExtra("reproducir", reproducir);
        // Si falta el archivo de páginas (por ejemplo, audios de antes), se pide a la compu.
        if (!Datos.sincro(this, id, numero).exists() && Datos.servidor(this) != null) {
            String compu = Datos.servidor(this);
            new Thread(() -> { Bajador.bajarSincro(this, compu, id, numero); runOnUiThread(() -> startActivity(i)); }).start();
        } else {
            startActivity(i);
        }
    }

    private void generar(List<JSONObject> sel) {
        if (sel == null) sel = seleccion();
        if (sel.isEmpty()) return;
        List<Integer> numeros = new ArrayList<>();
        for (JSONObject c : sel) numeros.add(c.optInt("n"));
        Datos.p(this).edit().putInt("cuantos", Math.max(1, entero(cuantos, 3))).apply();
        TreeSet<Integer> pend = Datos.pendientes(this, id);
        pend.addAll(numeros);
        Datos.pendientes(this, id, pend);
        generar.setEnabled(false);
        new Thread(() -> {
            try {
                JSONObject l = Red.enviar(Datos.servidor(this) + "/api/libros/" + id + "/convertir", "POST", Bajador.pedido(numeros));
                actualizar(l);
                mostrarEstado("La compu está generando el audio. Los capítulos bajan solos a Música › Audiolibros mientras la app está abierta.");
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
        enviar("POST", "/cancelar", new JSONObject(), "Conversión detenida.");
    }

    private void cambiarTraduccion(boolean si) {
        enviar("PUT", "/traducir", objeto("traducir", si),
                si ? "Los capítulos que falta generar saldrán en español." : "Los capítulos que falta generar saldrán en inglés.");
    }

    private void enviar(String metodo, String ruta, JSONObject cuerpo, String ok) {
        new Thread(() -> {
            try {
                JSONObject l = Red.enviar(Datos.servidor(this) + "/api/libros/" + id + ruta, metodo, cuerpo);
                actualizar(l);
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

    private void borrarLocales() {
        TreeSet<Integer> locales = Datos.locales(this, id);
        if (locales.isEmpty()) { mostrarEstado("No hay audios de este libro en el Aura."); return; }
        new AlertDialog.Builder(this)
                .setMessage("¿Borrar del Aura los " + locales.size() + " capítulos de este libro? En la compu siguen guardados y se pueden volver a bajar.")
                .setPositiveButton("Borrar", (d, w) -> {
                    for (int n : locales) {
                        File f = Datos.audioExistente(this, id, n);
                        if (f != null && f.delete()) {
                            android.media.MediaScannerConnection.scanFile(this, new String[]{f.getAbsolutePath()}, null, null);
                        }
                    }
                    Datos.pendientes(this, id, new TreeSet<Integer>());
                    pintar();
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
            if (libro != null && id != null && Datos.servidor(this_()) != null && (trabajando() || !Datos.pendientes(this_(), id).isEmpty())) {
                new Thread(() -> {
                    try { actualizar(Red.get(Datos.servidor(this_()) + "/api/libros/" + id)); } catch (Exception ignored) {}
                }).start();
            }
            reloj.postDelayed(this, 3000);
        }
    };

    private Libro this_() { return this; }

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
        if (locales.contains(n)) return "En el Aura ✓";
        if ((id + ":" + n).equals(Bajador.bajando)) return "Bajando al Aura " + Bajador.porcentaje + "%";
        switch (c.optString("estado")) {
            case "convirtiendo": return "Generando en la compu " + Math.round(c.optDouble("progreso", 0) * 100) + "%";
            case "en_cola": return "En espera";
            case "listo": return pend.contains(n) ? "Listo, por bajar" : "Listo en la compu";
            case "error": return "Error: " + c.optString("mensaje");
            default: return pend.contains(n) ? "Pedido" : "";
        }
    }

    /** Cambia solo los textos que cambiaron: en tinta electrónica cada redibujo parpadea. */
    private void refrescarEstados() {
        if (libro == null || detalles.isEmpty()) return;
        TreeSet<Integer> locales = Datos.locales(this, id);
        TreeSet<Integer> pend = Datos.pendientes(this, id);
        for (int i = 0; i < detalles.size() && i < caps().length(); i++) {
            JSONObject c = caps().optJSONObject(i);
            boolean listo = "listo".equals(c.optString("estado")) || locales.contains(c.optInt("n"));
            String et = etiqueta(c, locales, pend);
            String t = Ui.duracion(segCap(c)) + " · " + (listo ? "" : "unos ") + Ui.tamano(bytesCap(c)) + (et.isEmpty() ? "" : " · " + et);
            if (!t.contentEquals(detalles.get(i).getText())) detalles.get(i).setText(t);
        }
        if (detener != null) detener.setVisibility(trabajando() ? View.VISIBLE : View.GONE);
        if (traducir != null && traducir.isChecked() != libro.optBoolean("traducir")) {
            traducir.setOnCheckedChangeListener(null); // que no vuelva a mandar el cambio a la compu
            traducir.setChecked(libro.optBoolean("traducir"));
            traducir.setOnCheckedChangeListener((v, si) -> cambiarTraduccion(si));
        }
        pintarCasillas();
        calcular();
    }

    @Override
    public void cambio() {
        if (Bajador.mensaje != null && Bajador.mensaje.startsWith("No queda espacio")) mostrarEstado(Bajador.mensaje);
        refrescarEstados();
    }
}
