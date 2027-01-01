package fr.tom.cockpit;

import android.accessibilityservice.AccessibilityService;
import android.os.Handler;
import android.os.Looper;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityNodeInfo;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.TimeZone;
import java.util.regex.Pattern;

/**
 * Quand tu ouvres l'appli Fortuneo, lit les textes affichés (soldes des comptes) SANS capture d'écran.
 * Ne regarde que l'appli Fortuneo (voir res/xml/fortuneo_access.xml). Rien ne sort du téléphone :
 * les soldes lus sont écrits dans le dossier privé de l'appli (fortuneo_live.json), Capital les lit au retour sur l'appli.
 * Tu l'actives toi-même une seule fois : Réglages > Accessibilité > Capital · lecture Fortuneo.
 */
public class FortuneoReader extends AccessibilityService {
    private static final String PKG = "com.fortuneo.android";
    /** Appli Caisse d'Épargne (Banxo) : lue par le même service, écrite à part dans ce_live.json. */
    private static final String PKG_CE = "com.caisseepargne.android.mobilebanking";

    private static boolean suivi(CharSequence p) {
        return p != null && (PKG.contentEquals(p) || PKG_CE.contentEquals(p));
    }
    private static final Pattern AMT = Pattern.compile("^-?\\d{1,3}(?:[\\s\\u00a0\\u202f]\\d{3})*,\\d{2}\\s*€$");
    private final Handler h = new Handler(Looper.getMainLooper());
    private final Runnable dump = () -> lire(false);
    private int captures = 0;

    /** Petite notification discrète (remplacée à chaque capture, disparaît toute seule) ; à défaut, un message. */
    private void prevenir(String titre, String texte) {
        // message bien visible à l'écran (la notification discrète passe souvent inaperçue)
        try {
            android.widget.Toast.makeText(this, "Capital · " + titre, android.widget.Toast.LENGTH_LONG).show();
        } catch (Throwable t) {
            // ignoré
        }
        try {
            android.app.NotificationManager nm = (android.app.NotificationManager) getSystemService(NOTIFICATION_SERVICE);
            if (nm == null || !nm.areNotificationsEnabled()) return;
            nm.createNotificationChannel(new android.app.NotificationChannel("fortuneo_capture", "Capture Fortuneo",
                    android.app.NotificationManager.IMPORTANCE_LOW));
            android.app.Notification n = new android.app.Notification.Builder(this, "fortuneo_capture")
                    .setSmallIcon(android.R.drawable.ic_menu_save)
                    .setContentTitle(titre)
                    .setContentText(texte)
                    .setTimeoutAfter(4000)
                    .setOnlyAlertOnce(true)
                    .build();
            nm.notify(7301, n);
        } catch (Throwable t) {
            try {
                android.widget.Toast.makeText(this, titre, android.widget.Toast.LENGTH_SHORT).show();
            } catch (Throwable t2) {
                // ignoré
            }
        }
    }

    /** Bouton d'accessibilité (la pastille « C ») : enregistre l écran Fortuneo affiché et prévient par une notification. */
    @Override
    protected void onServiceConnected() {
        super.onServiceConnected();
        try {
            getAccessibilityButtonController().registerAccessibilityButtonCallback(
                    new android.accessibilityservice.AccessibilityButtonController.AccessibilityButtonCallback() {
                        @Override
                        public void onClicked(android.accessibilityservice.AccessibilityButtonController c) {
                            h.removeCallbacks(dump);
                            int r = lire(true);
                            if (r == 0) {
                                prevenir("Appli bancaire introuvable", "Ouvre l'appli Fortuneo ou Caisse d'Épargne puis appuie sur le bouton.");
                            } else {
                                captures++;
                                String quoi = r == 2 ? "Comptes et soldes" : r == 3 ? "PEA et ses lignes" : r == 4 ? "Assurance-vie : détail"
                                        : r == 5 ? "Assurance-vie : supports" : r == 6 ? "Assurance-vie : historique" : r == 7 ? "Assurance-vie : un support" : r == 8 ? "Budget : catégories" : r == 9 ? "Mouvements du compte" : r == 10 ? "Informations du compte"
                                        : r == 20 ? "Caisse d'Épargne : comptes et soldes" : r == 21 ? "Caisse d'Épargne : opérations du compte" : r == 22 ? "Caisse d'Épargne : détails du compte" : "Écran gardé (non reconnu)";
                                prevenir("Capture " + captures + " : " + quoi, "Enregistré. Continue de capturer.");
                            }
                        }
                    });
        } catch (Throwable t) {
            // pas de bouton disponible sur cette version d'Android : la lecture automatique reste active
        }
    }

    @Override
    public void onAccessibilityEvent(AccessibilityEvent ev) {
        if (ev == null || !suivi(ev.getPackageName())) return;
        // on attend que l'écran se stabilise (0,8 s sans changement) avant de lire
        h.removeCallbacks(dump);
        h.postDelayed(dump, 800);
    }

    /** Lit l'écran Fortuneo affiché. Renvoie 0 : fenêtre introuvable, 1 : écran lu, 2 : liste de comptes enregistrée.
     *  manuel (bouton) : l'écran est aussi gardé dans le journal. */
    private int lire(boolean manuel) {
        try {
            AccessibilityNodeInfo root = getRootInActiveWindow();
            if (root == null || !suivi(root.getPackageName())) {
                // la fenêtre active est peut-être le menu du bouton : on cherche la fenêtre Fortuneo ou Caisse d'Épargne parmi toutes
                root = null;
                try {
                    for (android.view.accessibility.AccessibilityWindowInfo w : getWindows()) {
                        AccessibilityNodeInfo r = w.getRoot();
                        if (r != null && suivi(r.getPackageName())) {
                            root = r;
                            break;
                        }
                    }
                } catch (Throwable t) {
                    root = null;
                }
            }
            if (root == null) {
                statut("fenêtre Fortuneo / Caisse d'Épargne introuvable");
                return 0;
            }
            List<String> txt = new ArrayList<>();
            List<Integer> dep = new ArrayList<>();
            int[] n = {0};
            walk(root, txt, dep, 0, n);
            appli = PKG_CE.contentEquals(root.getPackageName()) ? "Caisse d'Épargne" : "Fortuneo";
            if (manuel) journal(txt, dep);
            if (PKG_CE.contentEquals(root.getPackageName())) {
                List<String> dec = new ArrayList<>();
                for (String x : txt) for (String y : x.split("\\n|, (?=\\S)")) if (!y.trim().isEmpty()) dec.add(y.trim());
                return lireCe(dec);
            }
            int det = detail(txt);
            if (det != 0) return det;
            JSONArray acc = extraire(txt, dep);
            if (acc == null) {
                statut("écran non reconnu (" + txt.size() + " textes)");
                return 1; // on garde la dernière lecture valable
            }
            JSONObject o = charger();
            o.put("at", maintenant());
            o.put("acc", acc);
            ecrire(o);
            statut("ok : " + acc.length() + " comptes");
            return 2;
        } catch (Throwable t) {
            // jamais de plantage : on ignore
            return 0;
        }
    }

    private static String maintenant() {
        SimpleDateFormat f = new SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US);
        f.setTimeZone(TimeZone.getTimeZone("UTC"));
        return f.format(new java.util.Date());
    }

    private JSONObject charger() {
        return charger("fortuneo_live");
    }

    private void ecrire(JSONObject o) throws Exception {
        ecrire(o, "fortuneo_live");
    }

    private JSONObject charger(String nom) {
        try {
            File f = new File(getFilesDir(), nom + ".json");
            if (f.exists()) return new JSONObject(new String(java.nio.file.Files.readAllBytes(f.toPath()), "UTF-8"));
        } catch (Throwable t) {
            // fichier illisible : on repart d'un fichier neuf
        }
        return new JSONObject();
    }

    private void ecrire(JSONObject o, String nom) throws Exception {
        File tmp = new File(getFilesDir(), nom + ".tmp");
        try (FileOutputStream fo = new FileOutputStream(tmp)) {
            fo.write(o.toString().getBytes("UTF-8"));
        }
        tmp.renameTo(new File(getFilesDir(), nom + ".json"));
    }

    /** Écrans Caisse d'Épargne : 20 = liste des comptes, 21 = un compte (solde, opérations), 22 = ses détails ; 1 = non reconnu. */
    private synchronized int lireCe(List<String> txt) throws Exception {
        java.util.Map<String, Object> c = CaisseParse.compte(txt);
        if (c != null) {
            JSONObject o = charger("ce_live");
            JSONObject all = o.optJSONObject("cpt");
            if (all == null) all = new JSONObject();
            String nom = String.valueOf(c.get("n"));
            JSONObject x = all.optJSONObject(nom);
            if (x == null) x = new JSONObject();
            x.put("v", c.get("v"));
            x.put("at", maintenant());
            if (c.containsKey("asOf")) x.put("asOf", c.get("asOf"));
            if (c.containsKey("avenir")) x.put("avenir", c.get("avenir"));
            if (c.containsKey("det")) {
                JSONObject d = x.optJSONObject("det");
                if (d == null) d = new JSONObject();
                for (java.util.Map.Entry<?, ?> e : ((java.util.Map<?, ?>) c.get("det")).entrySet()) d.put(String.valueOf(e.getKey()), e.getValue());
                x.put("det", d);
            }
            if (c.containsKey("up")) x.put("up", new JSONArray((List<?>) c.get("up")));
            if (c.containsKey("ops")) x.put("ops", fusion(x.optJSONArray("ops"), (List<?>) c.get("ops")));
            all.put(nom, x);
            o.put("cpt", all);
            o.put("at", maintenant());
            ecrire(o, "ce_live");
            statut("ok : Caisse d'Épargne " + nom);
            return c.containsKey("det") && !c.containsKey("ops") ? 22 : 21;
        }
        List<java.util.Map<String, Object>> l = CaisseParse.comptes(txt);
        if (l != null) {
            JSONObject o = charger("ce_live");
            JSONObject acc = o.optJSONObject("acc");
            if (acc == null) acc = new JSONObject();
            for (java.util.Map<String, Object> a : l) {
                JSONObject n = new JSONObject(a);
                n.put("at", maintenant());
                acc.put(String.valueOf(a.get("n")), n);
            }
            o.put("acc", acc);
            o.put("at", maintenant());
            ecrire(o, "ce_live");
            statut("ok : Caisse d'Épargne " + l.size() + " comptes");
            return 20;
        }
        StringBuilder deb = new StringBuilder();
        for (int i = 0; i < txt.size() && deb.length() < 220; i++) {
            String x = txt.get(i).replaceAll("[0-9]", "#");
            if (x.length() > 40) x = x.substring(0, 40) + "…";
            deb.append(i == 0 ? "" : " | ").append(x);
        }
        statut("Caisse d'Épargne : écran non reconnu (" + txt.size() + " textes) · " + deb);
        return 1;
    }

    /** Ajoute les opérations lues sans doublon ; une opération carte « en cours » est remplacée quand elle passe (même montant, 5 jours). */
    private static JSONArray fusion(JSONArray old, List<?> neuves) throws Exception {
        List<JSONObject> L = new ArrayList<>();
        if (old != null) for (int i = 0; i < old.length(); i++) L.add(old.getJSONObject(i));
        for (Object e : neuves) {
            JSONObject n = new JSONObject((java.util.Map<?, ?>) e);
            boolean deja = false;
            for (int i = 0; i < L.size(); i++) {
                JSONObject x = L.get(i);
                boolean meme = x.optDouble("a") == n.optDouble("a");
                if (meme && x.optString("d").equals(n.optString("d")) && x.optString("l").equals(n.optString("l"))) {
                    if (x.optBoolean("p") && !n.optBoolean("p")) L.set(i, n);
                    deja = true;
                    break;
                }
                if (meme && x.optBoolean("p") && !n.optBoolean("p") && Math.abs(jour(x.optString("d")) - jour(n.optString("d"))) <= 5) {
                    L.set(i, n);
                    deja = true;
                    break;
                }
            }
            if (!deja) L.add(n);
        }
        L.sort((a, b) -> b.optString("d").compareTo(a.optString("d")));
        JSONArray out = new JSONArray();
        for (int i = 0; i < Math.min(L.size(), 400); i++) out.put(L.get(i));
        return out;
    }

    private static long jour(String iso) {
        try {
            return java.time.LocalDate.parse(iso).toEpochDay();
        } catch (Throwable t) {
            return 0;
        }
    }

    /** Écrans détaillés : 3 = PEA, 4 = assurance-vie (détail), 5 = supports, 6 = historique ; 0 = pas reconnu. */
    private synchronized int detail(List<String> txt) throws Exception {
        java.util.Map<String, Object> p = FortuneoParse.pea(txt);
        if (p != null) {
            JSONObject o = charger();
            JSONObject n = new JSONObject(p);
            n.put("at", maintenant());
            o.put("pea", n);
            ecrire(o);
            statut("ok : PEA " + ((List<?>) p.get("pos")).size() + " lignes");
            return 3;
        }
        java.util.Map<String, Object> sd = FortuneoParse.avSupportDetail(txt);
        if (sd != null) {
            JSONObject o = charger();
            JSONObject a = o.optJSONObject("av");
            if (a == null) a = new JSONObject();
            JSONObject all = a.optJSONObject("sd");
            if (all == null) all = new JSONObject();
            all.put(String.valueOf(sd.get("n")), new JSONObject(sd));
            a.put("sd", all);
            a.put("sd_at", maintenant());
            o.put("av", a);
            ecrire(o);
            statut("ok : support " + sd.get("n"));
            return 7;
        }
        java.util.Map<String, Object> bu = FortuneoParse.budget(txt);
        if (bu != null) {
            JSONObject o = charger();
            JSONObject b = o.optJSONObject("bud");
            String cle = String.valueOf(bu.get("y"));
            JSONObject an = b == null ? null : b.optJSONObject(cle);
            if (b == null) b = new JSONObject();
            if (an == null) an = new JSONObject();
            JSONObject cats = an.optJSONObject("cats");
            if (cats == null) cats = new JSONObject();
            for (Object c : (List<?>) bu.get("cats")) {
                java.util.Map<?, ?> cm = (java.util.Map<?, ?>) c;
                cats.put(cm.get("n") + (((Number) cm.get("a")).doubleValue() < 0 ? " (sorties)" : " (entrées)"), new JSONObject((java.util.Map) cm));
            }
            an.put("cats", cats);
            if (bu.containsKey("in")) an.put("in", new JSONObject((java.util.Map) bu.get("in")));
            if (bu.containsKey("out")) an.put("out", new JSONObject((java.util.Map) bu.get("out")));
            an.put("at", maintenant());
            b.put(cle, an);
            o.put("bud", b);
            ecrire(o);
            statut("ok : budget " + cle);
            return 8;
        }
        java.util.Map<String, Object> ci = FortuneoParse.compteInfo(txt);
        if (ci != null) {
            JSONObject o = charger();
            JSONObject all = o.optJSONObject("info");
            if (all == null) all = new JSONObject();
            JSONObject n = new JSONObject(ci);
            n.put("at", maintenant());
            all.put(String.valueOf(ci.get("compte")), n);
            o.put("info", all);
            ecrire(o);
            statut("ok : infos " + ci.get("compte"));
        }
        java.util.Calendar cal = java.util.Calendar.getInstance();
        java.util.Map<String, Object> mv = FortuneoParse.mouvements(txt, cal.get(java.util.Calendar.YEAR), cal.get(java.util.Calendar.MONTH) + 1);
        if (mv != null) {
            JSONObject o = charger();
            JSONObject all = o.optJSONObject("mv");
            if (all == null) all = new JSONObject();
            String compte = String.valueOf(mv.get("compte"));
            JSONObject c = all.optJSONObject(compte);
            JSONArray ops = c == null ? new JSONArray() : c.optJSONArray("ops");
            if (ops == null) ops = new JSONArray();
            for (Object e : (List<?>) mv.get("ops")) {
                JSONObject n = new JSONObject((java.util.Map) e);
                boolean deja = false;
                for (int i = 0; i < ops.length(); i++) {
                    JSONObject x = ops.getJSONObject(i);
                    if (x.optString("d").equals(n.optString("d")) && x.optString("l").equals(n.optString("l")) && x.optDouble("a") == n.optDouble("a")) deja = true;
                }
                if (!deja) ops.put(n);
            }
            JSONObject nc = new JSONObject();
            nc.put("ops", ops);
            nc.put("at", maintenant());
            all.put(compte, nc);
            o.put("mv", all);
            ecrire(o);
            statut("ok : mouvements " + compte + " (" + ops.length() + ")");
            return 9;
        }
        if (ci != null) return 10;
        java.util.Map<String, Object> d = FortuneoParse.avDetail(txt);
        if (d != null) return av("detail", new JSONObject(d), 4);
        List<Object> s = FortuneoParse.avSupports(txt);
        if (s != null) return av("supports", new JSONArray(s), 5);
        List<Object> hi = FortuneoParse.avHist(txt);
        if (hi != null) return av("hist", new JSONArray(hi), 6);
        return 0;
    }

    private int av(String sous, Object valeur, int code) throws Exception {
        JSONObject o = charger();
        JSONObject a = o.optJSONObject("av");
        if (a == null) a = new JSONObject();
        a.put(sous, valeur);
        a.put(sous + "_at", maintenant());
        o.put("av", a);
        ecrire(o);
        statut("ok : assurance-vie " + sous);
        return code;
    }

    private String derniereSignature = "";

    /** Journal des écrans Fortuneo lus (texte seulement, longs numéros masqués), pour apprendre à lire PEA, actions, assurance-vie. */
    private String appli = "";

    private void journal(List<String> txt, List<Integer> dep) {
        try {
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < txt.size(); i++) {
                String t = txt.get(i).replaceAll("[0-9]{6,}", "######").replace('\n', ' ');
                sb.append(dep.get(i)).append('|').append(t).append('\n');
            }
            String sig = Integer.toString(sb.toString().hashCode());
            if (sig.equals(derniereSignature)) return;
            derniereSignature = sig;
            File dir = getExternalFilesDir(null);
            if (dir == null) dir = getFilesDir();
            File f = new File(dir, "fortuneo_ecrans.txt");
            if (f.length() > 400000) f.delete();
            try (FileOutputStream fo = new FileOutputStream(f, true)) {
                fo.write(("=== " + new java.util.Date() + " · " + txt.size() + " textes · " + appli + "\n" + sb).getBytes("UTF-8"));
            }
        } catch (Throwable t) {
            // ignoré
        }
    }

    /** Dernier résultat de lecture (sans aucun montant), pour comprendre en cas de problème. */
    private void statut(String s) {
        try {
            File dir = getExternalFilesDir(null);
            if (dir == null) dir = getFilesDir();
            try (FileOutputStream fo = new FileOutputStream(new File(dir, "fortuneo_statut.txt"))) {
                fo.write((new java.util.Date() + " : " + s + "\n").getBytes("UTF-8"));
            }
        } catch (Throwable t) {
            // ignoré
        }
    }

    /** Une ligne « nom du compte » suivie d'un montant, au niveau le plus profond de la liste. */
    private JSONArray extraire(List<String> txt, List<Integer> dep) throws Exception {
        int maxD = -1;
        for (int i = 0; i < txt.size(); i++)
            if (AMT.matcher(txt.get(i).trim()).matches() && dep.get(i) > maxD) maxD = dep.get(i);
        if (maxD < 1) return null;
        JSONArray out = new JSONArray();
        Set<String> vus = new HashSet<>();
        String nom = null;
        for (int i = 0; i < txt.size(); i++) {
            String s = txt.get(i).trim();
            int d = dep.get(i);
            if (AMT.matcher(s).matches()) {
                if (d == maxD && nom != null && vus.add(nom)) {
                    String num = s.replaceAll("[^0-9,\\-]", "").replace(',', '.');
                    JSONObject a = new JSONObject();
                    a.put("n", nom);
                    a.put("v", Double.parseDouble(num));
                    out.put(a);
                }
            } else if (d == maxD - 1 && !ignorable(s)) {
                nom = s;
            }
        }
        boolean ok = false;
        for (int i = 0; i < out.length(); i++) {
            String nm = out.getJSONObject(i).getString("n");
            if (nm.equals("PEA") || nm.equals("Compte courant")) ok = true;
        }
        return (out.length() >= 3 && ok) ? out : null;
    }

    private boolean ignorable(String s) {
        return s.isEmpty() || s.startsWith("M ") || s.startsWith("MME ") || s.startsWith("il y a")
                || s.equals(s.toUpperCase(Locale.FRANCE)) && s.contains("PARTICULIERS");
    }

    private void walk(AccessibilityNodeInfo node, List<String> txt, List<Integer> dep, int depth, int[] n) {
        if (node == null || depth > 40 || n[0] > 800) return;
        n[0]++;
        CharSequence t = node.getText();
        if ((t == null || t.length() == 0) && node.getContentDescription() != null && node.getPackageName() != null
                && PKG_CE.contentEquals(node.getPackageName())) t = node.getContentDescription();
        if (t != null && t.length() > 0) {
            txt.add(t.toString());
            dep.add(depth);
        }
        int c = node.getChildCount();
        for (int i = 0; i < c; i++) walk(node.getChild(i), txt, dep, depth + 1, n);
    }

    @Override
    public void onInterrupt() {
    }
}
