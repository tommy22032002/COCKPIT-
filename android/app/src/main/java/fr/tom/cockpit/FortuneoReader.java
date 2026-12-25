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
    private static final Pattern AMT = Pattern.compile("^-?\\d{1,3}(?:[\\s\\u00a0\\u202f]\\d{3})*,\\d{2}\\s*€$");
    private final Handler h = new Handler(Looper.getMainLooper());
    private final Runnable dump = () -> lire(false);
    private int captures = 0;

    /** Petite notification discrète (remplacée à chaque capture, disparaît toute seule) ; à défaut, un message. */
    private void prevenir(String titre, String texte) {
        try {
            android.app.NotificationManager nm = (android.app.NotificationManager) getSystemService(NOTIFICATION_SERVICE);
            if (nm == null || !nm.areNotificationsEnabled()) {
                android.widget.Toast.makeText(this, titre, android.widget.Toast.LENGTH_SHORT).show();
                return;
            }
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
                                prevenir("Fortuneo introuvable", "Ouvre l'appli Fortuneo puis appuie sur le bouton.");
                            } else {
                                captures++;
                                prevenir("Écran enregistré (" + captures + ")",
                                        r == 2 ? "Comptes et soldes mis à jour. Continue de capturer." : "Tu peux continuer à capturer d'autres écrans.");
                            }
                        }
                    });
        } catch (Throwable t) {
            // pas de bouton disponible sur cette version d'Android : la lecture automatique reste active
        }
    }

    @Override
    public void onAccessibilityEvent(AccessibilityEvent ev) {
        if (ev == null || ev.getPackageName() == null || !PKG.equals(ev.getPackageName().toString())) return;
        // on attend que l'écran se stabilise (0,8 s sans changement) avant de lire
        h.removeCallbacks(dump);
        h.postDelayed(dump, 800);
    }

    /** Lit l'écran Fortuneo affiché. Renvoie 0 : fenêtre introuvable, 1 : écran lu, 2 : liste de comptes enregistrée.
     *  manuel (bouton) : l'écran est aussi gardé dans le journal. */
    private int lire(boolean manuel) {
        try {
            AccessibilityNodeInfo root = getRootInActiveWindow();
            if (root == null || root.getPackageName() == null || !PKG.equals(root.getPackageName().toString())) {
                // la fenêtre active est peut-être le menu du bouton : on cherche la fenêtre Fortuneo parmi toutes
                root = null;
                try {
                    for (android.view.accessibility.AccessibilityWindowInfo w : getWindows()) {
                        AccessibilityNodeInfo r = w.getRoot();
                        if (r != null && r.getPackageName() != null && PKG.equals(r.getPackageName().toString())) {
                            root = r;
                            break;
                        }
                    }
                } catch (Throwable t) {
                    root = null;
                }
            }
            if (root == null) {
                statut("fenêtre Fortuneo introuvable");
                return 0;
            }
            List<String> txt = new ArrayList<>();
            List<Integer> dep = new ArrayList<>();
            int[] n = {0};
            walk(root, txt, dep, 0, n);
            if (manuel) journal(txt, dep);
            JSONArray acc = extraire(txt, dep);
            if (acc == null) {
                statut("écran sans liste de comptes (" + txt.size() + " textes)");
                return 1; // on garde la dernière lecture valable
            }
            JSONObject o = new JSONObject();
            SimpleDateFormat f = new SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US);
            f.setTimeZone(TimeZone.getTimeZone("UTC"));
            o.put("at", f.format(new java.util.Date()));
            o.put("acc", acc);
            File tmp = new File(getFilesDir(), "fortuneo_live.tmp");
            try (FileOutputStream fo = new FileOutputStream(tmp)) {
                fo.write(o.toString().getBytes("UTF-8"));
            }
            tmp.renameTo(new File(getFilesDir(), "fortuneo_live.json"));
            statut("ok : " + acc.length() + " comptes");
            return 2;
        } catch (Throwable t) {
            // jamais de plantage : on ignore
            return 0;
        }
    }

    private String derniereSignature = "";

    /** Journal des écrans Fortuneo lus (texte seulement, longs numéros masqués), pour apprendre à lire PEA, actions, assurance-vie. */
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
                fo.write(("=== " + new java.util.Date() + " · " + txt.size() + " textes\n" + sb).getBytes("UTF-8"));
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
