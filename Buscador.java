package com.samuel.reconocedor;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.file.Files;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;

/** Reconoce una canción con AcoustID, completa sus datos con MusicBrainz y baja la portada. */
public class Buscador {

    // ------------------------------------------------------------------ red

    public static class ErrorHttp extends Exception {
        public final int codigo;
        public final String cuerpo;

        public ErrorHttp(int codigo, String cuerpo) {
            super("HTTP " + codigo);
            this.codigo = codigo;
            this.cuerpo = cuerpo == null ? "" : cuerpo;
        }
    }

    public interface Red {
        /** Devuelve el texto de la respuesta; lanza ErrorHttp si el código es 400 o mayor. */
        String texto(String url, String metodo, String cuerpo) throws Exception;

        /** Devuelve los bytes, o null si no existe (404). */
        byte[] binario(String url) throws Exception;
    }

    public static class RedHttp implements Red {
        private static final String UA = "ReconocedorMusica/2.0 (app personal para Android)";

        private HttpURLConnection abrir(String direccion) throws IOException {
            HttpURLConnection c = (HttpURLConnection) new URL(direccion).openConnection();
            c.setConnectTimeout(20000);
            c.setReadTimeout(40000);
            c.setRequestProperty("User-Agent", UA);
            c.setRequestProperty("Accept", "application/json");
            return c;
        }

        private static byte[] leer(InputStream is) throws IOException {
            ByteArrayOutputStream bos = new ByteArrayOutputStream();
            if (is != null) {
                byte[] buf = new byte[16384];
                int n;
                while ((n = is.read(buf)) != -1) {
                    bos.write(buf, 0, n);
                }
                is.close();
            }
            return bos.toByteArray();
        }

        @Override
        public String texto(String url, String metodo, String cuerpo) throws Exception {
            HttpURLConnection c = null;
            try {
                c = abrir(url);
                if ("POST".equals(metodo)) {
                    c.setRequestMethod("POST");
                    c.setDoOutput(true);
                    c.setRequestProperty("Content-Type", "application/x-www-form-urlencoded");
                    try (OutputStream os = c.getOutputStream()) {
                        os.write(cuerpo.getBytes("UTF-8"));
                    }
                }
                int codigo = c.getResponseCode();
                byte[] b = leer(codigo >= 400 ? c.getErrorStream() : c.getInputStream());
                String t = new String(b, "UTF-8");
                if (codigo >= 400) {
                    throw new ErrorHttp(codigo, t);
                }
                return t;
            } catch (IOException e) {
                throw new Organizador.ErrorTemporal("Sin conexión: " + e.getMessage());
            } finally {
                if (c != null) {
                    c.disconnect();
                }
            }
        }

        @Override
        public byte[] binario(String url) throws Exception {
            HttpURLConnection c = null;
            try {
                c = abrir(url);
                int codigo = c.getResponseCode();
                if (codigo == 404) {
                    return null;
                }
                byte[] b = leer(codigo >= 400 ? c.getErrorStream() : c.getInputStream());
                if (codigo >= 400) {
                    throw new ErrorHttp(codigo, "");
                }
                return b;
            } catch (IOException e) {
                throw new Organizador.ErrorTemporal("Sin conexión: " + e.getMessage());
            } finally {
                if (c != null) {
                    c.disconnect();
                }
            }
        }
    }

    // ------------------------------------------------------------------ datos

    private static class InfoRelease {
        String titulo;
        String artista;
        final Map<String, int[]> pistas = new HashMap<>(); // idGrabacion -> {disco, posicion, totalPistasDelDisco}
        int discos;
    }

    private final String clave;
    private final String usuario;
    private final double puntajeMinimo;
    private final File cache;
    private final Red red;
    private long ultimaMb = 0;

    /** Pausas en milisegundos; se pueden bajar en las pruebas. */
    public long pausaMb = 1100;
    public long pausaReintento = 3000;

    private final Map<String, InfoRelease> releases = new LinkedHashMap<String, InfoRelease>(64, 0.75f, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<String, InfoRelease> e) {
            return size() > 200;
        }
    };

    public Buscador(String clave, String usuario, double puntajeMinimo, File cache, Red red) {
        this.clave = clave;
        this.usuario = usuario;
        this.puntajeMinimo = puntajeMinimo;
        this.cache = cache;
        this.red = red;
    }

    // ------------------------------------------------------------- utilidades

    private static String enc(String s) throws Exception {
        return URLEncoder.encode(s, "UTF-8");
    }

    private static String s(JSONObject o, String k) {
        if (o == null || o.isNull(k)) {
            return null;
        }
        return o.optString(k, null);
    }

    private static boolean hay(String s) {
        return s != null && !s.trim().isEmpty();
    }

    /** Une los nombres de un "artist-credit" respetando las frases de unión ("feat.", "&"...). */
    static String unirArtistas(JSONArray a) {
        if (a == null) {
            return "";
        }
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < a.length(); i++) {
            JSONObject o = a.optJSONObject(i);
            if (o == null) {
                continue;
            }
            String nombre = s(o, "name");
            if (!hay(nombre)) {
                nombre = s(o.optJSONObject("artist"), "name");
            }
            if (!hay(nombre)) {
                continue;
            }
            sb.append(nombre);
            String jp = s(o, "joinphrase");
            if (jp != null) {
                sb.append(jp);
            } else if (i < a.length() - 1) {
                sb.append(", ");
            }
        }
        return sb.toString().trim();
    }

    static String primerArtista(JSONArray a) {
        if (a == null) {
            return "";
        }
        for (int i = 0; i < a.length(); i++) {
            JSONObject o = a.optJSONObject(i);
            if (o == null) {
                continue;
            }
            String nombre = s(o, "name");
            if (!hay(nombre)) {
                nombre = s(o.optJSONObject("artist"), "name");
            }
            if (hay(nombre)) {
                return nombre.trim();
            }
        }
        return "";
    }

    /** "2006", "2006-05" o "2006-05-12" → texto comparable ("2006-05-12"); sin fecha → muy lejano. */
    static String fechaComparable(String f) {
        if (!hay(f)) {
            return "9999-99-99";
        }
        String[] p = f.trim().split("-");
        String y = p[0].length() == 4 ? p[0] : "9999";
        String m = p.length > 1 && p[1].length() == 2 ? p[1] : "00";
        String d = p.length > 2 && p[2].length() == 2 ? p[2] : "00";
        return y + "-" + m + "-" + d;
    }

    /** Menor número = más probable que sea el álbum original. */
    static int rango(JSONObject releaseGroup) {
        String tipo = s(releaseGroup, "primary-type");
        JSONArray sec = releaseGroup == null ? null : releaseGroup.optJSONArray("secondary-types");
        boolean limpio = sec == null || sec.length() == 0;
        if ("Album".equals(tipo)) {
            return limpio ? 0 : 4;
        }
        if ("EP".equals(tipo)) {
            return limpio ? 1 : 4;
        }
        if ("Single".equals(tipo)) {
            return limpio ? 2 : 4;
        }
        return limpio ? 3 : 5;
    }

    // ------------------------------------------------------------- MusicBrainz

    private String mb(String url) throws Exception {
        for (int intento = 0; ; intento++) {
            long espera = pausaMb - (System.currentTimeMillis() - ultimaMb);
            if (espera > 0) {
                Thread.sleep(espera);
            }
            ultimaMb = System.currentTimeMillis();
            try {
                return red.texto(url, "GET", null);
            } catch (ErrorHttp e) {
                if (e.codigo == 404 || e.codigo == 400) {
                    return null; // MusicBrainz no tiene ese dato
                }
                boolean ocupado = e.codigo == 503 || e.codigo == 429 || e.codigo >= 500;
                if (!ocupado) {
                    throw new Organizador.ErrorTemporal("MusicBrainz respondió " + e.codigo);
                }
                if (intento >= 2) {
                    throw new Organizador.ErrorTemporal("MusicBrainz está ocupado (" + e.codigo + ")");
                }
                Thread.sleep(pausaReintento * (intento + 1));
            }
        }
    }

    private JSONObject elegirRelease(String recordingId) throws Exception {
        String base = "https://musicbrainz.org/ws/2/release?recording=" + enc(recordingId)
                + "&inc=release-groups+artist-credits&limit=100&fmt=json";
        JSONObject r = null;
        for (String filtro : new String[]{"&status=official", ""}) {
            String texto = mb(base + filtro);
            if (texto == null) {
                continue;
            }
            JSONArray lista = new JSONObject(texto).optJSONArray("releases");
            if (lista == null || lista.length() == 0) {
                continue;
            }
            int mejorRango = 99;
            String mejorFecha = "9999-99-99";
            for (int i = 0; i < lista.length(); i++) {
                JSONObject rel = lista.optJSONObject(i);
                if (rel == null || !hay(s(rel, "id"))) {
                    continue;
                }
                int rg = rango(rel.optJSONObject("release-group"));
                String f = fechaComparable(s(rel, "date"));
                if (r == null || rg < mejorRango || (rg == mejorRango && f.compareTo(mejorFecha) < 0)) {
                    r = rel;
                    mejorRango = rg;
                    mejorFecha = f;
                }
            }
            if (r != null) {
                return r;
            }
        }
        return null;
    }

    private InfoRelease detalleRelease(String releaseId) throws Exception {
        InfoRelease ir = releases.get(releaseId);
        if (ir != null) {
            return ir;
        }
        String texto = mb("https://musicbrainz.org/ws/2/release/" + enc(releaseId)
                + "?inc=recordings+artist-credits&fmt=json");
        if (texto == null) {
            return new InfoRelease(); // sin datos del álbum; no se guarda para poder reintentar
        }
        JSONObject j = new JSONObject(texto);
        ir = new InfoRelease();
        ir.titulo = s(j, "title");
        ir.artista = unirArtistas(j.optJSONArray("artist-credit"));
        JSONArray media = j.optJSONArray("media");
        if (media != null) {
            ir.discos = media.length();
            for (int m = 0; m < media.length(); m++) {
                JSONObject medio = media.optJSONObject(m);
                if (medio == null) {
                    continue;
                }
                int disco = medio.optInt("position", m + 1);
                JSONArray pistas = medio.optJSONArray("tracks");
                int total = medio.optInt("track-count", pistas == null ? 0 : pistas.length());
                if (pistas == null) {
                    continue;
                }
                for (int k = 0; k < pistas.length(); k++) {
                    JSONObject p = pistas.optJSONObject(k);
                    String rid = s(p == null ? null : p.optJSONObject("recording"), "id");
                    if (rid != null && !ir.pistas.containsKey(rid)) {
                        ir.pistas.put(rid, new int[]{disco, p.optInt("position", k + 1), total});
                    }
                }
            }
        }
        releases.put(releaseId, ir);
        return ir;
    }

    // ------------------------------------------------------------------ portada

    private byte[] portadaDe(String releaseId, String grupoId) throws Exception {
        if (cache != null) {
            cache.mkdirs();
        }
        String clave = hay(releaseId) ? releaseId : grupoId;
        if (!hay(clave)) {
            return null;
        }
        File arch = cache == null ? null : new File(cache, clave + ".img");
        File nada = cache == null ? null : new File(cache, clave + ".none");
        if (arch != null && arch.isFile() && arch.length() > 0) {
            return Files.readAllBytes(arch.toPath());
        }
        if (nada != null && nada.exists()) {
            return null;
        }
        byte[] img = null;
        try {
            if (hay(releaseId)) {
                img = red.binario("https://coverartarchive.org/release/" + releaseId + "/front-500");
            }
            if (img == null && hay(grupoId)) {
                img = red.binario("https://coverartarchive.org/release-group/" + grupoId + "/front-500");
            }
        } catch (ErrorHttp e) {
            if (e.codigo >= 500 || e.codigo == 429) {
                throw new Organizador.ErrorTemporal("El servicio de portadas está ocupado (" + e.codigo + ")");
            }
            return null; // otro error: se sigue sin portada y sin marcar para no repetirlo mal
        }
        if (img != null && img.length > 0) {
            if (arch != null) {
                try (OutputStream os = new FileOutputStream(arch)) {
                    os.write(img);
                }
            }
            return img;
        }
        if (nada != null) {
            try {
                nada.createNewFile();
            } catch (IOException ignorada) {
            }
        }
        return null;
    }

    static String tipoImagen(byte[] b) {
        if (b != null && b.length > 4 && (b[0] & 0xFF) == 0x89 && b[1] == 'P' && b[2] == 'N' && b[3] == 'G') {
            return "image/png";
        }
        return "image/jpeg";
    }

    // ------------------------------------------------------------------ AcoustID

    private JSONObject acoustid(int duracion, String huella) throws Exception {
        StringBuilder cuerpo = new StringBuilder();
        cuerpo.append("format=json");
        cuerpo.append("&client=").append(enc(clave));
        if (hay(usuario)) {
            cuerpo.append("&user=").append(enc(usuario));
        }
        cuerpo.append("&duration=").append(duracion);
        cuerpo.append("&meta=").append(enc("recordings sources"));
        cuerpo.append("&fingerprint=").append(enc(huella));

        String texto;
        try {
            texto = red.texto("https://api.acoustid.org/v2/lookup", "POST", cuerpo.toString());
        } catch (ErrorHttp e) {
            Exception ex = interpretarErrorAcoustid(e.codigo, e.cuerpo);
            if (ex != null) {
                throw ex;
            }
            return null; // error propio de este archivo
        }
        JSONObject j = new JSONObject(texto);
        if (!"ok".equals(s(j, "status"))) {
            Exception ex = interpretarErrorAcoustid(0, texto);
            if (ex != null) {
                throw ex;
            }
            return null;
        }
        return j;
    }

    private static Exception interpretarErrorAcoustid(int codigoHttp, String cuerpo) {
        int codigo = 0;
        try {
            JSONObject er = new JSONObject(cuerpo).optJSONObject("error");
            if (er != null) {
                codigo = er.optInt("code", 0);
            }
        } catch (Exception ignorada) {
        }
        if (codigo == 4) {
            return new Organizador.ErrorFatal("AcoustID dice que la clave de aplicación no es válida. "
                    + "Cópiala de acoustid.org/my-applications y pégala de nuevo.");
        }
        if (codigo == 6) {
            return new Organizador.ErrorFatal("AcoustID dice que la clave de usuario no es válida.");
        }
        if (codigo == 21) {
            return new Organizador.ErrorFatal("AcoustID ya exige la clave de usuario. "
                    + "Pégala en el segundo campo (sale en tu cuenta de acoustid.org).");
        }
        if (codigo == 5 || codigo == 13 || codigo == 14 || codigo == 16 || codigoHttp == 429 || codigoHttp >= 500) {
            return new Organizador.ErrorTemporal("AcoustID está ocupado o limitó las consultas (" + codigoHttp + ")");
        }
        return null; // error propio de este archivo: se trata como "sin coincidencia"
    }

    // ------------------------------------------------------------------ principal

    /** Devuelve los datos de la canción, o null si no se reconoce. */
    public Etiquetas.Datos buscar(int duracion, String huella) throws Exception {
        JSONObject j;
        try {
            j = acoustid(duracion, huella);
        } catch (Organizador.ErrorFatal | Organizador.ErrorTemporal e) {
            throw e;
        } catch (Exception e) {
            return null;
        }
        if (j == null) {
            return null;
        }

        // Mejor resultado con grabaciones
        JSONArray resultados = j.optJSONArray("results");
        if (resultados == null) {
            return null;
        }
        JSONObject mejor = null;
        double mejorPuntaje = -1;
        for (int i = 0; i < resultados.length(); i++) {
            JSONObject r = resultados.optJSONObject(i);
            if (r == null) {
                continue;
            }
            JSONArray recs = r.optJSONArray("recordings");
            double p = r.optDouble("score", 0);
            if (recs != null && recs.length() > 0 && p > mejorPuntaje) {
                mejor = r;
                mejorPuntaje = p;
            }
        }
        if (mejor == null || mejorPuntaje < puntajeMinimo) {
            return null;
        }

        // Grabación más respaldada
        JSONArray recs = mejor.getJSONArray("recordings");
        JSONObject rec = null;
        int maxFuentes = -1;
        for (int i = 0; i < recs.length(); i++) {
            JSONObject o = recs.optJSONObject(i);
            if (o == null || !hay(s(o, "id")) || !hay(s(o, "title"))) {
                continue;
            }
            int f = o.optInt("sources", 0);
            if (f > maxFuentes) {
                maxFuentes = f;
                rec = o;
            }
        }
        if (rec == null) {
            return null;
        }

        Etiquetas.Datos d = new Etiquetas.Datos();
        d.puntaje = mejorPuntaje;
        d.recordingId = s(rec, "id");
        d.titulo = s(rec, "title").trim();
        JSONArray artistas = rec.optJSONArray("artists");
        d.artista = unirArtistas(artistas);
        d.artistaPrincipal = primerArtista(artistas);
        if (!hay(d.artista) || !hay(d.artistaPrincipal)) {
            return null;
        }

        // Álbum original
        JSONObject rel = elegirRelease(d.recordingId);
        String releaseId = null;
        String grupoId = null;
        if (rel != null) {
            releaseId = s(rel, "id");
            d.releaseId = releaseId;
            d.album = s(rel, "title");
            String fecha = s(rel, "date");
            JSONObject rg = rel.optJSONObject("release-group");
            grupoId = s(rg, "id");
            if (!hay(fecha) && rg != null) {
                fecha = s(rg, "first-release-date");
            }
            if (hay(fecha) && fecha.length() >= 4) {
                d.anio = fecha.substring(0, 4);
            }
            d.artistaAlbum = unirArtistas(rel.optJSONArray("artist-credit"));

            InfoRelease ir = detalleRelease(releaseId);
            if (hay(ir.titulo)) {
                d.album = ir.titulo;
            }
            if (!hay(d.artistaAlbum)) {
                d.artistaAlbum = ir.artista;
            }
            int[] pos = ir.pistas.get(d.recordingId);
            if (pos != null) {
                d.disco = pos[0];
                d.pista = pos[1];
                d.totalPistas = pos[2];
                d.totalDiscos = ir.discos;
            }
        }

        byte[] img = portadaDe(releaseId, grupoId);
        if (img != null) {
            d.portada = img;
            d.portadaMime = tipoImagen(img);
        }
        return d;
    }
}
