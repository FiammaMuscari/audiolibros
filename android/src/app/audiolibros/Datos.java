package app.audiolibros;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Environment;
import android.os.StatFs;

import org.json.JSONObject;

import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.TreeSet;

/** Lo que la app recuerda: la compu, por dónde vas, qué falta bajar. */
final class Datos {
    static final long MARGEN = 100L * 1024 * 1024; // siempre se dejan 100 MB libres en el Aura

    private Datos() {}

    static SharedPreferences p(Context c) {
        return c.getApplicationContext().getSharedPreferences("audiolibros", Context.MODE_PRIVATE);
    }

    // --- la compu ---
    static String servidor(Context c) { return p(c).getString("servidor", null); }
    static void servidor(Context c, String url) { p(c).edit().putString("servidor", url).apply(); }

    // --- libros del Aura ---
    static List<File> carpetasDeLibros() {
        File raiz = Environment.getExternalStorageDirectory();
        List<File> l = new ArrayList<>();
        for (String n : new String[]{"Books", "Download", "Documents", "WifiTransfer", "import"}) l.add(new File(raiz, n));
        return l;
    }

    static List<File> librosEnElAura() {
        List<File> salida = new ArrayList<>();
        for (File carpeta : carpetasDeLibros()) buscar(carpeta, salida, 3);
        java.util.Collections.sort(salida, (a, b) -> a.getName().compareToIgnoreCase(b.getName()));
        return salida;
    }

    private static void buscar(File carpeta, List<File> salida, int profundidad) {
        File[] hijos = carpeta.listFiles();
        if (hijos == null) return;
        for (File f : hijos) {
            if (f.getName().startsWith(".")) continue;
            if (f.isDirectory()) {
                if (profundidad > 0) buscar(f, salida, profundidad - 1);
            } else {
                String n = f.getName().toLowerCase(Locale.ROOT);
                if (n.endsWith(".epub") || n.endsWith(".pdf")) salida.add(f);
            }
        }
    }

    static String nombreSinExtension(File f) {
        String n = f.getName();
        int punto = n.lastIndexOf('.');
        return punto > 0 ? n.substring(0, punto) : n;
    }

    /** El id que usa la compu (huella del archivo), guardado para no recalcularlo. */
    static String idGuardado(Context c, File f) {
        return p(c).getString(claveArchivo(f), null);
    }

    static void idGuardado(Context c, File f, String id) {
        p(c).edit().putString(claveArchivo(f), id).putString("ruta:" + id, f.getAbsolutePath()).apply();
    }

    static String ruta(Context c, String id) { return p(c).getString("ruta:" + id, null); }

    private static String claveArchivo(File f) {
        return "id:" + f.getAbsolutePath() + "|" + f.length() + "|" + f.lastModified();
    }

    // --- detalle del libro guardado (para usar sin conexión) ---
    static JSONObject libro(Context c, String id) {
        String s = p(c).getString("libro:" + id, null);
        try { return s == null ? null : new JSONObject(s); } catch (Exception e) { return null; }
    }

    static void libro(Context c, String id, JSONObject libro) {
        p(c).edit().putString("libro:" + id, libro.toString()).apply();
    }

    // --- audio en el Aura: Music/Audiolibros/<libro>/NNN - capítulo.mp3 ---
    static File carpetaAudio(Context c, String id) {
        String nombre = p(c).getString("carpeta:" + id, null);
        if (nombre == null) {
            JSONObject l = libro(c, id);
            String titulo = l != null ? l.optString("titulo", id) : id;
            nombre = limpiar(titulo);
            p(c).edit().putString("carpeta:" + id, nombre).apply();
        }
        File f = new File(new File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_MUSIC), "Audiolibros"), nombre);
        f.mkdirs();
        return f;
    }

    static String limpiar(String s) {
        String r = s.replaceAll("[\\\\/:*?\"<>|]", " ").replaceAll("\\s+", " ").trim();
        if (r.length() > 80) r = r.substring(0, 80).trim();
        return r.isEmpty() ? "Libro" : r;
    }

    static File audio(Context c, String id, int n, String tituloCapitulo) {
        return new File(carpetaAudio(c, id), String.format(Locale.US, "%03d - %s.mp3", n, limpiar(tituloCapitulo)));
    }

    /** Archivo ya bajado de ese capítulo (el nombre puede cambiar si se tradujo el título). */
    static File audioExistente(Context c, String id, int n) {
        String prefijo = String.format(Locale.US, "%03d - ", n);
        File[] archivos = carpetaAudio(c, id).listFiles();
        if (archivos != null) for (File f : archivos) if (f.getName().startsWith(prefijo) && f.getName().endsWith(".mp3")) return f;
        return null;
    }

    static TreeSet<Integer> locales(Context c, String id) {
        TreeSet<Integer> s = new TreeSet<>();
        File[] archivos = carpetaAudio(c, id).listFiles();
        if (archivos == null) return s;
        for (File f : archivos) {
            String n = f.getName();
            if (n.endsWith(".mp3") && n.length() > 6 && n.charAt(3) == ' ') {
                try { s.add(Integer.parseInt(n.substring(0, 3))); } catch (NumberFormatException ignored) {}
            }
        }
        return s;
    }

    static long espacioLibre() {
        try {
            StatFs s = new StatFs(Environment.getExternalStorageDirectory().getAbsolutePath());
            return s.getAvailableBytes();
        } catch (Exception e) {
            return -1;
        }
    }

    // --- listas guardadas como texto "1,2,3" ---
    static TreeSet<Integer> conjunto(Context c, String clave) {
        TreeSet<Integer> s = new TreeSet<>();
        for (String x : p(c).getString(clave, "").split(",")) {
            try { if (!x.isEmpty()) s.add(Integer.parseInt(x)); } catch (NumberFormatException ignored) {}
        }
        return s;
    }

    static void conjunto(Context c, String clave, java.util.Collection<Integer> valores) {
        StringBuilder b = new StringBuilder();
        for (Integer v : new TreeSet<>(valores)) { if (b.length() > 0) b.append(','); b.append(v); }
        if (b.length() == 0) p(c).edit().remove(clave).apply();
        else p(c).edit().putString(clave, b.toString()).apply();
    }

    static TreeSet<Integer> pendientes(Context c, String id) { return conjunto(c, "pend:" + id); }
    static void pendientes(Context c, String id, java.util.Collection<Integer> v) { conjunto(c, "pend:" + id, v); }
    /** Párrafos, páginas y tiempos de un capítulo (para leer mientras suena). Privado de la app. */
    static File sincro(Context c, String id, int n) {
        File d = new File(c.getFilesDir(), "lector/" + id);
        d.mkdirs();
        return new File(d, String.format(Locale.US, "%03d.json", n));
    }

    // --- por dónde vas escuchando ---
    static int[] posicion(Context c, String id) {
        String s = p(c).getString("pos:" + id, null);
        if (s == null) return null;
        try {
            String[] x = s.split(",");
            return new int[]{Integer.parseInt(x[0]), Integer.parseInt(x[1])};
        } catch (Exception e) {
            return null;
        }
    }

    static void posicion(Context c, String id, int n, int ms) {
        p(c).edit().putString("pos:" + id, n + "," + ms).apply();
    }

    static float velocidad(Context c) { return p(c).getFloat("velocidad", 1f); }
    static void velocidad(Context c, float v) { p(c).edit().putFloat("velocidad", v).apply(); }

    static List<String> librosConPendientes(Context c) {
        List<String> ids = new ArrayList<>();
        for (String k : p(c).getAll().keySet()) if (k.startsWith("pend:")) ids.add(k.substring(5));
        return ids;
    }
}
