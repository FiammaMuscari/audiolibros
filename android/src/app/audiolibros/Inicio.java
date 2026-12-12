package app.audiolibros;

import android.Manifest;
import android.app.Activity;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.Bundle;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.io.File;
import java.util.List;

/** Lista de libros que hay en el Aura. Tocar uno abre la pantalla para generar su audiolibro. */
public class Inicio extends Activity implements Bajador.Oyente {
    private LinearLayout lista;
    private TextView compu;
    private TextView aviso;
    private TextView espacio;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        ScrollView desplazable = new ScrollView(this);
        desplazable.setBackgroundColor(Ui.BLANCO);
        LinearLayout raiz = Ui.columna(this);
        int m = Ui.dp(this, 16);
        raiz.setPadding(m, m, m, m);
        desplazable.addView(raiz);

        raiz.addView(Ui.texto(this, "Audiolibros", 26, true));
        raiz.addView(Ui.gris(this, "Elige un libro: la compu lo convierte en audio y los capítulos quedan en Música › Audiolibros."));

        LinearLayout filaCompu = Ui.fila(this);
        compu = Ui.texto(this, "Buscando la compu…", 16, false);
        filaCompu.addView(compu, Ui.peso(this, 1, 0));
        filaCompu.addView(Ui.boton(this, "Buscar", v -> buscarCompu()));
        raiz.addView(filaCompu, Ui.ancho(this, 12));

        espacio = Ui.gris(this, "");
        raiz.addView(espacio, Ui.ancho(this, 4));
        aviso = Ui.texto(this, "", 16, true);
        aviso.setVisibility(View.GONE);
        raiz.addView(aviso, Ui.ancho(this, 8));

        raiz.addView(Ui.linea(this), Ui.ancho(this, 12));
        lista = Ui.columna(this);
        raiz.addView(lista, Ui.ancho(this, 4));
        setContentView(desplazable);
    }

    @Override
    protected void onResume() {
        super.onResume();
        Bajador.escuchar(this);
        if (necesitaPermiso()) {
            mostrarPedidoDePermiso();
        } else {
            cargarLibros();
        }
        if (Datos.servidor(this) == null) buscarCompu();
        else compu.setText("Compu: " + Datos.servidor(this).replace("http://", ""));
        if (!Datos.librosConPendientes(this).isEmpty()) Bajador.despertar(this);
        cambio();
    }

    @Override
    protected void onPause() {
        super.onPause();
        Bajador.dejar(this);
    }

    private boolean necesitaPermiso() {
        return Build.VERSION.SDK_INT >= 23
                && checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE) != PackageManager.PERMISSION_GRANTED;
    }

    private void mostrarPedidoDePermiso() {
        lista.removeAllViews();
        lista.addView(Ui.texto(this, "Para ver tus libros y guardar los audios, la app necesita permiso para usar los archivos.", 17, false));
        lista.addView(Ui.principal(this, "Dar permiso", v -> requestPermissions(new String[]{
                Manifest.permission.READ_EXTERNAL_STORAGE, Manifest.permission.WRITE_EXTERNAL_STORAGE}, 1)), Ui.ancho(this, 12));
    }

    @Override
    public void onRequestPermissionsResult(int codigo, String[] permisos, int[] resultados) {
        if (!necesitaPermiso()) cargarLibros();
    }

    private void buscarCompu() {
        compu.setText("Buscando la compu en el Wi-Fi…");
        new Thread(() -> {
            String url = Red.buscarCompu(this);
            runOnUiThread(() -> {
                if (url != null) {
                    Datos.servidor(this, url);
                    compu.setText("Compu: " + url.replace("http://", ""));
                } else {
                    compu.setText("No encuentro la compu. Revisa que esté prendida y en el mismo Wi-Fi.");
                }
            });
        }).start();
    }

    private void cargarLibros() {
        lista.removeAllViews();
        lista.addView(Ui.gris(this, "Buscando libros…"));
        new Thread(() -> {
            List<File> libros = Datos.librosEnElAura();
            runOnUiThread(() -> pintar(libros));
        }).start();
    }

    private void pintar(List<File> libros) {
        lista.removeAllViews();
        if (libros.isEmpty()) {
            lista.addView(Ui.texto(this, "No encontré libros EPUB ni PDF en Books, Download ni Documents.", 17, false));
            return;
        }
        for (File f : libros) {
            LinearLayout caja = Ui.caja(this);
            caja.addView(Ui.texto(this, Datos.nombreSinExtension(f), 18, true));
            String extension = f.getName().substring(f.getName().lastIndexOf('.') + 1).toUpperCase();
            String detalle = extension + " · " + Ui.tamano(f.length());
            String id = Datos.idGuardado(this, f);
            if (id != null) {
                int bajados = Datos.locales(this, id).size();
                int pedidos = Datos.pendientes(this, id).size();
                org.json.JSONObject l = Datos.libro(this, id);
                int total = l != null && l.optJSONArray("capitulos") != null ? l.optJSONArray("capitulos").length() : 0;
                if (total > 0) detalle += " · " + bajados + " de " + total + " capítulos en el Aura";
                if (pedidos > 0) detalle += " · " + pedidos + " en camino";
            }
            caja.addView(Ui.gris(this, detalle));
            caja.setOnClickListener(v -> {
                Intent i = new Intent(this, Libro.class);
                i.putExtra("ruta", f.getAbsolutePath());
                startActivity(i);
            });
            lista.addView(caja, Ui.ancho(this, 10));
        }
    }

    @Override
    public void cambio() {
        long libre = Datos.espacioLibre();
        espacio.setText(libre >= 0 ? "Espacio libre en el Aura: " + Ui.tamano(libre) : "");
        String m = Bajador.mensaje;
        aviso.setVisibility(m == null ? View.GONE : View.VISIBLE);
        if (m != null) aviso.setText(m);
    }
}
