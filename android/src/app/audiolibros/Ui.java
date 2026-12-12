package app.audiolibros;

import android.content.Context;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.StateListDrawable;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;

/** Vistas en blanco y negro, grandes y sin animaciones: pensadas para tinta electrónica. */
final class Ui {
    static final int NEGRO = Color.BLACK;
    static final int BLANCO = Color.WHITE;
    static final int GRIS = Color.rgb(90, 90, 90);

    private Ui() {}

    static int dp(Context c, float v) {
        return Math.round(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, c.getResources().getDisplayMetrics()));
    }

    static TextView texto(Context c, String s, float sp, boolean negrita) {
        TextView t = new TextView(c);
        t.setText(s);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
        t.setTextColor(NEGRO);
        if (negrita) t.setTypeface(Typeface.DEFAULT_BOLD);
        return t;
    }

    static TextView gris(Context c, String s) {
        TextView t = texto(c, s, 15, false);
        t.setTextColor(GRIS);
        return t;
    }

    static GradientDrawable fondo(Context c, int relleno, int borde) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(relleno);
        g.setStroke(dp(c, 2), borde);
        g.setCornerRadius(dp(c, 8));
        return g;
    }

    private static Button base(Context c, String s, View.OnClickListener l, boolean principal) {
        Button b = new Button(c);
        b.setText(s);
        b.setAllCaps(false);
        b.setTextSize(TypedValue.COMPLEX_UNIT_SP, 17);
        b.setMinHeight(dp(c, 52));
        b.setPadding(dp(c, 14), dp(c, 6), dp(c, 14), dp(c, 6));
        StateListDrawable estados = new StateListDrawable();
        estados.addState(new int[]{-android.R.attr.state_enabled}, fondo(c, BLANCO, Color.LTGRAY));
        estados.addState(new int[]{android.R.attr.state_pressed}, fondo(c, Color.LTGRAY, NEGRO));
        estados.addState(new int[]{}, fondo(c, principal ? NEGRO : BLANCO, NEGRO));
        b.setBackground(estados);
        b.setTextColor(new android.content.res.ColorStateList(
                new int[][]{{-android.R.attr.state_enabled}, {}},
                new int[]{Color.LTGRAY, principal ? BLANCO : NEGRO}));
        b.setStateListAnimator(null);
        b.setOnClickListener(l);
        return b;
    }

    static Button boton(Context c, String s, View.OnClickListener l) {
        return base(c, s, l, false);
    }

    static Button principal(Context c, String s, View.OnClickListener l) {
        return base(c, s, l, true);
    }

    static LinearLayout columna(Context c) {
        LinearLayout l = new LinearLayout(c);
        l.setOrientation(LinearLayout.VERTICAL);
        return l;
    }

    static LinearLayout fila(Context c) {
        LinearLayout l = new LinearLayout(c);
        l.setOrientation(LinearLayout.HORIZONTAL);
        l.setGravity(Gravity.CENTER_VERTICAL);
        return l;
    }

    static LinearLayout.LayoutParams ancho(Context c, int arriba) {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        p.topMargin = dp(c, arriba);
        return p;
    }

    static LinearLayout.LayoutParams peso(Context c, float peso, int margen) {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, peso);
        p.leftMargin = dp(c, margen);
        p.rightMargin = dp(c, margen);
        return p;
    }

    static View linea(Context c) {
        View v = new View(c);
        v.setBackgroundColor(NEGRO);
        v.setLayoutParams(new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(c, 1)));
        return v;
    }

    static LinearLayout caja(Context c) {
        LinearLayout l = columna(c);
        l.setBackground(fondo(c, BLANCO, NEGRO));
        int p = dp(c, 14);
        l.setPadding(p, p, p, p);
        return l;
    }

    static String tamano(long bytes) {
        if (bytes >= 1_000_000_000L) return String.format(java.util.Locale.US, "%.1f GB", bytes / 1e9).replace('.', ',');
        if (bytes >= 1_000_000L) return Math.round(bytes / 1e6) + " MB";
        return Math.max(1, Math.round(bytes / 1e3)) + " KB";
    }

    static String duracion(double segundos) {
        long min = Math.round(segundos / 60);
        if (min < 60) return Math.max(1, min) + " min";
        long h = min / 60, m = min % 60;
        return m == 0 ? h + " h" : h + " h " + m + " min";
    }

    static String reloj(int ms) {
        int s = Math.max(0, ms / 1000);
        int h = s / 3600, m = (s % 3600) / 60, ss = s % 60;
        return h > 0 ? String.format(java.util.Locale.US, "%d:%02d:%02d", h, m, ss) : String.format(java.util.Locale.US, "%d:%02d", m, ss);
    }
}
