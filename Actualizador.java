package com.samuel.reconocedor;

import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageInstaller;
import android.os.Build;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;

/** Busca en los Releases de GitHub una versión más nueva y la instala sobre la actual. */
public class Actualizador {

    /** El workflow de GitHub cambia esto por "usuario/repositorio" al compilar. */
    static final String REPO = "REPO_AQUI";

    public interface Progreso {
        void avance(int porcentaje);
    }

    public static class Info {
        public int numero;
        public String url;
        public long tamano;
    }

    /** Último error al instalar (lo escribe el receptor); la pantalla lo muestra. */
    public static volatile String errorInstalacion = "";

    public static boolean configurado() {
        return REPO.contains("/");
    }

    /** Devuelve la versión publicada, o null si no se puede saber. */
    public static Info ultima() throws Exception {
        if (!configurado()) {
            return null;
        }
        HttpURLConnection c = (HttpURLConnection) new URL(
                "https://api.github.com/repos/" + REPO + "/releases/latest").openConnection();
        c.setConnectTimeout(15000);
        c.setReadTimeout(20000);
        c.setRequestProperty("Accept", "application/vnd.github+json");
        c.setRequestProperty("User-Agent", "ReconocedorMusica");
        if (c.getResponseCode() != 200) {
            throw new Exception("GitHub respondió " + c.getResponseCode());
        }
        StringBuilder sb = new StringBuilder();
        try (InputStream in = c.getInputStream()) {
            byte[] b = new byte[8192];
            int n;
            while ((n = in.read(b)) > 0) {
                sb.append(new String(b, 0, n, "UTF-8"));
            }
        }
        JSONObject j = new JSONObject(sb.toString());
        String tag = j.optString("tag_name", "");
        int guion = tag.lastIndexOf('-');
        Info i = new Info();
        try {
            i.numero = Integer.parseInt(tag.substring(guion + 1).trim());
        } catch (Exception e) {
            return null;
        }
        JSONArray assets = j.optJSONArray("assets");
        for (int k = 0; assets != null && k < assets.length(); k++) {
            JSONObject a = assets.optJSONObject(k);
            if (a != null && a.optString("name", "").endsWith(".apk")) {
                i.url = a.optString("browser_download_url", "");
                i.tamano = a.optLong("size", 0);
                break;
            }
        }
        return (i.url == null || i.url.isEmpty()) ? null : i;
    }

    /** Descarga el APK directo a una sesión de instalación y le pide a Android que lo instale. */
    public static void instalar(Context ctx, Info info, Progreso cb) throws Exception {
        errorInstalacion = "";
        PackageInstaller pi = ctx.getPackageManager().getPackageInstaller();
        PackageInstaller.SessionParams p = new PackageInstaller.SessionParams(
                PackageInstaller.SessionParams.MODE_FULL_INSTALL);
        p.setAppPackageName(ctx.getPackageName());
        int id = pi.createSession(p);
        PackageInstaller.Session s = pi.openSession(id);
        try {
            HttpURLConnection c = (HttpURLConnection) new URL(info.url).openConnection();
            c.setConnectTimeout(20000);
            c.setReadTimeout(40000);
            c.setRequestProperty("User-Agent", "ReconocedorMusica");
            if (c.getResponseCode() != 200) {
                throw new Exception("No pude descargar (" + c.getResponseCode() + ")");
            }
            long total = info.tamano > 0 ? info.tamano : c.getContentLengthLong();
            long hecho = 0;
            int ultimo = -1;
            try (InputStream in = c.getInputStream();
                 OutputStream out = s.openWrite("app", 0, total > 0 ? total : -1)) {
                byte[] b = new byte[65536];
                int n;
                while ((n = in.read(b)) > 0) {
                    out.write(b, 0, n);
                    hecho += n;
                    if (total > 0 && cb != null) {
                        int pc = (int) (hecho * 100 / total);
                        if (pc != ultimo) {
                            ultimo = pc;
                            cb.avance(pc);
                        }
                    }
                }
                s.fsync(out);
            }
            Intent resp = new Intent(ctx, InstalacionReceiver.class);
            int flags = PendingIntent.FLAG_UPDATE_CURRENT;
            if (Build.VERSION.SDK_INT >= 31) {
                flags |= PendingIntent.FLAG_MUTABLE;
            }
            PendingIntent pend = PendingIntent.getBroadcast(ctx, id, resp, flags);
            s.commit(pend.getIntentSender());
        } catch (Exception e) {
            s.abandon();
            throw e;
        } finally {
            s.close();
        }
    }

    /** Recibe el resultado de Android: pide la confirmación al usuario o anota el error. */
    public static class InstalacionReceiver extends android.content.BroadcastReceiver {
        @Override
        @SuppressWarnings("deprecation")
        public void onReceive(Context ctx, Intent intent) {
            int estado = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, -1);
            if (estado == PackageInstaller.STATUS_PENDING_USER_ACTION) {
                Intent confirmar = intent.getParcelableExtra(Intent.EXTRA_INTENT);
                if (confirmar != null) {
                    confirmar.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                    ctx.startActivity(confirmar);
                }
            } else if (estado != PackageInstaller.STATUS_SUCCESS) {
                String m = intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE);
                errorInstalacion = m == null ? "Android no pudo instalarla." : m;
            }
        }
    }
}
