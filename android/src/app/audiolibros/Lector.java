package app.audiolibros;

import android.app.Activity;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.pdf.PdfRenderer;
import android.media.MediaPlayer;
import android.media.PlaybackParams;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.ParcelFileDescriptor;
import android.os.PowerManager;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileInputStream;
import java.util.Locale;

/**
 * Escuchar y leer a la vez: suena el capítulo y se muestra la página del PDF que se está
 * leyendo (o el párrafo, en un EPUB). La página cambia sola cuando el audio llega a ella.
 */
public class Lector extends Activity {
    private static final float[] VELOCIDADES = {0.8f, 0.9f, 1f, 1.1f, 1.25f, 1.5f, 1.75f, 2f};

    private String id;
    private int n;
    private JSONObject libro;
    private JSONObject sincro;      // párrafos, páginas y marcas de tiempo del capítulo
    private MediaPlayer audio;
    private final Handler reloj = new Handler(Looper.getMainLooper());

    private ImageView hoja;
    private TextView texto;
    private ScrollView desplazaTexto;
    private TextView titulo, tiempo;
    private Button play, velocidad, volver;

    private PdfRenderer pdf;
    private ParcelFileDescriptor descriptorPdf;
    private Bitmap lienzo;
    private int paginaMostrada = -1;
    private int parrafoMostrado = -1;
    private boolean siguiendo = true;  // false si la persona pasó páginas a mano

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        id = getIntent().getStringExtra("id");
        n = getIntent().getIntExtra("n", 1);
        libro = Datos.libro(this, id);

        LinearLayout raiz = Ui.columna(this);
        raiz.setBackgroundColor(Ui.BLANCO);

        // --- la página ---
        FrameLayout marco = new FrameLayout(this);
        hoja = new ImageView(this);
        hoja.setScaleType(ImageView.ScaleType.FIT_CENTER);
        hoja.setBackgroundColor(Ui.BLANCO);
        marco.addView(hoja, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        desplazaTexto = new ScrollView(this);
        texto = Ui.texto(this, "", 21, false);
        texto.setLineSpacing(0, 1.25f);
        int m = Ui.dp(this, 18);
        texto.setPadding(m, m, m, m);
        desplazaTexto.addView(texto);
        desplazaTexto.setVisibility(View.GONE);
        marco.addView(desplazaTexto, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        volver = Ui.boton(this, "Volver a la página del audio", v -> { siguiendo = true; volver.setVisibility(View.GONE); paginaMostrada = -1; seguirAudio(); });
        volver.setVisibility(View.GONE);
        FrameLayout.LayoutParams pv = new FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
        pv.bottomMargin = Ui.dp(this, 10);
        marco.addView(volver, pv);
        // Tocar el borde izquierdo o derecho pasa de página a mano.
        hoja.setOnTouchListener((v, e) -> {
            if (e.getAction() != MotionEvent.ACTION_UP || pdf == null) return true;
            int destino = paginaMostrada + (e.getX() < v.getWidth() / 2f ? -1 : 1);
            if (destino >= 0 && destino < pdf.getPageCount()) {
                siguiendo = false;
                volver.setVisibility(View.VISIBLE);
                mostrarPagina(destino);
            }
            return true;
        });
        raiz.addView(marco, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1));

        // --- controles ---
        raiz.addView(Ui.linea(this));
        LinearLayout barra = Ui.columna(this);
        int p = Ui.dp(this, 10);
        barra.setPadding(p, p, p, p);
        titulo = Ui.texto(this, "", 16, true);
        titulo.setSingleLine(true);
        barra.addView(titulo);
        tiempo = Ui.gris(this, "");
        barra.addView(tiempo);
        LinearLayout botones = Ui.fila(this);
        botones.addView(Ui.boton(this, "⏮", v -> abrirCapitulo(n - 1, 0, true)), Ui.peso(this, 0.8f, 2));
        botones.addView(Ui.boton(this, "−15", v -> saltar(-15000)), Ui.peso(this, 1, 2));
        play = Ui.principal(this, "▶", v -> alternar());
        botones.addView(play, Ui.peso(this, 1.3f, 2));
        botones.addView(Ui.boton(this, "+30", v -> saltar(30000)), Ui.peso(this, 1, 2));
        botones.addView(Ui.boton(this, "⏭", v -> abrirCapitulo(n + 1, 0, true)), Ui.peso(this, 0.8f, 2));
        barra.addView(botones, Ui.ancho(this, 6));
        velocidad = Ui.boton(this, "", v -> cambiarVelocidad());
        barra.addView(velocidad, Ui.ancho(this, 6));
        raiz.addView(barra);
        setContentView(raiz);

        abrirPdf();
        int[] pos = Datos.posicion(this, id);
        int desde = pos != null && pos[0] == n ? pos[1] : 0;
        abrirCapitulo(n, desde, getIntent().getBooleanExtra("reproducir", true));
        pintarVelocidad();
    }

    private void abrirPdf() {
        String ruta = Datos.ruta(this, id);
        if (ruta == null || !ruta.toLowerCase(Locale.ROOT).endsWith(".pdf") || !new File(ruta).exists()) return;
        try {
            descriptorPdf = ParcelFileDescriptor.open(new File(ruta), ParcelFileDescriptor.MODE_READ_ONLY);
            pdf = new PdfRenderer(descriptorPdf);
        } catch (Exception e) {
            pdf = null; // PDF protegido o dañado: se muestra el texto
        }
    }

    private JSONObject capitulo(int numero) {
        JSONArray c = libro == null ? null : libro.optJSONArray("capitulos");
        return c == null ? null : c.optJSONObject(numero - 1);
    }

    private void abrirCapitulo(int numero, int desdeMs, boolean reproducir) {
        File mp3 = Datos.audioExistente(this, id, numero);
        if (capitulo(numero) == null || mp3 == null) {
            tiempo.setText(capitulo(numero) == null ? "No hay más capítulos." : "El capítulo " + numero + " todavía no está en el Aura.");
            return;
        }
        n = numero;
        sincro = leerSincro(numero);
        titulo.setText(n + ". " + capitulo(n).optString("titulo"));
        paginaMostrada = -1;
        parrafoMostrado = -1;
        siguiendo = true;
        volver.setVisibility(View.GONE);
        if (audio != null) audio.release();
        audio = new MediaPlayer();
        try {
            audio.setWakeMode(this, PowerManager.PARTIAL_WAKE_LOCK); // sigue sonando con la pantalla apagada
            audio.setDataSource(new FileInputStream(mp3).getFD());
            audio.prepare();
        } catch (Exception e) {
            tiempo.setText("No se pudo abrir el audio de este capítulo.");
            return;
        }
        if (desdeMs > 0 && desdeMs < audio.getDuration()) audio.seekTo(desdeMs);
        audio.setOnCompletionListener(mp -> {
            Datos.posicion(this, id, n + 1, 0);
            if (Datos.audioExistente(this, id, n + 1) != null) abrirCapitulo(n + 1, 0, true);
            else { play.setText("▶"); tiempo.setText("Terminó el capítulo. El siguiente todavía no está en el Aura."); }
        });
        aplicarVelocidad();
        if (reproducir) audio.start();
        play.setText(audio.isPlaying() ? "❚❚" : "▶");
        seguirAudio();
        reloj.removeCallbacks(latido);
        reloj.post(latido);
    }

    private JSONObject leerSincro(int numero) {
        File f = Datos.sincro(this, id, numero);
        try (FileInputStream in = new FileInputStream(f)) {
            byte[] b = new byte[(int) f.length()];
            int leidos = 0;
            while (leidos < b.length) leidos += in.read(b, leidos, b.length - leidos);
            return new JSONObject(new String(b, "UTF-8"));
        } catch (Exception e) {
            return null;
        }
    }

    // --- qué mostrar según el segundo del audio ---
    private int parrafoActual() {
        if (sincro == null || audio == null) return 0;
        JSONArray marcas = sincro.optJSONArray("marcas");
        double t = audio.getCurrentPosition() / 1000.0;
        int parrafo = 0;
        for (int i = 0; marcas != null && i < marcas.length(); i++) {
            JSONArray m = marcas.optJSONArray(i);
            if (m.optDouble(0) > t) break;
            parrafo = m.optInt(1);
        }
        return parrafo;
    }

    private int paginaActual(int parrafo) {
        JSONArray paginas = sincro == null ? null : sincro.optJSONArray("paginas");
        if (paginas == null || paginas.length() == 0) return -1;
        return paginas.optInt(Math.min(parrafo, paginas.length() - 1), 1) - 1;
    }

    private void seguirAudio() {
        int parrafo = parrafoActual();
        int pagina = paginaActual(parrafo);
        if (pdf != null && pagina >= 0) {
            desplazaTexto.setVisibility(View.GONE);
            hoja.setVisibility(View.VISIBLE);
            if (siguiendo && pagina != paginaMostrada) mostrarPagina(pagina);
        } else {
            hoja.setVisibility(View.GONE);
            desplazaTexto.setVisibility(View.VISIBLE);
            if (parrafo != parrafoMostrado) mostrarParrafos(parrafo);
        }
    }

    private void mostrarPagina(int indice) {
        if (pdf == null || indice < 0 || indice >= pdf.getPageCount()) return;
        int ancho = Math.max(hoja.getWidth(), getResources().getDisplayMetrics().widthPixels);
        PdfRenderer.Page pagina = pdf.openPage(indice);
        int alto = Math.round(ancho * (float) pagina.getHeight() / pagina.getWidth());
        if (lienzo == null || lienzo.getWidth() != ancho || lienzo.getHeight() != alto) {
            if (lienzo != null) lienzo.recycle();
            lienzo = Bitmap.createBitmap(ancho, alto, Bitmap.Config.ARGB_8888);
        }
        lienzo.eraseColor(Color.WHITE);
        pagina.render(lienzo, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY);
        pagina.close();
        hoja.setImageBitmap(lienzo);
        hoja.invalidate();
        paginaMostrada = indice;
    }

    private void mostrarParrafos(int parrafo) {
        JSONArray parrafos = sincro == null ? null : sincro.optJSONArray("parrafos");
        if (parrafos == null) { texto.setText(""); return; }
        // El párrafo que suena y los dos siguientes, para leer un poco adelante.
        StringBuilder s = new StringBuilder();
        for (int i = parrafo; i < Math.min(parrafos.length(), parrafo + 3); i++) {
            if (s.length() > 0) s.append("\n\n");
            s.append(parrafos.optString(i));
        }
        android.text.SpannableString marcado = new android.text.SpannableString(s);
        int fin = Math.min(s.length(), parrafos.optString(parrafo).length());
        marcado.setSpan(new android.text.style.StyleSpan(android.graphics.Typeface.BOLD), 0, fin, 0);
        texto.setText(marcado);
        desplazaTexto.scrollTo(0, 0);
        parrafoMostrado = parrafo;
    }

    // --- controles ---
    private final Runnable latido = new Runnable() {
        @Override
        public void run() {
            if (audio == null) return;
            seguirAudio();
            int pos = audio.getCurrentPosition();
            String pag = paginaMostrada >= 0 && pdf != null ? " · página " + (paginaMostrada + 1) : "";
            String t = Ui.reloj(pos) + " / " + Ui.reloj(audio.getDuration()) + pag;
            if (!t.contentEquals(tiempo.getText())) tiempo.setText(t);
            if (audio.isPlaying()) Datos.posicion(Lector.this, id, n, pos);
            // En tinta electrónica, cada cambio de texto redibuja: el tiempo avanza de a 5 segundos.
            reloj.postDelayed(this, 5000);
        }
    };

    private void alternar() {
        if (audio == null) return;
        if (audio.isPlaying()) {
            audio.pause();
            Datos.posicion(this, id, n, audio.getCurrentPosition());
            play.setText("▶");
        } else {
            audio.start();
            play.setText("❚❚");
        }
    }

    private void saltar(int ms) {
        if (audio == null) return;
        audio.seekTo(Math.max(0, Math.min(audio.getDuration() - 500, audio.getCurrentPosition() + ms)));
        siguiendo = true;
        volver.setVisibility(View.GONE);
        reloj.removeCallbacks(latido);
        reloj.post(latido);
    }

    private void cambiarVelocidad() {
        float actual = Datos.velocidad(this);
        int i = 0;
        while (i < VELOCIDADES.length && VELOCIDADES[i] <= actual + 0.001f) i++;
        Datos.velocidad(this, VELOCIDADES[i % VELOCIDADES.length]);
        aplicarVelocidad();
        pintarVelocidad();
    }

    private void aplicarVelocidad() {
        if (audio == null || Build.VERSION.SDK_INT < 23) return;
        boolean sonando = audio.isPlaying();
        try {
            audio.setPlaybackParams(new PlaybackParams().setSpeed(Datos.velocidad(this)));
            if (!sonando) audio.pause(); // setPlaybackParams arranca el audio si estaba en pausa
        } catch (Exception ignored) {}
    }

    private void pintarVelocidad() {
        velocidad.setText(Build.VERSION.SDK_INT < 23 ? "Velocidad: 1×"
                : "Velocidad: " + String.valueOf(Datos.velocidad(this)).replace(".0", "").replace('.', ',') + "×");
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        reloj.removeCallbacks(latido);
        if (audio != null) {
            Datos.posicion(this, id, n, audio.getCurrentPosition());
            audio.release();
            audio = null;
        }
        try { if (pdf != null) pdf.close(); if (descriptorPdf != null) descriptorPdf.close(); } catch (Exception ignored) {}
        if (lienzo != null) lienzo.recycle();
    }
}
