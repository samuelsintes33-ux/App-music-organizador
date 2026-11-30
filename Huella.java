package com.samuel.reconocedor;

import android.content.Context;
import android.media.AudioFormat;
import android.media.MediaCodec;
import android.media.MediaExtractor;
import android.media.MediaFormat;
import android.media.MediaMetadataRetriever;
import android.net.Uri;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.FloatBuffer;
import java.nio.ShortBuffer;

/** Lee una canción, la decodifica y calcula su huella de audio (Chromaprint). */
public class Huella {

    static {
        System.loadLibrary("reconocedor");
    }

    static native long iniciar(int sampleRate, int canales);

    static native boolean alimentar(long ctx, short[] datos, int cantidad);

    /** Devuelve la huella y libera el contexto. */
    static native String terminar(long ctx);

    static native void liberar(long ctx);

    public static class Resultado {
        public String huella;
        public int duracionSeg;
        public String titulo;
        public String artista;
        public String album;
    }

    // AcoustID usa los primeros 120 segundos de la canción
    private static final int SEGUNDOS_MAX = 120;
    private static final long TIEMPO_MAX_MS = 90000;

    public static Resultado calcular(Context ctx, Uri uri) throws Exception {
        Resultado r = new Resultado();

        // Etiquetas que ya tiene el archivo y duración
        MediaMetadataRetriever mr = new MediaMetadataRetriever();
        try {
            mr.setDataSource(ctx, uri);
            String d = mr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION);
            if (d != null) {
                r.duracionSeg = (int) Math.round(Long.parseLong(d) / 1000.0);
            }
            r.titulo = mr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_TITLE);
            r.artista = mr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ARTIST);
            r.album = mr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ALBUM);
        } catch (Exception ignorada) {
            // seguimos: lo importante es el audio
        } finally {
            try {
                mr.release();
            } catch (Exception ignorada) {
            }
        }

        MediaExtractor ex = new MediaExtractor();
        MediaCodec codec = null;
        long chroma = 0;
        boolean terminado = false;
        try {
            ex.setDataSource(ctx, uri, null);
            int pista = -1;
            MediaFormat fmt = null;
            for (int i = 0; i < ex.getTrackCount(); i++) {
                MediaFormat f = ex.getTrackFormat(i);
                String m = f.getString(MediaFormat.KEY_MIME);
                if (m != null && m.startsWith("audio/")) {
                    pista = i;
                    fmt = f;
                    break;
                }
            }
            if (pista < 0) {
                throw new Exception("El archivo no tiene audio");
            }
            if (r.duracionSeg <= 0 && fmt.containsKey(MediaFormat.KEY_DURATION)) {
                r.duracionSeg = (int) Math.round(fmt.getLong(MediaFormat.KEY_DURATION) / 1000000.0);
            }
            if (r.duracionSeg <= 0) {
                throw new Exception("No pude saber cuánto dura la canción");
            }

            ex.selectTrack(pista);
            codec = MediaCodec.createDecoderByType(fmt.getString(MediaFormat.KEY_MIME));
            codec.configure(fmt, null, null, 0);
            codec.start();

            MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
            boolean finEntrada = false;
            boolean finSalida = false;
            boolean flotante = false;
            int canales = 2;
            long limite = Long.MAX_VALUE;
            long muestras = 0; // por canal
            long inicio = System.currentTimeMillis();

            while (!finSalida) {
                if (System.currentTimeMillis() - inicio > TIEMPO_MAX_MS) {
                    throw new Exception("El audio tardó demasiado en decodificarse");
                }

                if (!finEntrada) {
                    int ib = codec.dequeueInputBuffer(10000);
                    if (ib >= 0) {
                        ByteBuffer in = codec.getInputBuffer(ib);
                        int n = ex.readSampleData(in, 0);
                        if (n < 0) {
                            codec.queueInputBuffer(ib, 0, 0, 0,
                                    MediaCodec.BUFFER_FLAG_END_OF_STREAM);
                            finEntrada = true;
                        } else {
                            codec.queueInputBuffer(ib, 0, n, ex.getSampleTime(), 0);
                            ex.advance();
                        }
                    }
                }

                int ob = codec.dequeueOutputBuffer(info, 10000);
                if (ob >= 0) {
                    if (info.size > 0) {
                        if (chroma == 0) {
                            MediaFormat of = codec.getOutputFormat(ob);
                            int rate = of.getInteger(MediaFormat.KEY_SAMPLE_RATE);
                            canales = of.getInteger(MediaFormat.KEY_CHANNEL_COUNT);
                            if (of.containsKey(MediaFormat.KEY_PCM_ENCODING)) {
                                flotante = of.getInteger(MediaFormat.KEY_PCM_ENCODING)
                                        == AudioFormat.ENCODING_PCM_FLOAT;
                            }
                            chroma = iniciar(rate, canales);
                            if (chroma == 0) {
                                throw new Exception("No pude iniciar el cálculo de la huella");
                            }
                            limite = (long) rate * SEGUNDOS_MAX;
                        }

                        ByteBuffer out = codec.getOutputBuffer(ob);
                        out.position(info.offset);
                        out.limit(info.offset + info.size);
                        ByteBuffer vista = out.slice().order(ByteOrder.nativeOrder());

                        short[] datos;
                        if (flotante) {
                            FloatBuffer fb = vista.asFloatBuffer();
                            int n = fb.remaining();
                            datos = new short[n];
                            for (int i = 0; i < n; i++) {
                                float v = fb.get();
                                if (v > 1f) v = 1f;
                                if (v < -1f) v = -1f;
                                datos[i] = (short) (v * 32767f);
                            }
                        } else {
                            ShortBuffer sb = vista.asShortBuffer();
                            int n = sb.remaining();
                            datos = new short[n];
                            sb.get(datos);
                        }
                        alimentar(chroma, datos, datos.length);
                        muestras += datos.length / Math.max(1, canales);
                    }
                    boolean eos = (info.flags & MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0;
                    codec.releaseOutputBuffer(ob, false);
                    if (eos || muestras >= limite) {
                        finSalida = true;
                    }
                }
            }

            if (chroma == 0) {
                throw new Exception("No pude decodificar el audio de este archivo");
            }
            long c = chroma;
            terminado = true;
            r.huella = terminar(c);
            if (r.huella == null || r.huella.isEmpty()) {
                throw new Exception("La canción es muy corta o no pude calcular su huella");
            }
            return r;
        } finally {
            if (chroma != 0 && !terminado) {
                liberar(chroma);
            }
            if (codec != null) {
                try {
                    codec.stop();
                } catch (Exception ignorada) {
                }
                try {
                    codec.release();
                } catch (Exception ignorada) {
                }
            }
            ex.release();
        }
    }
}
