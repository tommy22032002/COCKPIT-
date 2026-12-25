package fr.tom.cockpit;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;

/** Lecture des écrans de l'appli Fortuneo (PEA, assurance-vie) à partir des textes affichés. Aucune dépendance Android. */
final class FortuneoParse {
    private FortuneoParse() {
    }

    static final Pattern AMT = Pattern.compile("^[+-]?\\d{1,3}(?:[\\s\\u00a0\\u202f]\\d{3})*,\\d{2,3}\\s*€$");
    static final Pattern PCT = Pattern.compile("^[+-]?\\d+(?:,\\d+)?\\s*%$");
    static final Pattern DATE = Pattern.compile("^\\d{2}/\\d{2}$");
    static final Pattern DATE_L = Pattern.compile("^\\d{1,2} [a-zéûôA-ZÉ]+ \\d{4}$", Pattern.CASE_INSENSITIVE);
    static final Pattern QTY = Pattern.compile("^\\d+$");
    static final Pattern NUM = Pattern.compile("^[+-]?\\d{1,3}(?:[\\s\\u00a0\\u202f]\\d{3})*(?:,\\d+)?$");
    private static final String[] MOIS = {"janvier", "février", "mars", "avril", "mai", "juin", "juillet", "août",
            "septembre", "octobre", "novembre", "décembre"};

    static boolean amt(String s) {
        return s != null && AMT.matcher(s).matches();
    }

    static boolean pct(String s) {
        return s != null && PCT.matcher(s).matches();
    }

    /** « 1 887,48 € », « +0,14 % », « PRU 41,204 », « -7,245 » → nombre. */
    static double num(String s) {
        String x = s.replaceAll("[^0-9,\\-]", "").replace(',', '.');
        if (x.isEmpty() || x.equals("-") || x.equals(".")) return 0;
        return Double.parseDouble(x);
    }

    private static double r2(double v) {
        return Math.round(v * 100.0) / 100.0;
    }

    private static boolean nom(String s) {
        return s != null && s.length() > 3 && !amt(s) && !pct(s) && !DATE.matcher(s).matches()
                && !QTY.matcher(s).matches() && !s.startsWith("PRU") && !NUM.matcher(s).matches();
    }

    private static int idx(List<String> t, String start) {
        for (int i = 0; i < t.size(); i++) if (t.get(i).startsWith(start)) return i;
        return -1;
    }

    private static String apres(List<String> t, int i) {
        return i >= 0 && i + 1 < t.size() ? t.get(i + 1) : null;
    }

    /** Écran PEA : totaux et une ligne par titre ; null si ce n'est pas l'écran PEA. */
    static Map<String, Object> pea(List<String> t) {
        int iEval = idx(t, "Évaluation Titres");
        int iCarnet = idx(t, "CARNET D'ORDRES");
        if (iEval < 0 || iCarnet < 0) return null;
        String titres = apres(t, iEval), cash = apres(t, idx(t, "Espèces")), pv = apres(t, idx(t, "+/- values"));
        if (!amt(titres) || !amt(cash)) return null;
        List<Object> pos = new ArrayList<>();
        int j = iCarnet + 1;
        while (j < t.size()) {
            String s = t.get(j);
            if (s.startsWith("Aucun ordre") || s.equals("7 Jours")) break;
            if (j + 7 < t.size() && nom(s) && amt(t.get(j + 1)) && DATE.matcher(t.get(j + 2)).matches() && pct(t.get(j + 3))
                    && QTY.matcher(t.get(j + 4)).matches() && t.get(j + 5).startsWith("PRU") && amt(t.get(j + 6))) {
                Map<String, Object> p = new LinkedHashMap<>();
                p.put("n", s);
                p.put("px", num(t.get(j + 1)));
                p.put("jour", t.get(j + 2));
                p.put("var", num(t.get(j + 3)));
                p.put("q", Integer.parseInt(t.get(j + 4)));
                p.put("pru", num(t.get(j + 5)));
                p.put("val", num(t.get(j + 6)));
                p.put("pv", num(t.get(j + 7)));
                pos.add(p);
                j += 8;
            } else {
                j++;
            }
        }
        if (pos.isEmpty()) return null;
        Map<String, Object> o = new LinkedHashMap<>();
        o.put("titres", r2(num(titres)));
        o.put("cash", r2(num(cash)));
        o.put("total", iEval > 0 && amt(t.get(iEval - 1)) ? r2(num(t.get(iEval - 1))) : r2(num(titres) + num(cash)));
        o.put("pv", pv != null && amt(pv) ? r2(num(pv)) : 0.0);
        o.put("pos", pos);
        return o;
    }

    /** Écran de détail d'un support d'assurance-vie : parts, valeur liquidative, prix de revient. */
    static Map<String, Object> avSupportDetail(List<String> t) {
        int i = idx(t, "Nombre de parts");
        if (i < 2 || i + 1 >= t.size()) return null;
        String vl = apres(t, idx(t, "Valeur liquidative")), val = apres(t, idx(t, "Montant"));
        String pru = apres(t, idx(t, "Prix de revient")), pv = apres(t, idx(t, "+/- value")), perf = apres(t, idx(t, "Performance"));
        String dv = apres(t, idx(t, "Date de valeur"));
        if (!amt(vl) || !amt(val) || !amt(pru)) return null;
        Map<String, Object> o = new LinkedHashMap<>();
        o.put("n", t.get(i - 2));
        o.put("parts", Double.parseDouble(t.get(i + 1).trim().replace(',', '.').replaceAll("[^0-9.]", "")));
        o.put("vl", num(vl));
        o.put("d", dv == null ? "" : dv);
        o.put("val", r2(num(val)));
        o.put("pru", num(pru));
        o.put("perf", perf != null && pct(perf) ? num(perf) : 0.0);
        o.put("pv", pv != null && amt(pv) ? r2(num(pv)) : 0.0);
        return o;
    }

    /** Informations d'un livret : taux, intérêts courus, date d'ouverture. */
    static Map<String, Object> compteInfo(List<String> t) {
        int i = idx(t, "Taux d'intérêt en vigueur");
        if (i < 0) return null;
        String compte = null;
        for (String x : t) for (String c : COMPTES) if (compte == null && x.trim().toLowerCase(Locale.FRANCE).startsWith(c.toLowerCase(Locale.FRANCE))) compte = c;
        if (compte == null) return null;
        Map<String, Object> o = new LinkedHashMap<>();
        o.put("compte", compte);
        String taux = apres(t, i);
        if (taux != null && pct(taux)) o.put("taux", num(taux));
        for (int j = 0; j < t.size(); j++) {
            String x = t.get(j);
            if (x.startsWith("Intérêts courus au")) { String v = apres(t, j); if (v != null && amt(v)) { o.put("courus", r2(num(v))); o.put("courus_au", x.substring(18).trim()); } }
            else if (x.startsWith("Intérêts suppl")) { String v = apres(t, j); if (v != null && amt(v)) o.put("supp", r2(num(v))); }
            else if (x.startsWith("Date d'ouverture")) { String v = apres(t, j); if (v != null) o.put("ouverture", v); }
        }
        return o.size() > 2 ? o : null;
    }

    private static final String[] COMPTES = {"Livret +", "Compte courant", "LEP", "LDDS", "LIVRET A", "Livret dépenses occasionnelles", "PEA"};
    private static final Pattern DATE_C = Pattern.compile("^(\\d{1,2}) ([a-zéûôA-ZÉ]+)( \\d{4})?$");

    private static int mois(String s) {
        for (int i = 0; i < 12; i++) if (MOIS[i].equals(s.toLowerCase(Locale.FRANCE))) return i + 1;
        return -1;
    }

    /** Historique d'un compte (livret, compte courant) : {compte, ops:[{d,l,a}]}. Les lignes sans date visible sont ignorées. */
    static Map<String, Object> mouvements(List<String> t, int annee, int moisCourant) {
        if (t.contains("Assurance-Vie") || !t.contains("HISTORIQUE") && !t.contains("Compte courant")) return null;
        String compte = null;
        for (String x : t) for (String c : COMPTES) if (compte == null && x.trim().toLowerCase(Locale.FRANCE).startsWith(c.toLowerCase(Locale.FRANCE))) compte = c;
        if (compte == null) return null;
        List<Object> out = new ArrayList<>();
        String date = null;
        for (int j = 0; j < t.size(); j++) {
            String s = t.get(j).trim();
            java.util.regex.Matcher m = DATE_C.matcher(s);
            if (m.matches() && mois(m.group(2)) > 0) {
                int mo = mois(m.group(2));
                int an = m.group(3) != null ? Integer.parseInt(m.group(3).trim()) : (mo > moisCourant ? annee - 1 : annee);
                date = String.format(Locale.US, "%d-%02d-%02d", an, mo, Integer.parseInt(m.group(1)));
            } else if (date != null && !amt(s) && j + 1 < t.size() && amt(t.get(j + 1).trim()) && s.length() > 3) {
                Map<String, Object> e = new LinkedHashMap<>();
                e.put("d", date);
                e.put("l", s);
                e.put("a", r2(num(t.get(j + 1))));
                out.add(e);
            }
        }
        if (out.isEmpty()) return null;
        Map<String, Object> o = new LinkedHashMap<>();
        o.put("compte", compte);
        o.put("ops", out);
        return o;
    }

    /** Écran Budget : catégories (nom, nombre d'opérations, montant), totaux entrées/sorties de l'année. */
    static Map<String, Object> budget(List<String> t) {
        if (!(t.contains("SORTIES") && t.contains("ENTRÉES") && t.contains("BALANCE"))) return null;
        int an = 0;
        for (String x : t) if (x.matches("^20\\d{2}$")) { an = Integer.parseInt(x); break; }
        List<Object> cats = new ArrayList<>();
        Map<String, Object> o = new LinkedHashMap<>();
        Pattern nb = Pattern.compile("^(\\d+) opérations?$");
        for (int j = 1; j + 1 < t.size(); j++) {
            java.util.regex.Matcher m = nb.matcher(t.get(j).trim());
            if (!m.matches() || !amt(t.get(j + 1).trim())) continue;
            String n = t.get(j - 1).trim();
            Map<String, Object> e = new LinkedHashMap<>();
            e.put("c", Integer.parseInt(m.group(1)));
            e.put("a", r2(num(t.get(j + 1))));
            if (n.equals("Entrées") || n.equals("Sorties")) { o.put(n.equals("Entrées") ? "in" : "out", e); continue; }
            e.put("n", n);
            cats.add(e);
        }
        if (an == 0 || (cats.isEmpty() && !o.containsKey("in"))) return null;
        o.put("y", an);
        o.put("cats", cats);
        return o;
    }

    /** Onglet DÉTAIL de l'assurance-vie ; null si ce n'est pas lui. */
    static Map<String, Object> avDetail(List<String> t) {
        int iC = idx(t, "Votre contrat au");
        if (iC < 0) return null;
        String vers = apres(t, idx(t, "Versements")), rach = apres(t, idx(t, "Rachats")), valo = apres(t, idx(t, "Valorisation"));
        String pv = apres(t, idx(t, "Plus ou moins-value")), perf = apres(t, idx(t, "Performance"));
        if (!amt(vers) || !amt(valo)) return null;
        Map<String, Object> o = new LinkedHashMap<>();
        o.put("asof", t.get(iC).replace("Votre contrat au", "").trim());
        o.put("vers", r2(num(vers)));
        o.put("rach", rach != null && amt(rach) ? r2(num(rach)) : 0.0);
        o.put("valo", r2(num(valo)));
        o.put("pv", pv != null && amt(pv) ? r2(num(pv)) : 0.0);
        o.put("perf", perf != null && pct(perf) ? num(perf) : 0.0);
        int iA = idx(t, "Date d");
        if (iA >= 0 && apres(t, iA) != null) o.put("adhesion", apres(t, iA));
        return o;
    }

    /** Onglet RÉPARTITION : un support = nom, part, code, valeur, performance, plus-value. */
    static List<Object> avSupports(List<String> t) {
        List<Object> out = new ArrayList<>();
        for (int j = 0; j + 5 < t.size(); j++) {
            if (nom(t.get(j)) && pct(t.get(j + 1)) && !amt(t.get(j + 2)) && !pct(t.get(j + 2)) && amt(t.get(j + 3))
                    && pct(t.get(j + 4)) && amt(t.get(j + 5))) {
                Map<String, Object> p = new LinkedHashMap<>();
                p.put("n", t.get(j));
                p.put("part", num(t.get(j + 1)));
                p.put("val", r2(num(t.get(j + 3))));
                double perf = num(t.get(j + 4));
                p.put("perf", perf);
                p.put("pv", perf == 0 ? 0.0 : r2(num(t.get(j + 5))));
                out.add(p);
                j += 5;
            }
        }
        return out.isEmpty() ? null : out;
    }

    /** Onglet HISTORIQUE : date, libellé, montant. */
    static List<Object> avHist(List<String> t) {
        if (!t.contains("Assurance-Vie")) return null;
        List<Object> out = new ArrayList<>();
        int j = 0;
        while (j < t.size()) {
            if (DATE_L.matcher(t.get(j)).matches()) {
                int k = j + 1;
                StringBuilder lib = new StringBuilder();
                String montant = null;
                while (k < t.size() && !DATE_L.matcher(t.get(k)).matches()) {
                    String s = t.get(k);
                    if (amt(s)) montant = s;
                    else if (!s.equals("-") && !s.equals("Assurance-Vie")) lib.append(lib.length() > 0 ? " · " : "").append(s);
                    k++;
                }
                String[] d = t.get(j).split(" ");
                int m = -1;
                for (int i = 0; i < 12; i++) if (MOIS[i].equals(d[1].toLowerCase(Locale.FRANCE))) m = i + 1;
                if (m > 0 && montant != null) {
                    Map<String, Object> e = new LinkedHashMap<>();
                    e.put("d", String.format(Locale.US, "%s-%02d-%02d", d[2], m, Integer.parseInt(d[0])));
                    e.put("l", lib.toString());
                    e.put("a", r2(num(montant)));
                    out.add(e);
                }
                j = k;
            } else {
                j++;
            }
        }
        return out.isEmpty() ? null : out;
    }
}
