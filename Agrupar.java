package com.samuel.reconocedor;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/** Agrupa nombres de canciones que se parecen. No usa nada de Android. */
public class Agrupar {

    public static class Grupo {
        public String nombre;
        public List<Integer> indices = new ArrayList<>();
    }

    private static final Set<String> RUIDO = new HashSet<>(Arrays.asList("copia", "copy"));

    /** Minúsculas, sin acentos, solo letras y números separados por un espacio. */
    public static String normalizar(String s) {
        if (s == null) {
            return "";
        }
        String n = Normalizer.normalize(s, Normalizer.Form.NFD).replaceAll("\\p{M}+", "");
        return n.toLowerCase(Locale.ROOT).replaceAll("[^\\p{L}\\p{N}]+", " ").trim();
    }

    /** Palabras que sirven para comparar: sin números sueltos ni palabras de relleno. */
    static List<String> palabras(String nombre) {
        List<String> r = new ArrayList<>();
        String n = normalizar(nombre);
        if (n.isEmpty()) {
            return r;
        }
        for (String p : n.split(" ")) {
            if (p.length() < 2 || p.matches("\\p{N}+") || RUIDO.contains(p)) {
                continue;
            }
            r.add(p);
        }
        return r;
    }

    static double jaccard(Set<String> a, Set<String> b) {
        if (a.isEmpty() || b.isEmpty()) {
            return 0;
        }
        int comunes = 0;
        for (String x : a) {
            if (b.contains(x)) {
                comunes++;
            }
        }
        int union = a.size() + b.size() - comunes;
        return union == 0 ? 0 : (double) comunes / union;
    }

    private static final double UMBRAL = 0.6;
    private static final int LARGO_PREFIJO = 6;
    private static final int MINIMO_PREFIJO = 3;

    /** Indica si un archivo encaja con un grupo que ya existe (por el nombre de su carpeta). */
    public static boolean encaja(String nombreArchivo, String nombreGrupo) {
        List<String> a = palabras(nombreArchivo);
        List<String> g = palabras(nombreGrupo);
        if (a.isEmpty() || g.isEmpty()) {
            return false;
        }
        if (jaccard(new HashSet<>(a), new HashSet<>(g)) >= UMBRAL) {
            return true;
        }
        return g.size() == 1 && g.get(0).length() >= LARGO_PREFIJO && a.get(0).equals(g.get(0));
    }

    private static int raiz(int[] padre, int x) {
        while (padre[x] != x) {
            padre[x] = padre[padre[x]];
            x = padre[x];
        }
        return x;
    }

    /** Quita el ruido del final: "(1)", "copia", espacios y guiones. */
    static String limpiarTitulo(String s) {
        String t = s.trim();
        String antes;
        do {
            antes = t;
            t = t.replaceAll("(?i)[\\s._-]*\\(\\d+\\)$", "")
                    .replaceAll("(?i)[\\s._-]+(copia|copy)(\\s*\\(?\\d*\\)?)$", "")
                    .replaceAll("[\\s._-]+$", "");
        } while (!t.equals(antes));
        return t.isEmpty() ? s.trim() : t;
    }

    /** Quita los números sueltos ("Canción 12" queda "Canción"), porque al agrupar no cuentan. */
    static String sinNumeros(String s) {
        String t = s.replaceAll("(?<![\\p{L}\\p{N}])\\p{N}+(?![\\p{L}\\p{N}])", " ")
                .replaceAll("\\s+", " ")
                .replaceAll("^[\\s._-]+|[\\s._-]+$", "");
        return t.isEmpty() ? s.trim() : t;
    }

    private static String primeraPalabraOriginal(String nombre) {
        for (String p : nombre.split("[^\\p{L}\\p{N}]+")) {
            if (!p.isEmpty() && !p.matches("\\p{N}+")) {
                return p.substring(0, 1).toUpperCase(Locale.ROOT) + p.substring(1).toLowerCase(Locale.ROOT);
            }
        }
        return nombre.trim();
    }

    /** La escritura más repetida de la primera palabra; si empatan, la que lleva acentos. */
    private static String nombreDePrefijo(List<String> nombres, List<Integer> indices) {
        Map<String, Integer> cuenta = new HashMap<>();
        for (int i : indices) {
            String w = primeraPalabraOriginal(nombres.get(i));
            cuenta.merge(w, 1, Integer::sum);
        }
        String mejor = null;
        for (Map.Entry<String, Integer> e : cuenta.entrySet()) {
            if (mejor == null) {
                mejor = e.getKey();
                continue;
            }
            int a = e.getValue();
            int b = cuenta.get(mejor);
            boolean acentoA = !Normalizer.normalize(e.getKey(), Normalizer.Form.NFD).equals(e.getKey());
            boolean acentoB = !Normalizer.normalize(mejor, Normalizer.Form.NFD).equals(mejor);
            if (a > b || (a == b && acentoA && !acentoB) || (a == b && acentoA == acentoB && e.getKey().compareTo(mejor) < 0)) {
                mejor = e.getKey();
            }
        }
        return mejor;
    }

    /**
     * Recibe nombres de archivo sin extensión. Devuelve solo los grupos de 2 o más elementos;
     * lo que no se parece a nada queda fuera.
     */
    public static List<Grupo> agrupar(List<String> nombres) {
        int n = nombres.size();
        List<List<String>> pal = new ArrayList<>();
        List<Set<String>> conj = new ArrayList<>();
        for (String s : nombres) {
            List<String> p = palabras(s);
            pal.add(p);
            conj.add(new LinkedHashSet<>(p));
        }

        int[] padre = new int[n];
        for (int i = 0; i < n; i++) {
            padre[i] = i;
        }

        // Nombres casi iguales (versiones o copias de la misma canción)
        for (int i = 0; i < n; i++) {
            if (conj.get(i).isEmpty()) {
                continue;
            }
            for (int j = i + 1; j < n; j++) {
                if (jaccard(conj.get(i), conj.get(j)) >= UMBRAL) {
                    padre[raiz(padre, j)] = raiz(padre, i);
                }
            }
        }

        // Muchos nombres que empiezan con la misma palabra larga (por ejemplo "Canción 12 ...")
        Map<String, List<Integer>> porPrimera = new HashMap<>();
        for (int i = 0; i < n; i++) {
            if (!pal.get(i).isEmpty() && pal.get(i).get(0).length() >= LARGO_PREFIJO) {
                porPrimera.computeIfAbsent(pal.get(i).get(0), k -> new ArrayList<>()).add(i);
            }
        }
        Set<Integer> raicesPrefijo = new HashSet<>();
        for (List<Integer> l : porPrimera.values()) {
            if (l.size() >= MINIMO_PREFIJO) {
                for (int k = 1; k < l.size(); k++) {
                    padre[raiz(padre, l.get(k))] = raiz(padre, l.get(0));
                }
            }
        }
        for (List<Integer> l : porPrimera.values()) {
            if (l.size() >= MINIMO_PREFIJO) {
                raicesPrefijo.add(raiz(padre, l.get(0)));
            }
        }

        Map<Integer, Grupo> grupos = new HashMap<>();
        List<Integer> orden = new ArrayList<>();
        for (int i = 0; i < n; i++) {
            if (conj.get(i).isEmpty()) {
                continue;
            }
            int r = raiz(padre, i);
            Grupo g = grupos.get(r);
            if (g == null) {
                g = new Grupo();
                grupos.put(r, g);
                orden.add(r);
            }
            g.indices.add(i);
        }

        List<Grupo> resultado = new ArrayList<>();
        for (int r : orden) {
            Grupo g = grupos.get(r);
            if (g.indices.size() < 2) {
                continue;
            }
            if (raicesPrefijo.contains(r)) {
                g.nombre = nombreDePrefijo(nombres, g.indices);
            } else {
                String mejor = null;
                for (int idx : g.indices) {
                    String t = sinNumeros(limpiarTitulo(nombres.get(idx)));
                    if (mejor == null || t.length() < mejor.length()) {
                        mejor = t;
                    }
                }
                g.nombre = mejor;
            }
            resultado.add(g);
        }
        return resultado;
    }
}
