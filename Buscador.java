package com.samuel.reconocedor;

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;

/** Consulta AcoustID, MusicBrainz y Cover Art Archive. */
public class Buscador {

    interface Progreso {
        void paso(String mensaje);
    }

    static class Coincidencia {
        double puntaje;
        String recordingId;
        String titulo;
        String artista;
        String albumTitulo;
        String albumArtista;
        String anio;
        String tipoAlbum;
        String releaseId;
        String releaseGroupId;
        int pista;
        int totalPistas;
        int disco;
        byte[] portadaBytes;
        Bitmap portada;
    }

    private static final String UA = "ReconocedorMusica/0.1 (app personal de Android)";

    // ---------------------------------------------------------------- red

    private static byte[] pedir(String direccion, String metodo, String cuerpo) throws Exception {
        HttpURLConnection c = (HttpURLConnection) new URL(direccion).openConnection();
        try {
            c.setConnectTimeout(20000);
            c.setReadTimeout(40000);
            c.setRequestProperty("User-Agent", UA);
            c.setRequestProperty("Accept", "application/json");
            if ("POST".equals(metodo)) {
                c.setRequestMethod("POST");
                c.setDoOutput(true);
                c.setRequestProperty("Content-Type", "application/x-www-form-urlencoded");
                byte[] b = cuerpo.getBytes("UTF-8");
                try (OutputStream os = c.getOutputStream()) {
                    os.write(b);
                }
            }
            int codigo = c.getResponseCode();
            InputStream is = codigo >= 400 ? c.getErrorStream() : c.getInputStream();
            ByteArrayOutputStream bos = new ByteArrayOutputStream();
            if (is != null) {
                byte[] buf = new byte[16384];
                int n;
                while ((n = is.read(buf)) != -1) {
                    bos.write(buf, 0, n);
                }
                is.close();
            }
            if (codigo >= 400) {
                String t = new String(bos.toByteArray(), "UTF-8");
                if (t.length() > 300) {
                    t = t.substring(0, 300);
                }
                throw new Exception("Error " + codigo + " al consultar el servicio: " + t);
            }
            return bos.toByteArray();
        } finally {
            c.disconnect();
        }
    }

    private static String texto(String direccion, String metodo, String cuerpo) throws Exception {
        return new String(pedir(direccion, metodo, cuerpo), "UTF-8");
    }

    private static String enc(String s) throws Exception {
        return URLEncoder.encode(s, "UTF-8");
    }

    // ---------------------------------------------------------- utilidades

    private static String unirArtistas(JSONArray a) {
        if (a == null) {
            return "";
        }
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < a.length(); i++) {
            JSONObject o = a.optJSONObject(i);
            if (o == null) {
                continue;
            }
            String nombre = o.optString("name", "");
            if (nombre.isEmpty() && o.optJSONObject("artist") != null) {
                nombre = o.optJSONObject("artist").optString("name", "");
            }
            sb.append(nombre);
            String jp = o.optString("joinphrase", null);
            if (jp != null) {
                sb.append(jp);
            } else if (i < a.length() - 1) {
                sb.append(", ");
            }
        }
        return sb.toString();
    }

    private static long fecha(JSONObject r) {
        JSONObject d = r.optJSONObject("date");
        if (d == null) {
            return 99999999L;
        }
        return d.optInt("year", 9999) * 10000L + d.optInt("month", 0) * 100L + d.optInt("day", 0);
    }

    /** Menor número = más "original": álbum puro, luego EP, luego sencillo. */
    private static int rango(JSONObject g) {
        String tipo = g.optString("type", "");
        JSONArray sec = g.optJSONArray("secondarytypes");
        boolean sinSec = sec == null || sec.length() == 0;
        if (tipo.equals("Album")) return sinSec ? 0 : 4;
        if (tipo.equals("EP")) return sinSec ? 1 : 4;
        if (tipo.equals("Single")) return sinSec ? 2 : 4;
        return sinSec ? 3 : 5;
    }

    private static void esperar() {
        try {
            Thread.sleep(1200); // MusicBrainz pide como máximo 1 consulta por segundo
        } catch (InterruptedException ignorada) {
        }
    }

    // ------------------------------------------------------------ búsqueda

    static Coincidencia buscar(String clave, String usuario, int duracion, String huella,
                               Progreso p) throws Exception {
        p.paso("2/4 Buscando la canción en AcoustID…");
        StringBuilder cuerpo = new StringBuilder();
        cuerpo.append("format=json");
        cuerpo.append("&client=").append(enc(clave));
        if (usuario != null && !usuario.isEmpty()) {
            cuerpo.append("&user=").append(enc(usuario));
        }
        cuerpo.append("&duration=").append(duracion);
        cuerpo.append("&meta=").append(enc("recordings releasegroups releases sources"));
        cuerpo.append("&fingerprint=").append(enc(huella));

        JSONObject j = new JSONObject(
                texto("https://api.acoustid.org/v2/lookup", "POST", cuerpo.toString()));
        if (!"ok".equals(j.optString("status"))) {
            JSONObject er = j.optJSONObject("error");
            throw new Exception("AcoustID respondió con error: "
                    + (er != null ? er.optString("message") : "desconocido"));
        }

        JSONArray resultados = j.optJSONArray("results");
        if (resultados == null || resultados.length() == 0) {
            return null;
        }

        // Mejor resultado que tenga grabaciones asociadas
        JSONObject mejor = null;
        double mejorPuntaje = -1;
        for (int i = 0; i < resultados.length(); i++) {
            JSONObject r = resultados.optJSONObject(i);
            if (r == null) continue;
            JSONArray recs = r.optJSONArray("recordings");
            double s = r.optDouble("score", 0);
            if (recs != null && recs.length() > 0 && s > mejorPuntaje) {
                mejor = r;
                mejorPuntaje = s;
            }
        }
        if (mejor == null) {
            return null;
        }

        // Grabación más respaldada por la comunidad
        JSONArray recs = mejor.getJSONArray("recordings");
        JSONObject rec = null;
        int maxFuentes = -1;
        for (int i = 0; i < recs.length(); i++) {
            JSONObject o = recs.optJSONObject(i);
            if (o == null) continue;
            int f = o.optInt("sources", 0);
            if (f > maxFuentes) {
                maxFuentes = f;
                rec = o;
            }
        }
        if (rec == null) {
            return null;
        }

        Coincidencia c = new Coincidencia();
        c.puntaje = mejorPuntaje;
        c.recordingId = rec.optString("id", "");
        c.titulo = rec.optString("title", "");
        c.artista = unirArtistas(rec.optJSONArray("artists"));

        // Álbum "original": álbum oficial sin etiquetas raras, el de fecha más antigua
        JSONArray grupos = rec.optJSONArray("releasegroups");
        JSONObject gMejor = null;
        JSONObject relMejor = null;
        int rangoMejor = 99;
        long fechaMejor = Long.MAX_VALUE;
        if (grupos != null) {
            for (int i = 0; i < grupos.length(); i++) {
                JSONObject g = grupos.optJSONObject(i);
                if (g == null) continue;
                int rg = rango(g);
                JSONObject relG = null;
                long fechaG = Long.MAX_VALUE;
                JSONArray rels = g.optJSONArray("releases");
                if (rels != null) {
                    for (int k = 0; k < rels.length(); k++) {
                        JSONObject r = rels.optJSONObject(k);
                        if (r == null) continue;
                        long f = fecha(r);
                        if (relG == null || f < fechaG) {
                            relG = r;
                            fechaG = f;
                        }
                    }
                }
                if (rg < rangoMejor || (rg == rangoMejor && fechaG < fechaMejor)) {
                    gMejor = g;
                    relMejor = relG;
                    rangoMejor = rg;
                    fechaMejor = fechaG;
                }
            }
        }

        if (gMejor != null) {
            c.releaseGroupId = gMejor.optString("id", null);
            c.albumTitulo = gMejor.optString("title", "");
            c.tipoAlbum = gMejor.optString("type", "");
        }
        if (relMejor != null) {
            c.releaseId = relMejor.optString("id", null);
            JSONObject d = relMejor.optJSONObject("date");
            if (d != null && d.optInt("year", 0) > 0) {
                c.anio = String.valueOf(d.optInt("year"));
            }
            String t = relMejor.optString("title", "");
            if (!t.isEmpty()) {
                c.albumTitulo = t;
            }
        }

        // Detalles del álbum en MusicBrainz (número de pista, artista del álbum, fecha)
        if (c.releaseId != null) {
            p.paso("3/4 Pidiendo los datos del álbum a MusicBrainz…");
            try {
                esperar();
                JSONObject rj = new JSONObject(texto("https://musicbrainz.org/ws/2/release/"
                        + c.releaseId + "?inc=artist-credits+recordings&fmt=json", "GET", null));
                String t = rj.optString("title", "");
                if (!t.isEmpty()) {
                    c.albumTitulo = t;
                }
                String fechaAlbum = rj.optString("date", "");
                if (fechaAlbum.length() >= 4) {
                    c.anio = fechaAlbum.substring(0, 4);
                }
                c.albumArtista = unirArtistas(rj.optJSONArray("artist-credit"));
                JSONArray media = rj.optJSONArray("media");
                if (media != null) {
                    buscarPista:
                    for (int m = 0; m < media.length(); m++) {
                        JSONObject medio = media.optJSONObject(m);
                        if (medio == null) continue;
                        JSONArray pistas = medio.optJSONArray("tracks");
                        if (pistas == null) continue;
                        for (int k = 0; k < pistas.length(); k++) {
                            JSONObject pt = pistas.optJSONObject(k);
                            if (pt == null) continue;
                            JSONObject gr = pt.optJSONObject("recording");
                            if (gr != null && c.recordingId.equals(gr.optString("id"))) {
                                c.pista = pt.optInt("position", 0);
                                c.totalPistas = medio.optInt("track-count", pistas.length());
                                c.disco = medio.optInt("position", 1);
                                break buscarPista;
                            }
                        }
                    }
                }
            } catch (Exception e) {
                // seguimos con los datos que ya tenemos de AcoustID
            }
        } else if (c.releaseGroupId != null) {
            p.paso("3/4 Pidiendo la fecha del álbum a MusicBrainz…");
            try {
                esperar();
                JSONObject gj = new JSONObject(texto("https://musicbrainz.org/ws/2/release-group/"
                        + c.releaseGroupId + "?fmt=json", "GET", null));
                String f = gj.optString("first-release-date", "");
                if (f.length() >= 4) {
                    c.anio = f.substring(0, 4);
                }
            } catch (Exception e) {
                // sin fecha
            }
        }

        // Portada
        p.paso("4/4 Descargando la portada…");
        byte[] img = null;
        if (c.releaseId != null) {
            img = descargar("https://coverartarchive.org/release/" + c.releaseId + "/front-500");
        }
        if (img == null && c.releaseGroupId != null) {
            img = descargar("https://coverartarchive.org/release-group/"
                    + c.releaseGroupId + "/front-500");
        }
        if (img != null) {
            c.portadaBytes = img;
            c.portada = BitmapFactory.decodeByteArray(img, 0, img.length);
        }
        return c;
    }

    private static byte[] descargar(String direccion) {
        try {
            return pedir(direccion, "GET", null);
        } catch (Exception e) {
            return null;
        }
    }
}
