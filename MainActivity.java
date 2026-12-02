package com.samuel.reconocedor;

import android.Manifest;
import android.app.Activity;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.os.Handler;
import android.os.Looper;
import android.provider.DocumentsContract;
import android.provider.Settings;
import android.content.pm.PackageInfo;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;

import java.io.File;
import java.util.List;

public class MainActivity extends Activity {

    private static final int REQ_CARPETA = 1;
    private static final int REQ_NOTIF = 2;

    private static final int FONDO = Color.parseColor("#0E1418");
    private static final int TARJETA = Color.parseColor("#18222A");
    private static final int ACENTO = Color.parseColor("#22D3A6");
    private static final int TEXTO = Color.parseColor("#E8F0F2");
    private static final int TEXTO2 = Color.parseColor("#93A4AB");
    private static final int CAMPO = Color.parseColor("#0E1418");

    private SharedPreferences prefs;
    private final Handler ui = new Handler(Looper.getMainLooper());

    private TextView tvAct, tvError, tvCarpeta, tvPermiso, tvFase, tvActual, tvContadores, tvLog, tvResumen;
    private EditText etClave, etUsuario, etLimite;
    private Button btnAct, btnIniciar, btnDetener, btnPermiso;
    private ProgressBar barra;
    private ImageView ivPortada;
    private LinearLayout panelProgreso;
    private byte[] portadaMostrada;
    private Actualizador.Info nueva;
    private boolean ocupadoAct;

    private final Runnable refresco = new Runnable() {
        @Override
        public void run() {
            actualizar();
            ui.postDelayed(this, 800);
        }
    };

    // ------------------------------------------------------------ utilidades de diseño

    private int dp(int v) {
        return (int) (v * getResources().getDisplayMetrics().density + 0.5f);
    }

    private GradientDrawable fondo(int color, int radio) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(color);
        g.setCornerRadius(dp(radio));
        return g;
    }

    private TextView texto(String t, int sp, int color, boolean negrita) {
        TextView tv = new TextView(this);
        tv.setText(t);
        tv.setTextSize(sp);
        tv.setTextColor(color);
        if (negrita) {
            tv.setTypeface(Typeface.DEFAULT_BOLD);
        }
        return tv;
    }

    private LinearLayout tarjeta(LinearLayout padre, String titulo) {
        LinearLayout c = new LinearLayout(this);
        c.setOrientation(LinearLayout.VERTICAL);
        c.setBackground(fondo(TARJETA, 18));
        c.setPadding(dp(16), dp(14), dp(16), dp(16));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(12);
        padre.addView(c, lp);
        if (titulo != null) {
            TextView t = texto(titulo, 13, ACENTO, true);
            t.setAllCaps(true);
            t.setLetterSpacing(0.08f);
            c.addView(t);
        }
        return c;
    }

    private Button boton(String t, boolean principal, View.OnClickListener l) {
        Button b = new Button(this);
        b.setText(t);
        b.setAllCaps(false);
        b.setTextSize(15);
        b.setTypeface(Typeface.DEFAULT_BOLD);
        b.setTextColor(principal ? Color.parseColor("#06251D") : TEXTO);
        b.setBackground(fondo(principal ? ACENTO : Color.parseColor("#26343D"), 14));
        b.setOnClickListener(l);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(50));
        lp.topMargin = dp(10);
        b.setLayoutParams(lp);
        return b;
    }

    private EditText campo(String pista, String valor, boolean numero) {
        EditText e = new EditText(this);
        e.setSingleLine(true);
        e.setHint(pista);
        e.setHintTextColor(TEXTO2);
        e.setTextColor(TEXTO);
        e.setTextSize(15);
        e.setInputType(numero ? InputType.TYPE_CLASS_NUMBER
                : InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        e.setText(valor);
        e.setBackground(fondo(CAMPO, 10));
        e.setPadding(dp(12), dp(10), dp(12), dp(10));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(6);
        e.setLayoutParams(lp);
        return e;
    }

    // ----------------------------------------------------------------------- pantalla

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        prefs = getSharedPreferences("cfg", MODE_PRIVATE);
        getWindow().setStatusBarColor(FONDO);
        getWindow().setNavigationBarColor(FONDO);

        LinearLayout raiz = new LinearLayout(this);
        raiz.setOrientation(LinearLayout.VERTICAL);
        raiz.setPadding(dp(16), dp(20), dp(16), dp(28));

        // Encabezado con logo
        LinearLayout cab = new LinearLayout(this);
        cab.setOrientation(LinearLayout.HORIZONTAL);
        cab.setGravity(Gravity.CENTER_VERTICAL);
        ImageView logo = new ImageView(this);
        logo.setBackgroundResource(R.drawable.ic_fondo);
        logo.setImageResource(R.drawable.ic_primer_plano);
        logo.setClipToOutline(true);
        logo.setOutlineProvider(new android.view.ViewOutlineProvider() {
            @Override
            public void getOutline(View v, android.graphics.Outline o) {
                o.setRoundRect(0, 0, v.getWidth(), v.getHeight(), dp(16));
            }
        });
        cab.addView(logo, new LinearLayout.LayoutParams(dp(64), dp(64)));
        LinearLayout tit = new LinearLayout(this);
        tit.setOrientation(LinearLayout.VERTICAL);
        tit.setPadding(dp(14), 0, 0, 0);
        tit.addView(texto("Reconocedor", 26, TEXTO, true));
        tit.addView(texto("Pon tu música en orden, con etiquetas y portadas", 13, TEXTO2, false));
        cab.addView(tit);
        raiz.addView(cab);

        // Actualización
        LinearLayout ca = tarjeta(raiz, "Actualización");
        tvAct = texto("", 14, TEXTO, false);
        tvAct.setPadding(0, dp(8), 0, 0);
        ca.addView(tvAct);
        btnAct = boton("Buscar actualización", false, v -> accionActualizar());
        ca.addView(btnAct);
        tvAct.setText("Versión instalada: " + versionInstalada());

        // 1. Carpeta
        LinearLayout c1 = tarjeta(raiz, "1 · Carpeta con tu música");
        tvCarpeta = texto("", 15, TEXTO, false);
        tvCarpeta.setPadding(0, dp(8), 0, 0);
        c1.addView(tvCarpeta);
        c1.addView(boton("Elegir carpeta", false, v -> elegirCarpeta()));
        tvPermiso = texto("", 13, TEXTO2, false);
        tvPermiso.setPadding(0, dp(10), 0, 0);
        c1.addView(tvPermiso);
        btnPermiso = boton("Dar permiso de acceso a archivos", false, v -> pedirPermisos());
        c1.addView(btnPermiso);

        // 2. Claves
        LinearLayout c2 = tarjeta(raiz, "2 · AcoustID");
        c2.addView(texto("Clave de aplicación", 13, TEXTO2, false));
        etClave = campo("Pega aquí tu clave", prefs.getString("clave", ""), false);
        c2.addView(etClave);
        TextView tu = texto("Clave de usuario (opcional)", 13, TEXTO2, false);
        tu.setPadding(0, dp(10), 0, 0);
        c2.addView(tu);
        etUsuario = campo("Déjala vacía si no tienes", prefs.getString("usuario", ""), false);
        c2.addView(etUsuario);

        // 3. Empezar
        LinearLayout c3 = tarjeta(raiz, "3 · Empezar");
        c3.addView(texto("Cuántas canciones procesar (0 = todas)", 13, TEXTO2, false));
        etLimite = campo("5", prefs.getString("limite", "5"), true);
        c3.addView(etLimite);
        TextView aviso = texto("Para la primera vez, prueba con 5 y revisa cómo quedaron.", 12, TEXTO2, false);
        aviso.setPadding(0, dp(6), 0, 0);
        c3.addView(aviso);
        btnIniciar = boton("Organizar música", true, v -> iniciar());
        c3.addView(btnIniciar);
        tvError = texto("", 13, Color.parseColor("#FFB4A8"), false);
        tvError.setPadding(0, dp(8), 0, 0);
        c3.addView(tvError);
        btnDetener = boton("Detener", false, v -> detener());
        c3.addView(btnDetener);

        // Progreso
        panelProgreso = tarjeta(raiz, "Progreso");
        tvFase = texto("", 15, TEXTO, true);
        tvFase.setPadding(0, dp(8), 0, 0);
        panelProgreso.addView(tvFase);
        barra = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        barra.getProgressDrawable().setTint(ACENTO);
        panelProgreso.addView(barra, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(12)));
        tvActual = texto("", 13, TEXTO2, false);
        tvActual.setSingleLine(true);
        tvActual.setEllipsize(android.text.TextUtils.TruncateAt.MIDDLE);
        tvActual.setPadding(0, dp(6), 0, 0);
        panelProgreso.addView(tvActual);

        LinearLayout fila = new LinearLayout(this);
        fila.setOrientation(LinearLayout.HORIZONTAL);
        fila.setPadding(0, dp(12), 0, 0);
        ivPortada = new ImageView(this);
        ivPortada.setScaleType(ImageView.ScaleType.CENTER_CROP);
        ivPortada.setBackground(fondo(CAMPO, 10));
        ivPortada.setClipToOutline(true);
        fila.addView(ivPortada, new LinearLayout.LayoutParams(dp(84), dp(84)));
        tvContadores = texto("", 14, TEXTO, false);
        tvContadores.setPadding(dp(14), 0, 0, 0);
        fila.addView(tvContadores);
        panelProgreso.addView(fila);

        tvResumen = texto("", 14, ACENTO, true);
        tvResumen.setPadding(0, dp(10), 0, 0);
        panelProgreso.addView(tvResumen);

        // Registro reciente
        LinearLayout c5 = tarjeta(raiz, "Últimos movimientos");
        tvLog = texto("", 12, TEXTO2, false);
        tvLog.setPadding(0, dp(8), 0, 0);
        c5.addView(tvLog);

        ScrollView sv = new ScrollView(this);
        sv.setBackgroundColor(FONDO);
        sv.setFillViewport(true);
        sv.addView(raiz);
        setContentView(sv);

        pedirNotificaciones();
        actualizar();
        buscarActualizacion();
    }

    // -------------------------------------------------------------- actualización

    private long codigoInstalado() {
        try {
            PackageInfo pi = getPackageManager().getPackageInfo(getPackageName(), 0);
            return pi.getLongVersionCode();
        } catch (Exception e) {
            return 0;
        }
    }

    private String versionInstalada() {
        try {
            return getPackageManager().getPackageInfo(getPackageName(), 0).versionName;
        } catch (Exception e) {
            return "?";
        }
    }

    private void buscarActualizacion() {
        if (!Actualizador.configurado() || ocupadoAct) {
            return;
        }
        ocupadoAct = true;
        btnAct.setEnabled(false);
        tvAct.setText("Versión instalada: " + versionInstalada() + "\nBuscando actualización…");
        new Thread(() -> {
            String msg;
            Actualizador.Info i = null;
            try {
                i = Actualizador.ultima();
                if (i != null && i.numero > codigoInstalado()) {
                    msg = "Hay una versión nueva disponible (" + i.numero + ").";
                } else {
                    i = null;
                    msg = "Ya tienes la última versión.";
                }
            } catch (Exception e) {
                i = null;
                msg = "No pude buscar actualizaciones (¿hay internet?).";
            }
            final Actualizador.Info fi = i;
            final String fm = msg;
            runOnUiThread(() -> {
                nueva = fi;
                ocupadoAct = false;
                btnAct.setEnabled(true);
                btnAct.setText(fi != null ? "Descargar e instalar" : "Buscar actualización");
                tvAct.setText("Versión instalada: " + versionInstalada() + "\n" + fm);
            });
        }).start();
    }

    private void accionActualizar() {
        if (nueva == null) {
            buscarActualizacion();
            return;
        }
        if (ServicioOrganizar.ESTADO.corriendo) {
            tvAct.setText("Espera a que termine de organizar o detenlo antes de actualizar.");
            return;
        }
        if (!getPackageManager().canRequestPackageInstalls()) {
            tvAct.setText("Activa \"Permitir instalar apps de esta fuente\" para Reconocedor y vuelve a tocar el botón.");
            startActivity(new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                    Uri.parse("package:" + getPackageName())));
            return;
        }
        final Actualizador.Info i = nueva;
        ocupadoAct = true;
        btnAct.setEnabled(false);
        new Thread(() -> {
            try {
                Actualizador.instalar(this, i, p -> runOnUiThread(
                        () -> tvAct.setText("Descargando… " + p + " %")));
                runOnUiThread(() -> {
                    tvAct.setText("Descargada. Android te pedirá confirmar la instalación.");
                    ocupadoAct = false;
                    btnAct.setEnabled(true);
                });
            } catch (Exception e) {
                runOnUiThread(() -> {
                    tvAct.setText("No pude actualizar: " + e.getMessage());
                    ocupadoAct = false;
                    btnAct.setEnabled(true);
                });
            }
        }).start();
    }

    @Override
    protected void onResume() {
        super.onResume();
        ui.post(refresco);
    }

    @Override
    protected void onPause() {
        super.onPause();
        ui.removeCallbacks(refresco);
        guardar();
    }

    private void guardar() {
        prefs.edit()
                .putString("clave", etClave.getText().toString().trim())
                .putString("usuario", etUsuario.getText().toString().trim())
                .putString("limite", etLimite.getText().toString().trim())
                .apply();
    }

    // ------------------------------------------------------------------- permisos

    private boolean tieneAcceso() {
        return Environment.isExternalStorageManager();
    }

    private void pedirNotificaciones() {
        if (Build.VERSION.SDK_INT >= 33
                && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)
                != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, REQ_NOTIF);
        }
    }

    private void pedirPermisos() {
        try {
            Intent i = new Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
                    Uri.parse("package:" + getPackageName()));
            startActivity(i);
        } catch (Exception e) {
            startActivity(new Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION));
        }
    }

    // -------------------------------------------------------------------- carpeta

    private void elegirCarpeta() {
        Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE);
        startActivityForResult(i, REQ_CARPETA);
    }

    /** Convierte el resultado del selector en una ruta de archivos normal. */
    private static String rutaDeArbol(Uri tree) {
        try {
            String id = DocumentsContract.getTreeDocumentId(tree);
            int dos = id.indexOf(':');
            String volumen = dos < 0 ? id : id.substring(0, dos);
            String resto = dos < 0 ? "" : id.substring(dos + 1);
            File base = "primary".equalsIgnoreCase(volumen)
                    ? Environment.getExternalStorageDirectory()
                    : new File("/storage/" + volumen);
            return resto.isEmpty() ? base.getAbsolutePath() : new File(base, resto).getAbsolutePath();
        } catch (Exception e) {
            return null;
        }
    }

    @Override
    protected void onActivityResult(int req, int res, Intent data) {
        super.onActivityResult(req, res, data);
        if (req == REQ_CARPETA && res == RESULT_OK && data != null && data.getData() != null) {
            String ruta = rutaDeArbol(data.getData());
            if (ruta == null) {
                tvError.setText("No pude entender esa carpeta. Elige otra.");
            } else {
                prefs.edit().putString("carpeta", ruta).apply();
            }
            actualizar();
        }
    }

    // ---------------------------------------------------------------------- acciones

    private void iniciar() {
        guardar();
        String carpeta = prefs.getString("carpeta", "");
        String clave = etClave.getText().toString().trim();
        if (carpeta.isEmpty()) {
            tvError.setText("Primero elige la carpeta con tu música.");
            return;
        }
        if (!tieneAcceso()) {
            tvError.setText("Falta el permiso de acceso a archivos (botón de arriba).");
            return;
        }
        if (clave.isEmpty()) {
            tvError.setText("Falta la clave de aplicación de AcoustID.");
            return;
        }
        int limite = 0;
        try {
            limite = Integer.parseInt(etLimite.getText().toString().trim());
        } catch (Exception ignorada) {
        }
        Intent i = new Intent(this, ServicioOrganizar.class)
                .setAction(ServicioOrganizar.ACCION_INICIAR)
                .putExtra(ServicioOrganizar.EXTRA_CARPETA, carpeta)
                .putExtra(ServicioOrganizar.EXTRA_LIMITE, Math.max(0, limite))
                .putExtra(ServicioOrganizar.EXTRA_CLAVE, clave)
                .putExtra(ServicioOrganizar.EXTRA_USUARIO, etUsuario.getText().toString().trim());
        tvError.setText("");
        startForegroundService(i);
    }

    private void detener() {
        ServicioOrganizar.ESTADO.cancelar = true;
        startService(new Intent(this, ServicioOrganizar.class)
                .setAction(ServicioOrganizar.ACCION_DETENER));
    }

    // -------------------------------------------------------------------- refresco

    private void actualizar() {
        Organizador.Estado e = ServicioOrganizar.ESTADO;
        String carpeta = prefs.getString("carpeta", "");
        tvCarpeta.setText(carpeta.isEmpty() ? "Todavía no elegiste ninguna." : carpeta);

        boolean acceso = tieneAcceso();
        tvPermiso.setText(acceso ? "✔ Acceso a archivos concedido"
                : "Para mover y etiquetar archivos necesito el permiso de acceso a todos los archivos.");
        btnPermiso.setVisibility(acceso ? View.GONE : View.VISIBLE);

        boolean corre = e.corriendo;
        btnIniciar.setEnabled(!corre);
        btnIniciar.setAlpha(corre ? 0.45f : 1f);
        btnDetener.setVisibility(corre ? View.VISIBLE : View.GONE);
        etClave.setEnabled(!corre);
        etUsuario.setEnabled(!corre);
        etLimite.setEnabled(!corre);

        boolean hayAlgo = corre || !e.fase.isEmpty() || e.total > 0;
        panelProgreso.setVisibility(hayAlgo ? View.VISIBLE : View.GONE);
        if (hayAlgo) {
            tvFase.setText(e.fase.isEmpty() ? "…" : e.fase);
            barra.setMax(Math.max(1, e.total));
            barra.setProgress(e.hechos);
            tvActual.setText(e.total > 0 ? e.hechos + " de " + e.total
                    + (e.actual.isEmpty() ? "" : " · " + e.actual) : e.actual);
            tvContadores.setText(
                    "Reconocidas: " + e.reconocidas + "\n"
                            + "Ya estaban listas (saltadas): " + e.yaListas + "\n"
                            + "Audios y grabaciones: " + e.audios + "\n"
                            + "Sin reconocer: " + e.sinReconocer + "\n"
                            + "Nombres limpiados: " + e.limpiadas + "\n"
                            + "Pendientes o con error: " + e.errores);
            tvResumen.setText(e.resumen);
            byte[] p = e.portada;
            if (p != null && p != portadaMostrada) {
                portadaMostrada = p;
                try {
                    Bitmap bm = BitmapFactory.decodeByteArray(p, 0, p.length);
                    if (bm != null) {
                        ivPortada.setImageBitmap(bm);
                    }
                } catch (Throwable ignorada) {
                }
            }
        }
        List<String> l = e.ultimas(8);
        StringBuilder sb = new StringBuilder();
        for (String s : l) {
            if (sb.length() > 0) {
                sb.append("\n");
            }
            sb.append(s);
        }
        tvLog.setText(sb.length() == 0 ? "Aquí verás lo que vaya pasando." : sb.toString());
    }
}
