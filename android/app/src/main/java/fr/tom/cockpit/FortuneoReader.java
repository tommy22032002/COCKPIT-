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
    private final Runnable dump = this::lire;

    @Override
    public void onAccessibilityEvent(AccessibilityEvent ev) {
        if (ev == null || ev.getPackageName() == null || !PKG.equals(ev.getPackageName().toString())) return;
        // on attend que l'écran se stabilise (0,8 s sans changement) avant de lire
        h.removeCallbacks(dump);
        h.postDelayed(dump, 800);
    }

    private void lire() {
        try {
            AccessibilityNodeInfo root = getRootInActiveWindow();
            if (root == null) return;
            List<String> txt = new ArrayList<>();
            List<Integer> dep = new ArrayList<>();
            int[] n = {0};
            walk(root, txt, dep, 0, n);
            JSONArray acc = extraire(txt, dep);
            if (acc == null) return; // écran sans liste de comptes : on garde la dernière lecture valable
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
        } catch (Throwable t) {
            // jamais de plantage : on ignore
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
