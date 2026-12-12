package app.audiolibros;

import android.content.Context;
import android.media.MediaScannerConnection;
import android.net.wifi.WifiManager;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.TreeSet;

/**
 * Mientras haya capítulos pedidos, pregunta a la compu cada pocos segundos y baja los que
 * ya están listos a Music/Audiolibros. Mantiene el Wi-Fi despierto mientras trabaja.
 */
final class Bajador {
    interface Oyente { void cambio(); }

    static volatile String bajando = null;    // "id:n" del capítulo que está bajando
    static volatile int porcentaje = 0;
    static volatile String mensaje = null;     // último aviso para mostrar
    private static Thread hilo;
    private static final List<Oyente> oyentes = new ArrayList<>();
    private static final Handler principal = new Handler(Looper.getMainLooper());

    private Bajador() {}

    static synchronized void escuchar(Oyente o) { oyentes.add(o); }
    static synchronized void dejar(Oyente o) { oyentes.remove(o); }

    private static void avisar() {
        principal.post(() -> {
            List<Oyente> copia;
            synchronized (Bajador.class) { copia = new ArrayList<>(oyentes); }
            for (Oyente o : copia) o.cambio();
        });
    }

    static synchronized void despertar(Context contexto) {
        if (hilo != null && hilo.isAlive()) return;
        final Context c = contexto.getApplicationContext();
        hilo = new Thread(() -> trabajar(c), "bajador");
        hilo.start();
    }

    private static void trabajar(Context c) {
        WifiManager wifi = (WifiManager) c.getSystemService(Context.WIFI_SERVICE);
        WifiManager.WifiLock wl = wifi.createWifiLock(WifiManager.WIFI_MODE_FULL, "audiolibros");
        PowerManager.WakeLock despierto = ((PowerManager) c.getSystemService(Context.POWER_SERVICE))
                .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "audiolibros:bajar");
        wl.acquire();
        despierto.acquire(6 * 60 * 60 * 1000L);
        try {
            int fallos = 0;
            while (true) {
                List<String> ids = Datos.librosConPendientes(c);
                if (ids.isEmpty()) break;
                String compu = Datos.servidor(c);
                if (compu == null) compu = Red.buscarCompu(c);
                if (compu == null) {
                    mensaje = "No encuentro la compu en el Wi-Fi. ¿Está prendida?";
                    avisar();
                    if (++fallos > 40) break; // ~2 minutos sin compu: se deja para la próxima
                    dormir(3000);
                    continue;
                }
                Datos.servidor(c, compu);
                try {
                    for (String id : ids) revisar(c, compu, id);
                    fallos = 0;
                } catch (java.io.IOException e) {
                    mensaje = "Se cortó la conexión con la compu. Reintentando…";
                    Datos.servidor(c, null); // quizá cambió de dirección: se vuelve a buscar
                    if (++fallos > 40) break;
                }
                avisar();
                dormir(3000);
            }
        } finally {
            bajando = null;
            if (wl.isHeld()) wl.release();
            if (despierto.isHeld()) despierto.release();
            avisar();
        }
    }

    private static void revisar(Context c, String compu, String id) throws java.io.IOException {
        JSONObject libro;
        try {
            libro = Red.get(compu + "/api/libros/" + id);
        } catch (Red.ErrorCompu e) {
            if (e.codigo == 404) { Datos.pendientes(c, id, new TreeSet<Integer>()); Datos.entero(c, id, false); return; }
            throw e;
        }
        Datos.libro(c, id, libro);
        JSONArray caps = libro.optJSONArray("capitulos");
        TreeSet<Integer> pend = Datos.pendientes(c, id);
        TreeSet<Integer> locales = Datos.locales(c, id);
        List<Integer> reencolar = new ArrayList<>();
        if (Datos.entero(c, id)) revisarEntero(c, compu, id, libro, reencolar);
        for (Integer n : new TreeSet<>(pend)) {
            JSONObject cap = caps.optJSONObject(n - 1);
            if (cap == null || locales.contains(n)) { pend.remove(n); continue; }
            String estado = cap.optString("estado");
            if ("sin_convertir".equals(estado)) reencolar.add(n); // la compu se reinició
            if ("error".equals(estado)) {
                mensaje = "No se pudo convertir «" + cap.optString("titulo") + "»: " + cap.optString("mensaje");
                pend.remove(n);
            }
        }
        if (!reencolar.isEmpty()) {
            Red.enviar(compu + "/api/libros/" + id + "/convertir", "POST", pedido(reencolar));
        }
        Datos.pendientes(c, id, pend);

        for (Integer n : new TreeSet<>(pend)) {
            JSONObject cap = caps.optJSONObject(n - 1);
            if (!"listo".equals(cap.optString("estado"))) continue;
            long bytes = cap.optLong("bytes");
            long libre = Datos.espacioLibre();
            if (libre >= 0 && bytes > libre - Datos.MARGEN) {
                mensaje = "No queda espacio en el Aura. Borra capítulos que ya escuchaste y vuelve a intentarlo.";
                Datos.pendientes(c, id, new TreeSet<Integer>());
                return;
            }
            File destino = Datos.audio(c, id, n, cap.optString("titulo"));
            bajando = id + ":" + n;
            porcentaje = 0;
            avisar();
            Red.bajar(compu + "/api/libros/" + id + "/audio/" + n, destino, (hecho, total) -> {
                int p = total > 0 ? (int) (hecho * 100 / total) : 0;
                if (p != porcentaje) { porcentaje = p; avisar(); }
            });
            MediaScannerConnection.scanFile(c, new String[]{destino.getAbsolutePath()}, new String[]{"audio/mpeg"}, null);
            bajando = null;
            TreeSet<Integer> ahora = Datos.pendientes(c, id);
            ahora.remove(n);
            Datos.pendientes(c, id, ahora);
            avisar();
        }
    }

    /** El libro entero: se baja de una vez cuando la compu terminó todos los capítulos. */
    private static void revisarEntero(Context c, String compu, String id, JSONObject libro, List<Integer> reencolar)
            throws java.io.IOException {
        JSONArray caps = libro.optJSONArray("capitulos");
        for (int i = 0; i < caps.length(); i++) {
            JSONObject cap = caps.optJSONObject(i);
            String estado = cap.optString("estado");
            if ("sin_convertir".equals(estado)) reencolar.add(cap.optInt("n")); // la compu se reinició
            if ("error".equals(estado)) {
                mensaje = "No se pudo convertir «" + cap.optString("titulo") + "»: " + cap.optString("mensaje");
                Datos.entero(c, id, false);
                return;
            }
        }
        if (!libro.optBoolean("entero_listo")) return;
        long bytes = libro.optLong("entero_bytes");
        long libre = Datos.espacioLibre();
        if (libre >= 0 && bytes > libre - Datos.MARGEN) {
            mensaje = "No queda espacio en el Aura para el libro entero (" + Ui.tamano(bytes) + ").";
            Datos.entero(c, id, false);
            return;
        }
        File destino = Datos.audioEntero(c, id);
        bajando = id + ":entero";
        porcentaje = 0;
        avisar();
        Red.bajar(compu + "/api/libros/" + id + "/entero", destino, (hecho, total) -> {
            int p = total > 0 ? (int) (hecho * 100 / total) : 0;
            if (p != porcentaje) { porcentaje = p; avisar(); }
        });
        MediaScannerConnection.scanFile(c, new String[]{destino.getAbsolutePath()}, new String[]{"audio/mpeg"}, null);
        bajando = null;
        Datos.entero(c, id, false);
        avisar();
    }

    static JSONObject pedido(List<Integer> capitulos) {
        try {
            JSONArray a = new JSONArray();
            for (Integer n : capitulos) a.put(n);
            return new JSONObject().put("capitulos", a);
        } catch (org.json.JSONException e) {
            throw new RuntimeException(e);
        }
    }

    private static void dormir(long ms) {
        try { Thread.sleep(ms); } catch (InterruptedException ignored) {}
    }
}
