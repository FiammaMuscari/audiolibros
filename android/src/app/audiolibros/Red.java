package app.audiolibros;

import android.content.Context;
import android.net.DhcpInfo;
import android.net.wifi.WifiManager;

import org.json.JSONObject;

import java.io.BufferedInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.HttpURLConnection;
import java.net.InetAddress;
import java.net.SocketTimeoutException;
import java.net.URL;
import java.security.MessageDigest;

/** Habla con la compu: la encuentra en el Wi-Fi, le manda libros y baja los audios. */
final class Red {
    static final int PUERTO_AVISO = 8766;

    interface Progreso { void avance(long hecho, long total); }

    private Red() {}

    /** Pregunta "audiolibros?" a toda la red; la compu contesta con su puerto. */
    static String buscarCompu(Context c) {
        WifiManager wifi = (WifiManager) c.getApplicationContext().getSystemService(Context.WIFI_SERVICE);
        WifiManager.MulticastLock candado = wifi.createMulticastLock("audiolibros");
        candado.acquire();
        try (DatagramSocket s = new DatagramSocket()) {
            s.setBroadcast(true);
            s.setSoTimeout(1500);
            byte[] pregunta = "audiolibros?".getBytes("UTF-8");
            for (int intento = 0; intento < 3; intento++) {
                s.send(new DatagramPacket(pregunta, pregunta.length, InetAddress.getByName("255.255.255.255"), PUERTO_AVISO));
                InetAddress difusion = difusion(wifi);
                if (difusion != null) s.send(new DatagramPacket(pregunta, pregunta.length, difusion, PUERTO_AVISO));
                try {
                    byte[] buf = new byte[512];
                    DatagramPacket r = new DatagramPacket(buf, buf.length);
                    s.receive(r);
                    JSONObject j = new JSONObject(new String(r.getData(), 0, r.getLength(), "UTF-8"));
                    return "http://" + r.getAddress().getHostAddress() + ":" + j.getInt("puerto");
                } catch (SocketTimeoutException ignored) {
                }
            }
        } catch (Exception ignored) {
        } finally {
            candado.release();
        }
        return null;
    }

    private static InetAddress difusion(WifiManager wifi) {
        try {
            DhcpInfo d = wifi.getDhcpInfo();
            if (d == null || d.ipAddress == 0) return null;
            int b = (d.ipAddress & d.netmask) | ~d.netmask;
            byte[] q = new byte[4];
            for (int k = 0; k < 4; k++) q[k] = (byte) ((b >> (k * 8)) & 0xFF);
            return InetAddress.getByAddress(q);
        } catch (Exception e) {
            return null;
        }
    }

    // --- HTTP ---
    private static HttpURLConnection abrir(String url, String metodo) throws IOException {
        HttpURLConnection h = (HttpURLConnection) new URL(url).openConnection();
        h.setRequestMethod(metodo);
        h.setConnectTimeout(5000);
        h.setReadTimeout(60000);
        return h;
    }

    private static String leer(InputStream in) throws IOException {
        ByteArrayOutputStream b = new ByteArrayOutputStream();
        byte[] buf = new byte[8192];
        int n;
        while ((n = in.read(buf)) > 0) b.write(buf, 0, n);
        return b.toString("UTF-8");
    }

    /** Error con el mensaje que manda la compu (campo "detail"). */
    static final class ErrorCompu extends IOException {
        final int codigo;
        ErrorCompu(int codigo, String mensaje) { super(mensaje); this.codigo = codigo; }
    }

    private static JSONObject respuesta(HttpURLConnection h) throws IOException {
        int codigo = h.getResponseCode();
        if (codigo >= 400) {
            String mensaje = "La compu respondió con un error (" + codigo + ").";
            try {
                InputStream e = h.getErrorStream();
                if (e != null) mensaje = new JSONObject(leer(e)).optString("detail", mensaje);
            } catch (Exception ignored) {}
            throw new ErrorCompu(codigo, mensaje);
        }
        try {
            String cuerpo = leer(h.getInputStream());
            return cuerpo.trim().startsWith("{") ? new JSONObject(cuerpo) : new JSONObject().put("lista", new org.json.JSONArray(cuerpo));
        } catch (org.json.JSONException e) {
            throw new IOException("Respuesta rara de la compu.");
        } finally {
            h.disconnect();
        }
    }

    static JSONObject get(String url) throws IOException {
        return respuesta(abrir(url, "GET"));
    }

    static JSONObject enviar(String url, String metodo, JSONObject cuerpo) throws IOException {
        HttpURLConnection h = abrir(url, metodo);
        h.setDoOutput(true);
        h.setRequestProperty("Content-Type", "application/json");
        try (OutputStream o = h.getOutputStream()) { o.write(cuerpo.toString().getBytes("UTF-8")); }
        return respuesta(h);
    }

    /** Sube el EPUB/PDF a la compu (multipart), avisando el progreso. */
    static JSONObject subir(String url, File archivo, Progreso p) throws IOException {
        String limite = "----audiolibros" + System.nanoTime();
        HttpURLConnection h = abrir(url, "POST");
        h.setReadTimeout(10 * 60 * 1000); // leer un PDF grande puede tardar
        h.setDoOutput(true);
        h.setRequestProperty("Content-Type", "multipart/form-data; boundary=" + limite);
        String nombre = archivo.getName().replace("\"", "'");
        byte[] cabeza = ("--" + limite + "\r\nContent-Disposition: form-data; name=\"archivo\"; filename=\"" + nombre
                + "\"\r\nContent-Type: application/octet-stream\r\n\r\n").getBytes("UTF-8");
        byte[] cola = ("\r\n--" + limite + "--\r\n").getBytes("UTF-8");
        h.setFixedLengthStreamingMode(cabeza.length + archivo.length() + cola.length);
        try (OutputStream o = h.getOutputStream(); InputStream in = new FileInputStream(archivo)) {
            o.write(cabeza);
            byte[] buf = new byte[64 * 1024];
            long hecho = 0;
            int n;
            while ((n = in.read(buf)) > 0) {
                o.write(buf, 0, n);
                hecho += n;
                if (p != null) p.avance(hecho, archivo.length());
            }
            o.write(cola);
        }
        return respuesta(h);
    }

    /** Baja un audio a un archivo temporal y lo renombra al final (nunca queda uno a medias). */
    static void bajar(String url, File destino, Progreso p) throws IOException {
        HttpURLConnection h = abrir(url, "GET");
        int codigo = h.getResponseCode();
        if (codigo >= 400) { h.disconnect(); throw new ErrorCompu(codigo, "No se pudo bajar el capítulo."); }
        File temporal = new File(destino.getParentFile(), destino.getName() + ".parcial");
        long total = h.getContentLength();
        try (InputStream in = new BufferedInputStream(h.getInputStream()); OutputStream o = new FileOutputStream(temporal)) {
            byte[] buf = new byte[64 * 1024];
            long hecho = 0;
            int n;
            while ((n = in.read(buf)) > 0) {
                o.write(buf, 0, n);
                hecho += n;
                if (p != null) p.avance(hecho, total);
            }
        } catch (IOException e) {
            temporal.delete();
            throw e;
        } finally {
            h.disconnect();
        }
        if (destino.exists()) destino.delete();
        if (!temporal.renameTo(destino)) throw new IOException("No se pudo guardar el capítulo.");
    }

    /** Huella del archivo: el mismo id que calcula la compu (12 letras de SHA-256). */
    static String huella(File f) throws IOException {
        try (InputStream in = new FileInputStream(f)) {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] buf = new byte[256 * 1024];
            int n;
            while ((n = in.read(buf)) > 0) md.update(buf, 0, n);
            StringBuilder s = new StringBuilder();
            for (byte b : md.digest()) s.append(String.format("%02x", b));
            return s.substring(0, 12);
        } catch (java.security.NoSuchAlgorithmException e) {
            throw new IOException(e);
        }
    }
}
