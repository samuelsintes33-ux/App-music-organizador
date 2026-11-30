package com.samuel.reconocedor;

import android.app.Activity;
import android.content.Intent;
import android.content.SharedPreferences;
import android.database.Cursor;
import android.net.Uri;
import android.os.Bundle;
import android.provider.OpenableColumns;
import android.text.InputType;
import android.view.View;
import android.widget.Button;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class MainActivity extends Activity {

    private static final int REQ_CANCION = 1;

    private SharedPreferences prefs;
    private final ExecutorService hilo = Executors.newSingleThreadExecutor();

    private EditText etClave;
    private EditText etUsuario;
    private TextView tvArchivo;
    private TextView tvEstado;
    private TextView tvResultado;
    private ImageView ivPortada;
    private Button btnReconocer;
    private Uri uri;

    private int dp(int v) {
        return (int) (v * getResources().getDisplayMetrics().density);
    }

    private Button boton(String texto, View.OnClickListener l) {
        Button b = new Button(this);
        b.setText(texto);
        b.setAllCaps(false);
        b.setOnClickListener(l);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(8);
        b.setLayoutParams(lp);
        return b;
    }

    private TextView texto(String t, int tam) {
        TextView tv = new TextView(this);
        tv.setText(t);
        tv.setTextSize(tam);
        tv.setPadding(0, dp(8), 0, dp(4));
        return tv;
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        prefs = getSharedPreferences("cfg", MODE_PRIVATE);

        LinearLayout raiz = new LinearLayout(this);
        raiz.setOrientation(LinearLayout.VERTICAL);
        int p = dp(20);
        raiz.setPadding(p, p, p, p);

        raiz.addView(texto("Reconocedor de canciones", 24));
        raiz.addView(texto("Versión de prueba: reconoce una canción por su audio y muestra "
                + "sus datos y portada. Todavía no modifica el archivo.", 14));

        raiz.addView(texto("Clave de aplicación de AcoustID", 14));
        etClave = new EditText(this);
        etClave.setSingleLine(true);
        etClave.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        etClave.setText(prefs.getString("clave", ""));
        raiz.addView(etClave);

        raiz.addView(texto("Clave de usuario de AcoustID (opcional por ahora)", 14));
        etUsuario = new EditText(this);
        etUsuario.setSingleLine(true);
        etUsuario.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        etUsuario.setText(prefs.getString("usuario", ""));
        raiz.addView(etUsuario);

        raiz.addView(boton("1. Elegir canción", v -> {
            Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
            i.setType("audio/*");
            i.addCategory(Intent.CATEGORY_OPENABLE);
            startActivityForResult(i, REQ_CANCION);
        }));

        tvArchivo = texto("Sin canción elegida", 14);
        raiz.addView(tvArchivo);

        btnReconocer = boton("2. Reconocer", v -> reconocer());
        raiz.addView(btnReconocer);

        tvEstado = texto("", 14);
        raiz.addView(tvEstado);

        ivPortada = new ImageView(this);
        ivPortada.setScaleType(ImageView.ScaleType.FIT_CENTER);
        raiz.addView(ivPortada, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(260)));

        tvResultado = texto("", 16);
        tvResultado.setTextIsSelectable(true);
        raiz.addView(tvResultado);

        ScrollView sv = new ScrollView(this);
        sv.addView(raiz);
        setContentView(sv);
    }

    @Override
    protected void onActivityResult(int req, int res, Intent data) {
        super.onActivityResult(req, res, data);
        if (req == REQ_CANCION && res == RESULT_OK && data != null && data.getData() != null) {
            uri = data.getData();
            String nombre = "canción elegida";
            try (Cursor c = getContentResolver().query(uri, null, null, null, null)) {
                if (c != null && c.moveToFirst()) {
                    int i = c.getColumnIndex(OpenableColumns.DISPLAY_NAME);
                    if (i >= 0) {
                        nombre = c.getString(i);
                    }
                }
            } catch (Exception ignorada) {
            }
            tvArchivo.setText("Canción: " + nombre);
            tvResultado.setText("");
            tvEstado.setText("");
            ivPortada.setImageBitmap(null);
        }
    }

    private void estado(final String m) {
        runOnUiThread(() -> tvEstado.setText(m));
    }

    private static String o(String s) {
        return (s == null || s.isEmpty()) ? "(vacío)" : s;
    }

    private void reconocer() {
        if (uri == null) {
            tvEstado.setText("Primero elige una canción.");
            return;
        }
        final String clave = etClave.getText().toString().trim();
        final String usuario = etUsuario.getText().toString().trim();
        if (clave.isEmpty()) {
            tvEstado.setText("Falta la clave de aplicación de AcoustID.");
            return;
        }
        prefs.edit().putString("clave", clave).putString("usuario", usuario).apply();

        btnReconocer.setEnabled(false);
        ivPortada.setImageBitmap(null);
        tvResultado.setText("");
        final Uri u = uri;

        hilo.execute(() -> {
            try {
                estado("1/4 Leyendo el audio y calculando la huella…");
                Huella.Resultado h = Huella.calcular(this, u);
                final String actuales = "Etiquetas actuales del archivo:\n"
                        + "Título: " + o(h.titulo) + "\n"
                        + "Artista: " + o(h.artista) + "\n"
                        + "Álbum: " + o(h.album);

                Buscador.Coincidencia c = Buscador.buscar(clave, usuario, h.duracionSeg, h.huella,
                        m -> estado(m));

                final StringBuilder sb = new StringBuilder();
                if (c == null) {
                    sb.append("No pude identificar esta canción.\n\n");
                } else {
                    sb.append("Coincidencia: ").append(Math.round(c.puntaje * 100)).append(" %\n");
                    sb.append("Título: ").append(o(c.titulo)).append("\n");
                    sb.append("Artista: ").append(o(c.artista)).append("\n");
                    sb.append("Álbum: ").append(o(c.albumTitulo));
                    if (c.tipoAlbum != null && !c.tipoAlbum.isEmpty()) {
                        sb.append(" (").append(c.tipoAlbum).append(")");
                    }
                    sb.append("\n");
                    sb.append("Artista del álbum: ").append(o(c.albumArtista)).append("\n");
                    sb.append("Año: ").append(o(c.anio)).append("\n");
                    if (c.pista > 0) {
                        sb.append("Pista: ").append(c.pista);
                        if (c.totalPistas > 0) {
                            sb.append(" de ").append(c.totalPistas);
                        }
                        sb.append("\n");
                    }
                    sb.append("Portada: ").append(c.portada != null ? "encontrada" : "no encontrada")
                            .append("\n\n");
                }
                sb.append(actuales);

                final Buscador.Coincidencia fc = c;
                runOnUiThread(() -> {
                    tvResultado.setText(sb.toString());
                    if (fc != null && fc.portada != null) {
                        ivPortada.setImageBitmap(fc.portada);
                    }
                    tvEstado.setText(fc == null ? "Terminé: no hubo coincidencia." : "Terminé.");
                    btnReconocer.setEnabled(true);
                });
            } catch (Throwable e) {
                final String msg = e.getMessage() != null ? e.getMessage() : e.toString();
                runOnUiThread(() -> {
                    tvEstado.setText("No pude completarlo: " + msg);
                    btnReconocer.setEnabled(true);
                });
            }
        });
    }
}
