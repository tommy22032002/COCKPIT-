package fr.tom.cockpit;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Lecture des écrans de l'appli Caisse d'Épargne à partir des textes affichés. Aucune dépendance Android. */
final class CaisseParse {
    private CaisseParse() {
    }

    static final Pattern AMT = Pattern.compile("^[+-]?\\d{1,3}(?:[\\s\\u00a0\\u202f]\\d{3})*,\\d{2}\\s*€$");
    static final Pattern AMT_IN = Pattern.compile("([+-]?\\d{1,3}(?:[\\s\\u00a0\\u202f]\\d{3})*,\\d{2})\\s*€");
    static final Pattern PCT = Pattern.compile("^(\\d+(?:,\\d+)?)\\s*%$");
    /** « Jeu. 31 déc. 2026 », « 08 janv. 2027 », « Solde au 01 janv. 2027 » (le jour de la semaine est facultatif). */
    static final Pattern DATE = Pattern.compile("^(?:(lun|mar|mer|jeu|ven|sam|dim)\\.?\\s+)?(\\d{1,2})\\s+(janv|févr|fevr|mars|avr|mai|juin|juil|août|aout|sept|oct|nov|déc|dec)[a-zéû]*\\.?\\s+(\\d{4})(.*)$", Pattern.CASE_INSENSITIVE);
    static final Pattern NUMCPT = Pattern.compile("^(?:FR\\d{2})?[0-9A-Z]{8,}(?:-[0-9A-Z]{1,3})?$");
    private static final String[] MOIS = {"janv", "févr", "mars", "avr", "mai", "juin", "juil", "août", "sept", "oct", "nov", "déc"};

    static boolean amt(String s) {
        return s != null && AMT.matcher(s.trim()).matches();
    }

    static double num(String s) {
        String x = s.replaceAll("[^0-9,\\-+]", "").replace(',', '.').replace("+", "");
        if (x.isEmpty() || x.equals("-")) return 0;
        return Double.parseDouble(x);
    }

    private static int mois(String m) {
        String k = m.toLowerCase(Locale.FRANCE).replace("fevr", "févr").replace("aout", "août").replace("dec", "déc");
        for (int i = 0; i < MOIS.length; i++) if (k.startsWith(MOIS[i])) return i + 1;
        return 0;
    }

    /** « Jeu. 31 déc. 2026 … » → {iso, semaine?, reste} ; null si ce n'est pas une date. */
    static String[] date(String s) {
        if (s == null) return null;
        Matcher m = DATE.matcher(s.trim());
        if (!m.matches()) return null;
        int mo = mois(m.group(3));
        if (mo == 0) return null;
        String iso = m.group(4) + "-" + (mo < 10 ? "0" : "") + mo + "-" + (m.group(2).length() < 2 ? "0" : "") + m.group(2);
        return new String[]{iso, m.group(1) == null ? "" : m.group(1), m.group(5) == null ? "" : m.group(5).trim()};
    }

    private static boolean banque(String s) {
        return s != null && (s.startsWith("Caisse d'Epargne") || s.startsWith("Caisse d’Epargne") || s.startsWith("Caisse d'Épargne") || s.startsWith("Fortuneo Banque"));
    }

    private static boolean bruit(String s) {
        String x = s.trim();
        return x.isEmpty() || x.startsWith("MR ") || x.startsWith("MME ") || x.startsWith("M ") || x.equals("Authentification requise")
                || x.startsWith("Il est encore possible") || x.startsWith("Plafond du livret") || x.endsWith("%") || x.startsWith("Prochaines opérations")
                || NUMCPT.matcher(x).matches();
    }

    private static String fin4(String s) {
        String d = s.replaceAll("[^0-9]", "");
        return d.length() >= 4 ? d.substring(d.length() - 4) : "";
    }

    private static int idx(List<String> t, String debut) {
        for (int i = 0; i < t.size(); i++) if (t.get(i).trim().startsWith(debut)) return i;
        return -1;
    }

    /** Liste des comptes (« Tous mes comptes », onglets épargne / courants, ou accueil avant connexion) ; null sinon. */
    static List<Map<String, Object>> comptes(List<String> t) {
        if (idx(t, "Solde au ") >= 0) return null;
        List<Map<String, Object>> out = new ArrayList<>();
        Map<String, Object> cur = null;
        boolean ce = false;
        for (int i = 0; i < t.size(); i++) {
            String s = t.get(i).trim();
            if (banque(s)) {
                if (cur != null && ce && cur.containsKey("v")) out.add(cur);
                cur = new LinkedHashMap<>();
                ce = s.startsWith("Caisse");
                continue;
            }
            if (cur == null) continue;
            if (!cur.containsKey("n")) {
                if (amt(s)) {
                    // carte du compte courant : seul le nom du titulaire est affiché
                    cur.put("n", "Compte courant");
                    cur.put("v", num(s));
                } else if (!bruit(s) && s.length() > 2) cur.put("n", s);
                continue;
            }
            if (!cur.containsKey("v") && amt(s)) {
                cur.put("v", num(s));
                continue;
            }
            if (NUMCPT.matcher(s).matches() && !cur.containsKey("num4")) cur.put("num4", fin4(s));
            if (s.startsWith("Prochaines opérations")) {
                Matcher m = AMT_IN.matcher(s);
                if (m.find()) cur.put("avenir", num(m.group(1)));
                else if (i + 1 < t.size() && amt(t.get(i + 1))) cur.put("avenir", num(t.get(i + 1)));
            }
            if (s.startsWith("Il est encore possible")) {
                Matcher m = AMT_IN.matcher(s);
                if (m.find()) cur.put("reste", num(m.group(1)));
                else if (i + 1 < t.size() && amt(t.get(i + 1))) cur.put("reste", num(t.get(i + 1)));
            }
            if (s.startsWith("Plafond du livret atteint")) cur.put("plein", true);
        }
        if (cur != null && ce && cur.containsKey("v")) out.add(cur);
        if (out.isEmpty()) {
            // accueil (avant connexion) : « Compte courant », le solde, « Prochaines opérations : » et leur total
            int c = idx(t, "Compte courant");
            int p = idx(t, "Prochaines opérations");
            if (c >= 0 && p > c) {
                Map<String, Object> a = new LinkedHashMap<>();
                a.put("n", "Compte courant");
                for (int i = c + 1; i < p; i++) {
                    String s = t.get(i).trim();
                    if (amt(s) && !a.containsKey("v")) a.put("v", num(s));
                    else if (NUMCPT.matcher(s).matches()) a.put("num4", fin4(s));
                }
                for (int i = p; i < Math.min(t.size(), p + 3); i++) {
                    Matcher m = AMT_IN.matcher(t.get(i));
                    if (m.find()) {
                        a.put("avenir", num(m.group(1)));
                        break;
                    }
                }
                if (a.containsKey("v")) out.add(a);
            }
        }
        return out.isEmpty() ? null : out;
    }

    /** Écran d'un compte (titre, solde, « Solde au … », onglets Historique / À venir / Détails) ; null sinon. */
    static Map<String, Object> compte(List<String> t) {
        int iS = idx(t, "Solde au ");
        if (iS < 1) return null;
        int iV = -1;
        for (int i = iS - 1; i >= 0 && i >= iS - 3; i--) if (amt(t.get(i))) {
            iV = i;
            break;
        }
        if (iV < 1) return null;
        String nom = null;
        for (int i = iV - 1; i >= 0; i--) {
            String s = t.get(i).trim();
            if (!s.isEmpty() && !amt(s) && s.length() > 2) {
                nom = s;
                break;
            }
        }
        if (nom == null) return null;
        Map<String, Object> o = new LinkedHashMap<>();
        o.put("n", nom);
        o.put("v", num(t.get(iV)));
        String[] dS = date(t.get(iS).trim().substring(9));
        if (dS != null) o.put("asOf", dS[0]);
        for (String s : t) {
            String x = s.trim();
            if (x.startsWith("À venir (") || x.startsWith("A venir (")) {
                Matcher m = AMT_IN.matcher(x);
                if (m.find()) o.put("avenir", num(m.group(1)));
            }
        }
        // onglet Détails
        if (idx(t, "Caractéristiques générales") >= 0) {
            Map<String, Object> det = new LinkedHashMap<>();
            for (int i = 0; i + 1 < t.size(); i++) {
                String k = t.get(i).trim(), v = t.get(i + 1).trim();
                if (k.equals("Type de contrat")) det.put("type", v);
                else if (k.equals("Intitulé de contrat")) det.put("intitule", v);
                else if (k.equals("N° de contrat")) det.put("num4", fin4(v));
                else if (k.startsWith("Taux d'intérêt") || k.startsWith("Taux d’intérêt")) {
                    Matcher m = PCT.matcher(v);
                    if (m.matches()) det.put("taux", Double.parseDouble(m.group(1).replace(',', '.')) / 100.0);
                } else if (k.equals("Plafond") && amt(v)) det.put("plaf", num(v));
                else if (k.startsWith("Autorisation de découvert") && amt(v)) det.put("dec", num(v));
                else if (k.startsWith("Intérêts bruts acquis") && amt(v)) det.put("acq", num(v));
            }
            if (!det.isEmpty()) o.put("det", det);
        }
        // opérations : une date, son libellé juste avant, son montant tout près
        List<Object> ops = new ArrayList<>(), up = new ArrayList<>();
        boolean[] pris = new boolean[t.size()];
        for (int i = iS + 1; i < t.size(); i++) {
            String[] d = date(t.get(i));
            if (d == null) continue;
            int iA = -1, iL = -1;
            if (i - 1 > iS && amt(t.get(i - 1)) && !pris[i - 1]) {
                iA = i - 1;
                iL = i - 2;
            } else {
                iL = i - 1;
                for (int j = i + 1; j < Math.min(t.size(), i + 4); j++) {
                    if (date(t.get(j)) != null) break;
                    if (amt(t.get(j)) && !pris[j]) {
                        iA = j;
                        break;
                    }
                }
            }
            if (iA < 0 || iL <= iS) continue;
            String lib = t.get(iL).trim();
            if (lib.isEmpty() || amt(lib) || date(lib) != null) continue;
            pris[iA] = true;
            Map<String, Object> op = new LinkedHashMap<>();
            op.put("d", d[0]);
            op.put("l", lib);
            op.put("a", num(t.get(iA)));
            if (!d[2].isEmpty()) op.put("info", d[2].replaceFirst("^-\\s*", ""));
            boolean enCours = d[2].matches("^à \\d.*");
            for (int j = i + 1; j < Math.min(t.size(), i + 4); j++) {
                if (date(t.get(j)) != null) break;
                if (t.get(j).trim().equals("En cours")) enCours = true;
            }
            if (enCours) op.put("p", true);
            if (d[1].isEmpty()) up.add(op);
            else ops.add(op);
        }
        if (!ops.isEmpty()) o.put("ops", ops);
        if (!up.isEmpty()) o.put("up", up);
        return o;
    }
}
