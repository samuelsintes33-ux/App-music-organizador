package com.samuel.reconocedor;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.RandomAccessFile;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Escribe etiquetas y portada dentro de archivos mp3 (ID3v2) y m4a (MP4).
 * No toca el audio. El archivo original solo se reemplaza al final, cuando el nuevo
 * quedó completo, así que si algo falla el original queda como estaba.
 * No usa nada de Android para poder probarse en cualquier computadora.
 */
public class Etiquetas {

    public static class Datos {
        public String titulo, artista, album, artistaAlbum, anio;
        public int pista, totalPistas, disco, totalDiscos;
        public String recordingId, releaseId;
        public byte[] portada;
        public String portadaMime; // image/jpeg o image/png

        // Datos del reconocimiento, no se escriben en el archivo
        public double puntaje;
        public String artistaPrincipal;
    }

    public static boolean admite(String extension) {
        String e = extension == null ? "" : extension.toLowerCase(Locale.ROOT);
        return e.equals("mp3") || e.equals("m4a") || e.equals("mp4") || e.equals("m4b");
    }

    public static void escribir(File archivo, Datos d) throws IOException {
        String n = archivo.getName().toLowerCase(Locale.ROOT);
        if (n.endsWith(".mp3")) {
            escribirMp3(archivo, d);
        } else if (n.endsWith(".m4a") || n.endsWith(".mp4") || n.endsWith(".m4b")) {
            escribirMp4(archivo, d);
        } else {
            throw new IOException("Formato sin soporte para etiquetas");
        }
    }

    // =====================================================================
    //  Utilidades
    // =====================================================================

    /** Indica si el archivo ya lleva la marca de MusicBrainz que escribe esta app (ya se reconoció). */
    public static boolean yaReconocida(File f) {
        String nombre = f.getName();
        String ext = nombre.substring(nombre.lastIndexOf('.') + 1).toLowerCase(Locale.ROOT);
        try (RandomAccessFile r = new RandomAccessFile(f, "r")) {
            long len = r.length();
            if (ext.equals("mp3")) {
                if (len < 10) {
                    return false;
                }
                byte[] cab = new byte[10];
                r.readFully(cab);
                if (cab[0] != 'I' || cab[1] != 'D' || cab[2] != '3') {
                    return false;
                }
                long tam = Math.min(10L + sincro(cab, 6), 16L << 20);
                byte[] b = new byte[(int) Math.min(tam, len) - 10];
                r.readFully(b);
                return contiene(b, "http://musicbrainz.org\0");
            }
            if (admite(ext)) {
                int ventana = (int) Math.min(len, 3L << 20);
                byte[] b = new byte[ventana];
                r.readFully(b);
                if (contiene(b, "MusicBrainz Track Id")) {
                    return true;
                }
                if (len > ventana) {
                    r.seek(len - ventana);
                    r.readFully(b);
                    return contiene(b, "MusicBrainz Track Id");
                }
            }
        } catch (Exception ex) {
            return false;
        }
        return false;
    }

    private static boolean contiene(byte[] b, String texto) {
        byte[] t = texto.getBytes(StandardCharsets.ISO_8859_1);
        outer:
        for (int i = 0; i + t.length <= b.length; i++) {
            for (int j = 0; j < t.length; j++) {
                if (b[i + j] != t[j]) {
                    continue outer;
                }
            }
            return true;
        }
        return false;
    }

    private static int sincro(byte[] b, int o) {
        return ((b[o] & 0x7F) << 21) | ((b[o + 1] & 0x7F) << 14) | ((b[o + 2] & 0x7F) << 7) | (b[o + 3] & 0x7F);
    }

    private static void ponerSincro(byte[] b, int o, int v) {
        b[o] = (byte) ((v >> 21) & 0x7F);
        b[o + 1] = (byte) ((v >> 14) & 0x7F);
        b[o + 2] = (byte) ((v >> 7) & 0x7F);
        b[o + 3] = (byte) (v & 0x7F);
    }

    private static int be32(byte[] b, int o) {
        return ((b[o] & 0xFF) << 24) | ((b[o + 1] & 0xFF) << 16) | ((b[o + 2] & 0xFF) << 8) | (b[o + 3] & 0xFF);
    }

    private static void ponerBe32(byte[] b, int o, int v) {
        b[o] = (byte) (v >> 24);
        b[o + 1] = (byte) (v >> 16);
        b[o + 2] = (byte) (v >> 8);
        b[o + 3] = (byte) v;
    }

    private static boolean hay(String s) {
        return s != null && !s.trim().isEmpty();
    }

    private static byte[] unir(List<byte[]> partes) {
        int total = 0;
        for (byte[] p : partes) {
            total += p.length;
        }
        byte[] r = new byte[total];
        int o = 0;
        for (byte[] p : partes) {
            System.arraycopy(p, 0, r, o, p.length);
            o += p.length;
        }
        return r;
    }

    private static void copiar(RandomAccessFile origen, long desde, long hasta, OutputStream out)
            throws IOException {
        byte[] buf = new byte[65536];
        origen.seek(desde);
        long falta = hasta - desde;
        while (falta > 0) {
            int n = origen.read(buf, 0, (int) Math.min(buf.length, falta));
            if (n < 0) {
                throw new IOException("El archivo terminó antes de lo esperado");
            }
            out.write(buf, 0, n);
            falta -= n;
        }
    }

    /** Reemplaza el archivo por el temporal ya completo, conservando la fecha de modificación. */
    private static void reemplazar(File tmp, File destino, long fecha) throws IOException {
        tmp.setLastModified(fecha);
        try {
            Files.move(tmp.toPath(), destino.toPath(),
                    StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } catch (Exception e) {
            Files.move(tmp.toPath(), destino.toPath(), StandardCopyOption.REPLACE_EXISTING);
        }
    }

    private static File temporal(File f) {
        return new File(f.getParentFile(), "." + f.getName() + ".reco.tmp");
    }

    // =====================================================================
    //  MP3 (ID3v2)
    // =====================================================================

    private static byte[] textoId3(String id, String texto, int version) {
        byte[] datos;
        if (StandardCharsets.ISO_8859_1.newEncoder().canEncode(texto)) {
            byte[] t = texto.getBytes(StandardCharsets.ISO_8859_1);
            datos = new byte[1 + t.length];
            datos[0] = 0;
            System.arraycopy(t, 0, datos, 1, t.length);
        } else if (version == 4) {
            byte[] t = texto.getBytes(StandardCharsets.UTF_8);
            datos = new byte[1 + t.length];
            datos[0] = 3;
            System.arraycopy(t, 0, datos, 1, t.length);
        } else {
            byte[] t = texto.getBytes(StandardCharsets.UTF_16LE);
            datos = new byte[1 + 2 + t.length];
            datos[0] = 1;
            datos[1] = (byte) 0xFF;
            datos[2] = (byte) 0xFE;
            System.arraycopy(t, 0, datos, 3, t.length);
        }
        return marco(id, datos, version);
    }

    private static byte[] marco(String id, byte[] datos, int version) {
        byte[] r = new byte[10 + datos.length];
        byte[] idb = id.getBytes(StandardCharsets.ISO_8859_1);
        System.arraycopy(idb, 0, r, 0, 4);
        if (version == 4) {
            ponerSincro(r, 4, datos.length);
        } else {
            ponerBe32(r, 4, datos.length);
        }
        System.arraycopy(datos, 0, r, 10, datos.length);
        return r;
    }

    private static String parDe(int n, int total) {
        if (n <= 0) {
            return null;
        }
        return total > 0 ? n + "/" + total : String.valueOf(n);
    }

    private static boolean idValido(byte[] b, int o) {
        for (int i = 0; i < 4; i++) {
            byte c = b[o + i];
            if (!((c >= 'A' && c <= 'Z') || (c >= '0' && c <= '9'))) {
                return false;
            }
        }
        return true;
    }

    private static void escribirMp3(File f, Datos d) throws IOException {
        long tam = f.length();
        long inicioAudio = 0;
        int version = 3;
        byte[] viejo = new byte[0];
        boolean conservar = false;

        try (RandomAccessFile raf = new RandomAccessFile(f, "r")) {
            if (tam >= 10) {
                byte[] cab = new byte[10];
                raf.readFully(cab);
                boolean esId3 = cab[0] == 'I' && cab[1] == 'D' && cab[2] == '3'
                        && (cab[6] & 0x80) == 0 && (cab[7] & 0x80) == 0
                        && (cab[8] & 0x80) == 0 && (cab[9] & 0x80) == 0;
                if (esId3) {
                    int ver = cab[3];
                    int flags = cab[5] & 0xFF;
                    int tamTag = sincro(cab, 6);
                    boolean pie = ver == 4 && (flags & 0x10) != 0;
                    inicioAudio = 10L + tamTag + (pie ? 10 : 0);
                    if (inicioAudio > tam) {
                        throw new IOException("La etiqueta del archivo está dañada");
                    }
                    // Solo se conservan los marcos viejos si la etiqueta es simple (2.3 o 2.4 sin extras)
                    if ((ver == 3 || ver == 4) && (flags & 0xF0) == 0) {
                        version = ver;
                        conservar = true;
                        viejo = new byte[tamTag];
                        raf.readFully(viejo);
                    }
                }
            }
        }

        // Marcos nuevos
        List<byte[]> nuevos = new ArrayList<>();
        Set<String> reemplazar = new HashSet<>();
        if (hay(d.titulo)) {
            nuevos.add(textoId3("TIT2", d.titulo, version));
            reemplazar.add("TIT2");
        }
        if (hay(d.artista)) {
            nuevos.add(textoId3("TPE1", d.artista, version));
            reemplazar.add("TPE1");
        }
        if (hay(d.album)) {
            nuevos.add(textoId3("TALB", d.album, version));
            reemplazar.add("TALB");
        }
        if (hay(d.artistaAlbum)) {
            nuevos.add(textoId3("TPE2", d.artistaAlbum, version));
            reemplazar.add("TPE2");
        }
        if (hay(d.anio)) {
            nuevos.add(textoId3(version == 4 ? "TDRC" : "TYER", d.anio.trim(), version));
            reemplazar.add("TYER");
            reemplazar.add("TDRC");
        }
        String p = parDe(d.pista, d.totalPistas);
        if (p != null) {
            nuevos.add(textoId3("TRCK", p, version));
            reemplazar.add("TRCK");
        }
        String ds = parDe(d.disco, d.totalDiscos);
        if (ds != null) {
            nuevos.add(textoId3("TPOS", ds, version));
            reemplazar.add("TPOS");
        }
        if (hay(d.recordingId)) {
            byte[] owner = "http://musicbrainz.org".getBytes(StandardCharsets.ISO_8859_1);
            byte[] id = d.recordingId.trim().getBytes(StandardCharsets.ISO_8859_1);
            byte[] datos = new byte[owner.length + 1 + id.length];
            System.arraycopy(owner, 0, datos, 0, owner.length);
            System.arraycopy(id, 0, datos, owner.length + 1, id.length);
            nuevos.add(marco("UFID", datos, version));
            reemplazar.add("UFID");
        }
        if (d.portada != null && d.portada.length > 0) {
            String mime = hay(d.portadaMime) ? d.portadaMime : "image/jpeg";
            byte[] m = mime.getBytes(StandardCharsets.ISO_8859_1);
            byte[] datos = new byte[1 + m.length + 1 + 1 + 1 + d.portada.length];
            int o = 0;
            datos[o++] = 0;
            System.arraycopy(m, 0, datos, o, m.length);
            o += m.length;
            datos[o++] = 0;
            datos[o++] = 3; // portada frontal
            datos[o++] = 0; // sin descripción
            System.arraycopy(d.portada, 0, datos, o, d.portada.length);
            nuevos.add(marco("APIC", datos, version));
            reemplazar.add("APIC");
        }

        // Marcos viejos que se conservan
        List<byte[]> partes = new ArrayList<>(nuevos);
        if (conservar) {
            int pos = 0;
            while (pos + 10 <= viejo.length) {
                if (viejo[pos] == 0) {
                    break; // relleno
                }
                if (!idValido(viejo, pos)) {
                    break;
                }
                String id = new String(viejo, pos, 4, StandardCharsets.ISO_8859_1);
                int sz = version == 4 ? sincro(viejo, pos + 4) : be32(viejo, pos + 4);
                if (sz < 0 || pos + 10L + sz > viejo.length) {
                    break;
                }
                int f1 = viejo[pos + 8] & 0xFF;
                int f2 = viejo[pos + 9] & 0xFF;
                boolean raro = version == 4 ? (f2 & 0x0F) != 0 : (f2 & 0xE0) != 0;
                if (!reemplazar.contains(id) && !raro && f1 >= 0) {
                    byte[] copia = new byte[10 + sz];
                    System.arraycopy(viejo, pos, copia, 0, 10 + sz);
                    partes.add(copia);
                }
                pos += 10 + sz;
            }
        }

        byte[] marcos = unir(partes);
        int relleno = 512;
        byte[] cabNueva = new byte[10];
        cabNueva[0] = 'I';
        cabNueva[1] = 'D';
        cabNueva[2] = '3';
        cabNueva[3] = (byte) version;
        cabNueva[4] = 0;
        cabNueva[5] = 0;
        ponerSincro(cabNueva, 6, marcos.length + relleno);

        File tmp = temporal(f);
        long esperado = cabNueva.length + marcos.length + relleno + (tam - inicioAudio);
        try (RandomAccessFile origen = new RandomAccessFile(f, "r");
             OutputStream out = new FileOutputStream(tmp)) {
            out.write(cabNueva);
            out.write(marcos);
            out.write(new byte[relleno]);
            copiar(origen, inicioAudio, tam, out);
        } catch (IOException | RuntimeException e) {
            tmp.delete();
            throw e;
        }
        if (tmp.length() != esperado) {
            tmp.delete();
            throw new IOException("El archivo nuevo quedó con un tamaño inesperado");
        }
        reemplazar(tmp, f, f.lastModified());
    }

    // =====================================================================
    //  M4A (MP4)
    // =====================================================================

    private static String tipo(byte[] b, int o) {
        return new String(b, o + 4, 4, StandardCharsets.ISO_8859_1);
    }

    private static byte[] atomo(String tipo4, byte[] contenido) {
        byte[] r = new byte[8 + contenido.length];
        ponerBe32(r, 0, r.length);
        byte[] t = tipo4.getBytes(StandardCharsets.ISO_8859_1);
        System.arraycopy(t, 0, r, 4, 4);
        System.arraycopy(contenido, 0, r, 8, contenido.length);
        return r;
    }

    private static byte[] datoMp4(int clase, byte[] valor) {
        byte[] c = new byte[8 + valor.length];
        ponerBe32(c, 0, clase);
        // 4 bytes de idioma en cero
        System.arraycopy(valor, 0, c, 8, valor.length);
        return atomo("data", c);
    }

    private static byte[] itemTexto(String tipo4, String valor) {
        return atomo(tipo4, datoMp4(1, valor.getBytes(StandardCharsets.UTF_8)));
    }

    private static byte[] itemLibre(String nombre, String valor) {
        byte[] mean = "com.apple.iTunes".getBytes(StandardCharsets.UTF_8);
        byte[] m = new byte[4 + mean.length];
        System.arraycopy(mean, 0, m, 4, mean.length);
        byte[] nom = nombre.getBytes(StandardCharsets.UTF_8);
        byte[] n = new byte[4 + nom.length];
        System.arraycopy(nom, 0, n, 4, nom.length);
        List<byte[]> p = new ArrayList<>();
        p.add(atomo("mean", m));
        p.add(atomo("name", n));
        p.add(datoMp4(1, valor.getBytes(StandardCharsets.UTF_8)));
        return atomo("----", unir(p));
    }

    private static List<int[]> hijos(byte[] b, int ini, int fin) throws IOException {
        List<int[]> r = new ArrayList<>();
        int pos = ini;
        while (pos + 8 <= fin) {
            long sz = be32(b, pos) & 0xFFFFFFFFL;
            if (sz == 0) {
                sz = fin - pos;
            }
            if (sz == 1 || sz < 8 || pos + sz > fin) {
                throw new IOException("Estructura MP4 no compatible");
            }
            r.add(new int[]{pos, (int) sz});
            pos += (int) sz;
        }
        return r;
    }

    private static String nombreLibre(byte[] b, int pos, int tam) throws IOException {
        for (int[] h : hijos(b, pos + 8, pos + tam)) {
            if (tipo(b, h[0]).equals("name") && h[1] >= 12) {
                return new String(b, h[0] + 12, h[1] - 12, StandardCharsets.UTF_8);
            }
        }
        return "";
    }

    private static byte[] reconstruirIlst(byte[] viejoMeta, int posIlst, int tamIlst, List<byte[]> items,
                                          Set<String> quitar, Set<String> quitarLibres) throws IOException {
        List<byte[]> partes = new ArrayList<>();
        if (viejoMeta != null && tamIlst > 0) {
            for (int[] h : hijos(viejoMeta, posIlst + 8, posIlst + tamIlst)) {
                String t = tipo(viejoMeta, h[0]);
                if (quitar.contains(t)) {
                    continue;
                }
                if (t.equals("----") && quitarLibres.contains(nombreLibre(viejoMeta, h[0], h[1]))) {
                    continue;
                }
                byte[] c = new byte[h[1]];
                System.arraycopy(viejoMeta, h[0], c, 0, h[1]);
                partes.add(c);
            }
        }
        partes.addAll(items);
        return atomo("ilst", unir(partes));
    }

    private static byte[] reconstruirMeta(byte[] udta, int[] metaViejo, List<byte[]> items,
                                          Set<String> quitar, Set<String> quitarLibres) throws IOException {
        List<byte[]> partes = new ArrayList<>();
        partes.add(new byte[4]); // versión y banderas
        boolean hayHdlr = false;
        if (metaViejo != null) {
            int ini = metaViejo[0];
            if (be32(udta, ini + 8) != 0) {
                throw new IOException("Estructura MP4 no compatible (meta)");
            }
            byte[] meta = new byte[metaViejo[1]];
            System.arraycopy(udta, ini, meta, 0, metaViejo[1]);
            int posIlst = -1, tamIlst = 0;
            List<byte[]> otros = new ArrayList<>();
            for (int[] h : hijos(meta, 12, meta.length)) {
                String t = tipo(meta, h[0]);
                if (t.equals("ilst")) {
                    posIlst = h[0];
                    tamIlst = h[1];
                } else if (t.equals("free") || t.equals("skip")) {
                    // se descarta el relleno
                } else {
                    if (t.equals("hdlr")) {
                        hayHdlr = true;
                    }
                    byte[] c = new byte[h[1]];
                    System.arraycopy(meta, h[0], c, 0, h[1]);
                    otros.add(c);
                }
            }
            // hdlr primero, luego ilst, luego lo demás
            for (byte[] o : new ArrayList<>(otros)) {
                if (tipo(o, 0).equals("hdlr")) {
                    partes.add(o);
                    otros.remove(o);
                }
            }
            if (!hayHdlr) {
                partes.add(hdlrNuevo());
            }
            partes.add(reconstruirIlst(meta, posIlst, tamIlst, items, quitar, quitarLibres));
            partes.addAll(otros);
        } else {
            partes.add(hdlrNuevo());
            partes.add(reconstruirIlst(null, -1, 0, items, quitar, quitarLibres));
        }
        return atomo("meta", unir(partes));
    }

    private static byte[] hdlrNuevo() {
        byte[] c = new byte[4 + 4 + 4 + 12 + 1];
        byte[] mdir = "mdir".getBytes(StandardCharsets.ISO_8859_1);
        byte[] appl = "appl".getBytes(StandardCharsets.ISO_8859_1);
        System.arraycopy(mdir, 0, c, 8, 4);
        System.arraycopy(appl, 0, c, 12, 4);
        return atomo("hdlr", c);
    }

    private static byte[] reconstruirUdta(byte[] moov, int[] udtaViejo, List<byte[]> items,
                                          Set<String> quitar, Set<String> quitarLibres) throws IOException {
        if (udtaViejo == null) {
            return atomo("udta", reconstruirMeta(new byte[0], null, items, quitar, quitarLibres));
        }
        byte[] udta = new byte[udtaViejo[1]];
        System.arraycopy(moov, udtaViejo[0], udta, 0, udtaViejo[1]);
        List<byte[]> partes = new ArrayList<>();
        boolean metaHecho = false;
        for (int[] h : hijos(udta, 8, udta.length)) {
            String t = tipo(udta, h[0]);
            if (t.equals("meta") && !metaHecho) {
                partes.add(reconstruirMeta(udta, h, items, quitar, quitarLibres));
                metaHecho = true;
            } else {
                byte[] c = new byte[h[1]];
                System.arraycopy(udta, h[0], c, 0, h[1]);
                partes.add(c);
            }
        }
        if (!metaHecho) {
            partes.add(reconstruirMeta(udta, null, items, quitar, quitarLibres));
        }
        return atomo("udta", unir(partes));
    }

    private static void ajustarOffsets(byte[] b, int ini, int fin, long finViejo, long delta)
            throws IOException {
        for (int[] h : hijos(b, ini, fin)) {
            String t = tipo(b, h[0]);
            if (t.equals("trak") || t.equals("mdia") || t.equals("minf") || t.equals("stbl")) {
                ajustarOffsets(b, h[0] + 8, h[0] + h[1], finViejo, delta);
            } else if (t.equals("stco")) {
                int n = be32(b, h[0] + 12);
                int o = h[0] + 16;
                for (int i = 0; i < n; i++, o += 4) {
                    long v = be32(b, o) & 0xFFFFFFFFL;
                    if (v >= finViejo) {
                        v += delta;
                        if (v < 0 || v > 0xFFFFFFFFL) {
                            throw new IOException("Desplazamiento fuera de rango");
                        }
                        ponerBe32(b, o, (int) v);
                    }
                }
            } else if (t.equals("co64")) {
                int n = be32(b, h[0] + 12);
                int o = h[0] + 16;
                for (int i = 0; i < n; i++, o += 8) {
                    long v = 0;
                    for (int k = 0; k < 8; k++) {
                        v = (v << 8) | (b[o + k] & 0xFF);
                    }
                    if (v >= finViejo) {
                        v += delta;
                        for (int k = 7; k >= 0; k--) {
                            b[o + k] = (byte) v;
                            v >>= 8;
                        }
                    }
                }
            }
        }
    }

    private static void escribirMp4(File f, Datos d) throws IOException {
        long tam = f.length();
        long moovPos = -1, moovLen = 0;
        try (RandomAccessFile raf = new RandomAccessFile(f, "r")) {
            long pos = 0;
            while (pos + 8 <= tam) {
                raf.seek(pos);
                long len = raf.readInt() & 0xFFFFFFFFL;
                byte[] t = new byte[4];
                raf.readFully(t);
                long cab = 8;
                if (len == 1) {
                    len = raf.readLong();
                    cab = 16;
                } else if (len == 0) {
                    len = tam - pos;
                }
                if (len < cab || pos + len > tam) {
                    throw new IOException("Estructura MP4 inválida");
                }
                String ty = new String(t, StandardCharsets.ISO_8859_1);
                if (ty.equals("moov")) {
                    if (cab != 8) {
                        throw new IOException("Estructura MP4 no compatible");
                    }
                    moovPos = pos;
                    moovLen = len;
                } else if (ty.equals("moof")) {
                    throw new IOException("MP4 fragmentado no compatible");
                }
                pos += len;
            }
            if (moovPos < 0 || moovLen > 64L * 1024 * 1024) {
                throw new IOException("No encontré la información del audio (moov)");
            }
            byte[] moov = new byte[(int) moovLen];
            raf.seek(moovPos);
            raf.readFully(moov);

            // Elementos nuevos
            List<byte[]> items = new ArrayList<>();
            Set<String> quitar = new HashSet<>();
            Set<String> quitarLibres = new HashSet<>();
            if (hay(d.titulo)) {
                items.add(itemTexto("©nam", d.titulo));
                quitar.add("©nam");
            }
            if (hay(d.artista)) {
                items.add(itemTexto("©ART", d.artista));
                quitar.add("©ART");
            }
            if (hay(d.album)) {
                items.add(itemTexto("©alb", d.album));
                quitar.add("©alb");
            }
            if (hay(d.artistaAlbum)) {
                items.add(itemTexto("aART", d.artistaAlbum));
                quitar.add("aART");
            }
            if (hay(d.anio)) {
                items.add(itemTexto("©day", d.anio.trim()));
                quitar.add("©day");
            }
            if (d.pista > 0) {
                byte[] v = new byte[8];
                v[2] = (byte) (d.pista >> 8);
                v[3] = (byte) d.pista;
                v[4] = (byte) (d.totalPistas >> 8);
                v[5] = (byte) d.totalPistas;
                items.add(atomo("trkn", datoMp4(0, v)));
                quitar.add("trkn");
            }
            if (d.disco > 0) {
                byte[] v = new byte[6];
                v[2] = (byte) (d.disco >> 8);
                v[3] = (byte) d.disco;
                v[4] = (byte) (d.totalDiscos >> 8);
                v[5] = (byte) d.totalDiscos;
                items.add(atomo("disk", datoMp4(0, v)));
                quitar.add("disk");
            }
            if (d.portada != null && d.portada.length > 0) {
                boolean png = hay(d.portadaMime) && d.portadaMime.toLowerCase(Locale.ROOT).contains("png");
                items.add(atomo("covr", datoMp4(png ? 14 : 13, d.portada)));
                quitar.add("covr");
            }
            if (hay(d.recordingId)) {
                items.add(itemLibre("MusicBrainz Track Id", d.recordingId.trim()));
                quitarLibres.add("MusicBrainz Track Id");
            }
            if (hay(d.releaseId)) {
                items.add(itemLibre("MusicBrainz Album Id", d.releaseId.trim()));
                quitarLibres.add("MusicBrainz Album Id");
            }

            // Nuevo moov
            List<byte[]> partes = new ArrayList<>();
            int[] udtaViejo = null;
            for (int[] h : hijos(moov, 8, moov.length)) {
                if (tipo(moov, h[0]).equals("udta") && udtaViejo == null) {
                    udtaViejo = h;
                }
            }
            boolean udtaHecho = false;
            for (int[] h : hijos(moov, 8, moov.length)) {
                if (udtaViejo != null && h[0] == udtaViejo[0]) {
                    partes.add(reconstruirUdta(moov, udtaViejo, items, quitar, quitarLibres));
                    udtaHecho = true;
                } else {
                    byte[] c = new byte[h[1]];
                    System.arraycopy(moov, h[0], c, 0, h[1]);
                    partes.add(c);
                }
            }
            if (!udtaHecho) {
                partes.add(reconstruirUdta(moov, null, items, quitar, quitarLibres));
            }
            byte[] nuevo = atomo("moov", unir(partes));

            long delta = nuevo.length - moovLen;
            if (delta != 0) {
                ajustarOffsets(nuevo, 8, nuevo.length, moovPos + moovLen, delta);
            }

            File tmp = temporal(f);
            try (OutputStream out = new FileOutputStream(tmp)) {
                copiar(raf, 0, moovPos, out);
                out.write(nuevo);
                copiar(raf, moovPos + moovLen, tam, out);
            } catch (IOException | RuntimeException e) {
                tmp.delete();
                throw e;
            }
            if (tmp.length() != tam + delta) {
                tmp.delete();
                throw new IOException("El archivo nuevo quedó con un tamaño inesperado");
            }
            raf.close();
            reemplazar(tmp, f, f.lastModified());
        }
    }
}
