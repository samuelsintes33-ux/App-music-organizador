package com.samuel.reconocedor;

import java.io.BufferedInputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStreamWriter;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.text.SimpleDateFormat;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Date;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Recorre una carpeta con canciones sueltas, reconoce cada una, escribe sus etiquetas y la mueve
 * a la carpeta de su artista. Lo que no se reconoce se agrupa por parecido de nombres.
 * No usa nada de Android: el reconocimiento lo hace el "Motor" que se le entrega.
 */
public class Organizador {

    // ------------------------------------------------------------------ tipos

    public interface Motor {
        /** Analiza un archivo. Lanza ErrorTemporal, ErrorArchivo o ErrorFatal si no puede. */
        Analisis analizar(File archivo) throws Exception;
    }

    public static class Analisis {
        public int duracionSeg;
        public String artistaActual, tituloActual, albumActual;
        public Etiquetas.Datos datos; // null si no se reconoció
    }

    /** Sin internet o servicio ocupado: el archivo se queda donde está para reintentarlo luego. */
    public static class ErrorTemporal extends Exception {
        public ErrorTemporal(String m) {
            super(m);
        }
    }

    /** El archivo no se puede leer. */
    public static class ErrorArchivo extends Exception {
        public ErrorArchivo(String m) {
            super(m);
        }
    }

    /** Algo que impide seguir con cualquier archivo (por ejemplo, clave inválida). */
    public static class ErrorFatal extends Exception {
        public ErrorFatal(String m) {
            super(m);
        }
    }

    public static class Estado {
        public volatile boolean corriendo;
        public volatile boolean cancelar;
        public volatile String fase = "";
        public volatile String actual = "";
        public volatile String resumen = "";
        public volatile int total, hechos, reconocidas, propias, sinReconocer, audios,
                duplicadas, errores, sinEtiqueta, agrupadas;
        public volatile byte[] portada;
        private final ArrayDeque<String> lineas = new ArrayDeque<>();

        public synchronized void log(String s) {
            lineas.addFirst(s);
            while (lineas.size() > 60) {
                lineas.removeLast();
            }
        }

        public synchronized List<String> ultimas(int n) {
            List<String> r = new ArrayList<>();
            for (String s : lineas) {
                if (r.size() >= n) {
                    break;
                }
                r.add(s);
            }
            return r;
        }

        public synchronized void reiniciar() {
            lineas.clear();
            fase = "";
            actual = "";
            resumen = "";
            total = hechos = reconocidas = propias = sinReconocer = audios = 0;
            duplicadas = errores = sinEtiqueta = agrupadas = 0;
            portada = null;
            cancelar = false;
        }
    }

    // --------------------------------------------------------------- constantes

    public static final String CARPETA_SIN_RECONOCER = "Sin reconocer";
    public static final String CARPETA_AUDIOS = "Audios y grabaciones";
    public static final String CARPETA_DUPLICADOS = "Duplicados";
    public static final String ARCHIVO_REGISTRO = "Reconocedor_registro.csv";

    private static final Set<String> EXTENSIONES = new HashSet<>(Arrays.asList(
            "mp3", "m4a", "m4b", "aac", "wav", "flac", "ogg", "oga", "opus", "amr", "3gp", "3ga",
            "awb", "wma"));
    private static final Set<String> EXT_NOTAS_DE_VOZ = new HashSet<>(Arrays.asList(
            "opus", "amr", "3gp", "3ga", "awb"));
    private static final Pattern NOMBRE_GRABACION = Pattern.compile(
            "^(ptt|aud|voice|voz|rec|record|recording|grabaci[oó]n|nota[ _]de[ _]voz|whatsapp audio|"
                    + "new recording|nueva grabaci[oó]n|audio)([ _\\-.0-9(].*)?$",
            Pattern.CASE_INSENSITIVE);
    private static final int DURACION_MINIMA_CANCION = 40;

    // ------------------------------------------------------------------ campos

    private final File raiz;
    private final int limite;
    private final Motor motor;
    private final Estado est;
    private final Map<String, String> carpetasArtista = new HashMap<>();
    private final List<String> registro = new ArrayList<>();

    public Organizador(File raiz, int limite, Motor motor, Estado estado) {
        this.raiz = raiz;
        this.limite = limite;
        this.motor = motor;
        this.est = estado;
    }

    // ---------------------------------------------------------------- utilidades

    static String extension(String nombre) {
        int i = nombre.lastIndexOf('.');
        return i < 0 ? "" : nombre.substring(i + 1).toLowerCase(Locale.ROOT);
    }

    static String sinExtension(String nombre) {
        int i = nombre.lastIndexOf('.');
        return i <= 0 ? nombre : nombre.substring(0, i);
    }

    static boolean hay(String s) {
        return s != null && !s.trim().isEmpty();
    }

    /** Deja un texto apto para nombre de archivo o carpeta. */
    static String limpiarNombre(String s, int max) {
        if (s == null) {
            s = "";
        }
        String t = s.replaceAll("[\\\\/:]", "-")
                .replaceAll("[*?\"<>|\\p{Cntrl}]", "")
                .replaceAll("\\s+", " ")
                .trim();
        if (t.length() > max) {
            t = t.substring(0, max).trim();
        }
        while (t.endsWith(".") || t.endsWith(" ")) {
            t = t.substring(0, t.length() - 1);
        }
        while (t.startsWith(".")) {
            t = t.substring(1);
        }
        return t.isEmpty() ? "Desconocido" : t;
    }

    static boolean artistaValido(String a) {
        if (!hay(a)) {
            return false;
        }
        String n = Agrupar.normalizar(a);
        return !(n.isEmpty() || n.equals("unknown") || n.equals("unknown artist")
                || n.equals("desconocido") || n.equals("artista desconocido")
                || n.equals("various artists") || n.equals("varios artistas")
                || n.equals("artist") || n.equals("artista"));
    }

    static boolean esGrabacion(String nombre, String ext) {
        if (EXT_NOTAS_DE_VOZ.contains(ext)) {
            return true;
        }
        return NOMBRE_GRABACION.matcher(sinExtension(nombre).trim()).matches();
    }

    private File carpeta(String nombre) {
        return new File(raiz, nombre);
    }

    private boolean esCarpetaEspecial(String nombre) {
        return nombre.equals(CARPETA_SIN_RECONOCER) || nombre.equals(CARPETA_AUDIOS)
                || nombre.equals(CARPETA_DUPLICADOS);
    }

    private static boolean mismoContenido(File a, File b) throws IOException {
        if (a.length() != b.length()) {
            return false;
        }
        try (InputStream x = new BufferedInputStream(new FileInputStream(a), 65536);
             InputStream y = new BufferedInputStream(new FileInputStream(b), 65536)) {
            byte[] bx = new byte[65536];
            byte[] by = new byte[65536];
            int n;
            while ((n = x.read(bx)) != -1) {
                int leido = 0;
                while (leido < n) {
                    int m = y.read(by, leido, n - leido);
                    if (m < 0) {
                        return false;
                    }
                    leido += m;
                }
                if (!Arrays.equals(Arrays.copyOf(bx, n), Arrays.copyOf(by, n))) {
                    return false;
                }
            }
            return y.read() == -1;
        }
    }

    private static File nombreLibre(File dir, String nombre) {
        File f = new File(dir, nombre);
        if (!f.exists()) {
            return f;
        }
        String base = sinExtension(nombre);
        String ext = nombre.length() > base.length() ? nombre.substring(base.length()) : "";
        for (int i = 2; i < 10000; i++) {
            f = new File(dir, base + " (" + i + ")" + ext);
            if (!f.exists()) {
                return f;
            }
        }
        throw new IllegalStateException("Demasiados archivos con el mismo nombre");
    }

    private static void moverArchivo(File origen, File destino) throws IOException {
        try {
            Files.move(origen.toPath(), destino.toPath());
        } catch (IOException e) {
            throw new IOException("No pude mover el archivo: " + e.getMessage());
        }
    }

    /**
     * Mueve un archivo a una carpeta. Si ya hay uno igual (mismo contenido) lo manda a
     * "Duplicados"; si solo tiene el mismo nombre, le agrega un número. Nunca borra nada.
     */
    private File mover(File origen, File dir, String nombre) throws IOException {
        if (!dir.isDirectory() && !dir.mkdirs() && !dir.isDirectory()) {
            throw new IOException("No pude crear la carpeta " + dir.getName());
        }
        File destino = new File(dir, nombre);
        if (destino.exists()) {
            if (mismoContenido(origen, destino)) {
                File dup = carpeta(CARPETA_DUPLICADOS);
                if (!dup.isDirectory() && !dup.mkdirs() && !dup.isDirectory()) {
                    throw new IOException("No pude crear la carpeta Duplicados");
                }
                File d2 = nombreLibre(dup, nombre);
                moverArchivo(origen, d2);
                est.duplicadas++;
                est.log("Duplicado exacto → Duplicados: " + nombre);
                return d2;
            }
            destino = nombreLibre(dir, nombre);
        }
        moverArchivo(origen, destino);
        return destino;
    }

    private String carpetaDeArtista(String artista) {
        String clave = Agrupar.normalizar(artista);
        String existente = carpetasArtista.get(clave);
        if (existente != null) {
            return existente;
        }
        String nombre = limpiarNombre(artista, 80);
        carpetasArtista.put(clave, nombre);
        return nombre;
    }

    private void anotar(String estado, String original, File destino, String artista, String titulo,
                        String album, String extra) {
        registro.add(csv(new SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(new Date()))
                + ";" + csv(estado) + ";" + csv(original) + ";"
                + csv(destino == null ? "" : raiz.toURI().relativize(destino.toURI()).getPath())
                + ";" + csv(artista) + ";" + csv(titulo) + ";" + csv(album) + ";" + csv(extra));
    }

    private static String csv(String s) {
        if (s == null) {
            return "";
        }
        if (s.contains(";") || s.contains("\"") || s.contains("\n")) {
            return "\"" + s.replace("\"", "\"\"") + "\"";
        }
        return s;
    }

    // ------------------------------------------------------------------ proceso

    private List<File> escanear() {
        File[] todos = raiz.listFiles();
        List<File> r = new ArrayList<>();
        if (todos == null) {
            return r;
        }
        for (File f : todos) {
            if (!f.isFile() || f.getName().startsWith(".")) {
                continue;
            }
            if (EXTENSIONES.contains(extension(f.getName()))) {
                r.add(f);
            }
        }
        Collections.sort(r, (a, b) -> a.getName().compareToIgnoreCase(b.getName()));
        if (limite > 0 && r.size() > limite) {
            r = new ArrayList<>(r.subList(0, limite));
        }
        return r;
    }

    public void ejecutar() {
        est.corriendo = true;
        try {
            if (raiz == null || !raiz.isDirectory()) {
                est.resumen = "La carpeta no existe o no se puede leer.";
                return;
            }
            File[] subs = raiz.listFiles();
            if (subs != null) {
                for (File s : subs) {
                    if (s.isDirectory() && !esCarpetaEspecial(s.getName()) && !s.getName().startsWith(".")) {
                        carpetasArtista.put(Agrupar.normalizar(s.getName()), s.getName());
                    }
                }
            }

            est.fase = "Buscando canciones…";
            List<File> lista = escanear();
            est.total = lista.size();
            if (lista.isEmpty()) {
                est.resumen = "No encontré canciones sueltas en esa carpeta.";
                return;
            }
            est.log("Encontré " + lista.size() + " archivos de audio.");

            int fallosSeguidos = 0;
            String motivoFin = null;
            for (File f : lista) {
                if (est.cancelar) {
                    motivoFin = "Detenido por ti.";
                    break;
                }
                est.fase = "Reconociendo canciones…";
                est.actual = f.getName();
                try {
                    procesar(f);
                    fallosSeguidos = 0;
                } catch (ErrorFatal e) {
                    est.errores++;
                    motivoFin = e.getMessage();
                    est.log("⛔ " + e.getMessage());
                    break;
                } catch (ErrorTemporal e) {
                    est.errores++;
                    fallosSeguidos++;
                    est.log("Sin conexión o servicio ocupado, lo dejo para después: " + f.getName());
                    anotar("pendiente", f.getName(), null, null, null, null, e.getMessage());
                    if (fallosSeguidos >= 5) {
                        motivoFin = "Se detuvo porque falló varias veces seguidas. Revisa tu internet y vuelve a empezar: "
                                + "lo que ya se organizó no se repite.";
                        break;
                    }
                } catch (ErrorArchivo e) {
                    est.errores++;
                    fallosSeguidos = 0;
                    est.log("No pude leer " + f.getName() + ": " + e.getMessage());
                    anotar("error", f.getName(), null, null, null, null, e.getMessage());
                } catch (Exception e) {
                    est.errores++;
                    fallosSeguidos = 0;
                    est.log("Error con " + f.getName() + ": " + e.getMessage());
                    anotar("error", f.getName(), null, null, null, null, String.valueOf(e.getMessage()));
                }
                est.hechos++;
            }

            if (motivoFin == null || motivoFin.startsWith("Detenido")) {
                if (!est.cancelar) {
                    est.fase = "Agrupando lo que no se reconoció…";
                    est.actual = "";
                    try {
                        agruparSinReconocer();
                    } catch (Exception e) {
                        est.log("No pude agrupar por parecido: " + e.getMessage());
                    }
                }
            }
            est.resumen = motivoFin != null ? motivoFin : "Terminé.";
        } finally {
            guardarRegistro();
            est.fase = est.cancelar ? "Detenido" : "Terminado";
            est.actual = "";
            est.corriendo = false;
        }
    }

    private void procesar(File f) throws Exception {
        String nombre = f.getName();
        String ext = extension(nombre);

        if (esGrabacion(nombre, ext)) {
            File dest = mover(f, carpeta(CARPETA_AUDIOS), nombre);
            est.audios++;
            est.log("Audio/grabación: " + nombre);
            anotar("audio", nombre, dest, null, null, null, "por nombre o formato");
            return;
        }

        Analisis a = motor.analizar(f);
        Etiquetas.Datos d = a.datos;

        if (d != null && hay(d.titulo) && (hay(d.artistaPrincipal) || hay(d.artista))) {
            if (!hay(d.artistaPrincipal)) {
                d.artistaPrincipal = d.artista;
            }
            if (!hay(d.artista)) {
                d.artista = d.artistaPrincipal;
            }
            String dirArtista = carpetaDeArtista(d.artistaPrincipal);
            String nota = "";
            if (Etiquetas.admite(ext)) {
                try {
                    Etiquetas.escribir(f, d);
                } catch (Exception e) {
                    est.sinEtiqueta++;
                    nota = "sin etiquetas: " + e.getMessage();
                    est.log("No pude escribir las etiquetas de " + nombre + ": " + e.getMessage());
                }
            } else {
                est.sinEtiqueta++;
                nota = "formato " + ext + " sin etiquetas";
            }
            String nuevo = limpiarNombre(d.artista + " - " + d.titulo, 120) + "." + ext;
            File dest = mover(f, new File(raiz, dirArtista), nuevo);
            est.reconocidas++;
            est.portada = d.portada;
            est.log("✓ " + d.artista + " — " + d.titulo + " (" + Math.round(d.puntaje * 100) + " %)");
            anotar("reconocida", nombre, dest, d.artista, d.titulo, d.album,
                    "coincidencia " + Math.round(d.puntaje * 100) + " %" + (nota.isEmpty() ? "" : "; " + nota));
            return;
        }

        if (a.duracionSeg > 0 && a.duracionSeg < DURACION_MINIMA_CANCION) {
            File dest = mover(f, carpeta(CARPETA_AUDIOS), nombre);
            est.audios++;
            est.log("Audio corto → Audios y grabaciones: " + nombre);
            anotar("audio", nombre, dest, null, null, null, "dura " + a.duracionSeg + " s");
            return;
        }

        if (artistaValido(a.artistaActual)) {
            String dirArtista = carpetaDeArtista(a.artistaActual);
            File dest = mover(f, new File(raiz, dirArtista), nombre);
            est.propias++;
            est.log("Sin coincidencia, usé su artista: " + a.artistaActual + " — " + nombre);
            anotar("etiquetas propias", nombre, dest, a.artistaActual, a.tituloActual, a.albumActual,
                    "no se reconoció por audio");
            return;
        }

        File dest = mover(f, carpeta(CARPETA_SIN_RECONOCER), nombre);
        est.sinReconocer++;
        est.log("? Sin reconocer: " + nombre);
        anotar("sin reconocer", nombre, dest, null, null, null, "");
    }

    // ------------------------------------------------------ agrupar sin reconocer

    private void agruparSinReconocer() throws IOException {
        File dir = carpeta(CARPETA_SIN_RECONOCER);
        if (!dir.isDirectory()) {
            return;
        }
        File[] contenido = dir.listFiles();
        if (contenido == null) {
            return;
        }
        List<File> sueltos = new ArrayList<>();
        List<File> grupos = new ArrayList<>();
        for (File f : contenido) {
            if (f.isDirectory()) {
                grupos.add(f);
            } else if (f.isFile() && !f.getName().startsWith(".")
                    && EXTENSIONES.contains(extension(f.getName()))) {
                sueltos.add(f);
            }
        }
        Collections.sort(sueltos, (a, b) -> a.getName().compareToIgnoreCase(b.getName()));

        // 1) Los que encajan en un grupo que ya existe
        List<File> restantes = new ArrayList<>();
        for (File f : sueltos) {
            File elegido = null;
            for (File g : grupos) {
                if (Agrupar.encaja(sinExtension(f.getName()), g.getName())) {
                    elegido = g;
                    break;
                }
            }
            if (elegido != null) {
                mover(f, elegido, f.getName());
                est.agrupadas++;
                anotar("agrupada", f.getName(), new File(elegido, f.getName()), null, null, null, elegido.getName());
            } else {
                restantes.add(f);
            }
        }

        // 2) Grupos nuevos entre los que quedan
        List<String> nombres = new ArrayList<>();
        for (File f : restantes) {
            nombres.add(sinExtension(f.getName()));
        }
        for (Agrupar.Grupo g : Agrupar.agrupar(nombres)) {
            String nombreGrupo = limpiarNombre(g.nombre, 60);
            File dirGrupo = null;
            File[] actuales = dir.listFiles();
            if (actuales != null) {
                for (File c : actuales) {
                    if (c.isDirectory() && Agrupar.normalizar(c.getName()).equals(Agrupar.normalizar(nombreGrupo))) {
                        dirGrupo = c;
                        break;
                    }
                }
            }
            if (dirGrupo == null) {
                dirGrupo = new File(dir, nombreGrupo);
            }
            for (int idx : g.indices) {
                File f = restantes.get(idx);
                mover(f, dirGrupo, f.getName());
                est.agrupadas++;
                anotar("agrupada", f.getName(), new File(dirGrupo, f.getName()), null, null, null, dirGrupo.getName());
            }
            est.log("Agrupé " + g.indices.size() + " archivos parecidos en «" + dirGrupo.getName() + "»");
        }
    }

    // ------------------------------------------------------------------ registro

    private void guardarRegistro() {
        if (registro.isEmpty() || raiz == null || !raiz.isDirectory()) {
            return;
        }
        File f = new File(raiz, ARCHIVO_REGISTRO);
        boolean nuevo = !f.exists();
        try (Writer w = new OutputStreamWriter(new FileOutputStream(f, true), StandardCharsets.UTF_8)) {
            if (nuevo) {
                w.write("﻿fecha;estado;archivo original;destino;artista;titulo;album;nota\n");
            }
            for (String l : registro) {
                w.write(l);
                w.write("\n");
            }
        } catch (IOException e) {
            est.log("No pude guardar el registro: " + e.getMessage());
        }
    }
}
