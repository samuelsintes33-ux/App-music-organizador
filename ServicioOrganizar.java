package com.samuel.reconocedor;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.net.Uri;
import android.os.IBinder;
import android.os.PowerManager;

import java.io.File;

/** Organiza la música en segundo plano, con una notificación, aunque se apague la pantalla. */
public class ServicioOrganizar extends Service {

    public static final String ACCION_INICIAR = "com.samuel.reconocedor.INICIAR";
    public static final String ACCION_DETENER = "com.samuel.reconocedor.DETENER";
    public static final String EXTRA_CARPETA = "carpeta";
    public static final String EXTRA_LIMITE = "limite";
    public static final String EXTRA_CLAVE = "clave";
    public static final String EXTRA_USUARIO = "usuario";

    private static final String CANAL = "organizar";
    private static final int ID_NOTIF = 1;
    private static final double PUNTAJE_MINIMO = 0.8;

    /** Lo comparte con la pantalla principal. */
    public static final Organizador.Estado ESTADO = new Organizador.Estado();

    private PowerManager.WakeLock bloqueo;
    private Thread trabajo;

    @Override
    public IBinder onBind(Intent i) {
        return null;
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        String accion = intent == null ? null : intent.getAction();
        if (ACCION_DETENER.equals(accion)) {
            ESTADO.cancelar = true;
            return START_NOT_STICKY;
        }
        if (!ACCION_INICIAR.equals(accion) || ESTADO.corriendo) {
            if (!ESTADO.corriendo) {
                stopSelf();
            }
            return START_NOT_STICKY;
        }

        crearCanal();
        iniciarEnPrimerPlano(construir("Preparando…", 0, 0));

        final String carpeta = intent.getStringExtra(EXTRA_CARPETA);
        final int limite = intent.getIntExtra(EXTRA_LIMITE, 0);
        final String clave = intent.getStringExtra(EXTRA_CLAVE);
        final String usuario = intent.getStringExtra(EXTRA_USUARIO);

        PowerManager pm = (PowerManager) getSystemService(Context.POWER_SERVICE);
        bloqueo = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "reconocedor:organizar");
        bloqueo.acquire(12L * 60 * 60 * 1000);

        ESTADO.reiniciar();
        ESTADO.corriendo = true; // para que la pantalla lo vea de inmediato
        trabajo = new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    ejecutar(carpeta, limite, clave, usuario);
                } finally {
                    terminar();
                }
            }
        }, "organizador");
        trabajo.start();

        Thread aviso = new Thread(new Runnable() {
            @Override
            public void run() {
                while (ESTADO.corriendo) {
                    NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
                    String txt = ESTADO.actual.isEmpty() ? ESTADO.fase : ESTADO.actual;
                    nm.notify(ID_NOTIF, construir(txt, ESTADO.hechos, ESTADO.total));
                    try {
                        Thread.sleep(2000);
                    } catch (InterruptedException e) {
                        return;
                    }
                }
            }
        }, "aviso");
        aviso.setDaemon(true);
        aviso.start();
        return START_NOT_STICKY;
    }

    private void ejecutar(String carpeta, int limite, String clave, String usuario) {
        try {
            File cache = new File(getCacheDir(), "portadas");
            final Buscador buscador = new Buscador(clave, usuario == null ? "" : usuario,
                    PUNTAJE_MINIMO, cache, new Buscador.RedHttp());
            Organizador.Motor motor = new Organizador.Motor() {
                @Override
                public Organizador.Analisis analizarTexto(File f) throws Exception {
                    android.media.MediaMetadataRetriever mr = new android.media.MediaMetadataRetriever();
                    Organizador.Analisis a = new Organizador.Analisis();
                    String titulo = null, artista = null;
                    try {
                        mr.setDataSource(f.getAbsolutePath());
                        String d = mr.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_DURATION);
                        if (d != null) {
                            a.duracionSeg = (int) Math.round(Long.parseLong(d) / 1000.0);
                        }
                        titulo = mr.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_TITLE);
                        artista = mr.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_ARTIST);
                    } catch (Exception e) {
                        throw new Organizador.ErrorArchivo(String.valueOf(e.getMessage()));
                    } finally {
                        try {
                            mr.release();
                        } catch (Exception ignorada) {
                        }
                    }
                    if (a.duracionSeg < 40) {
                        return a;
                    }
                    String n = f.getName();
                    int punto = n.lastIndexOf('.');
                    String sinExt = punto > 0 ? n.substring(0, punto) : n;
                    a.datos = buscador.buscarPorTexto(a.duracionSeg, titulo, artista, sinExt);
                    if (a.datos == null) {
                        a.datos = buscador.buscarPorTextoAmplio(a.duracionSeg, sinExt);
                    }
                    a.porTexto = a.datos != null;
                    return a;
                }

                @Override
                public Organizador.Analisis analizar(File f) throws Exception {
                    Huella.Resultado h;
                    try {
                        h = Huella.calcular(ServicioOrganizar.this, Uri.fromFile(f));
                    } catch (Exception e) {
                        throw new Organizador.ErrorArchivo(String.valueOf(e.getMessage()));
                    }
                    Organizador.Analisis a = new Organizador.Analisis();
                    a.duracionSeg = h.duracionSeg;
                    a.artistaActual = h.artista;
                    a.tituloActual = h.titulo;
                    a.albumActual = h.album;
                    if (h.huella != null) {
                        a.datos = buscador.buscar(h.duracionSeg, h.huella);
                    }
                    // Si el audio no se reconoció, pruebo con el texto: etiquetas y nombre del archivo
                    if (a.datos == null && h.duracionSeg >= 40) {
                        String n = f.getName();
                        int punto = n.lastIndexOf('.');
                        a.datos = buscador.buscarPorTexto(h.duracionSeg, h.titulo, h.artista,
                                punto > 0 ? n.substring(0, punto) : n);
                        a.porTexto = a.datos != null;
                    }
                    return a;
                }
            };
            new Organizador(new File(carpeta), limite, motor, ESTADO).ejecutar();
        } catch (Throwable t) {
            ESTADO.resumen = "Error inesperado: " + t;
            ESTADO.log("⛔ " + t);
        }
    }

    private void terminar() {
        ESTADO.corriendo = false;
        try {
            if (bloqueo != null && bloqueo.isHeld()) {
                bloqueo.release();
            }
        } catch (Exception ignorada) {
        }
        stopForeground(STOP_FOREGROUND_REMOVE);
        NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        Notification n = new Notification.Builder(this, CANAL)
                .setSmallIcon(android.R.drawable.stat_sys_download_done)
                .setContentTitle("Reconocedor")
                .setContentText(ESTADO.resumen.isEmpty() ? "Terminé." : ESTADO.resumen)
                .setContentIntent(abrirApp())
                .setAutoCancel(true)
                .build();
        nm.notify(ID_NOTIF + 1, n);
        stopSelf();
    }

    private void crearCanal() {
        NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        NotificationChannel c = new NotificationChannel(CANAL, "Organizando música",
                NotificationManager.IMPORTANCE_LOW);
        nm.createNotificationChannel(c);
    }

    private PendingIntent abrirApp() {
        Intent i = new Intent(this, MainActivity.class);
        i.setFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        return PendingIntent.getActivity(this, 0, i, PendingIntent.FLAG_IMMUTABLE);
    }

    private Notification construir(String texto, int hechos, int total) {
        Intent stop = new Intent(this, ServicioOrganizar.class).setAction(ACCION_DETENER);
        PendingIntent pi = PendingIntent.getService(this, 1, stop, PendingIntent.FLAG_IMMUTABLE);
        Notification.Builder b = new Notification.Builder(this, CANAL)
                .setSmallIcon(android.R.drawable.stat_sys_download)
                .setContentTitle(total > 0 ? "Organizando música (" + hechos + " de " + total + ")"
                        : "Organizando música")
                .setContentText(texto)
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .setContentIntent(abrirApp())
                .addAction(new Notification.Action.Builder(null, "Detener", pi).build());
        if (total > 0) {
            b.setProgress(total, hechos, false);
        } else {
            b.setProgress(0, 0, true);
        }
        return b.build();
    }

    private void iniciarEnPrimerPlano(Notification n) {
        startForeground(ID_NOTIF, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC);
    }

    @Override
    public void onDestroy() {
        ESTADO.cancelar = true;
        try {
            if (bloqueo != null && bloqueo.isHeld()) {
                bloqueo.release();
            }
        } catch (Exception ignorada) {
        }
        super.onDestroy();
    }
}
