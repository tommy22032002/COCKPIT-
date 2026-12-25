package fr.tom.cockpit;

import android.accessibilityservice.AccessibilityService;
import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityNodeInfo;

import java.io.File;
import java.io.FileOutputStream;
import java.util.ArrayList;
import java.util.List;

/**
 * Essai : quand tu ouvres l'appli Fortuneo, lit les textes affichés (soldes, comptes, PEA) SANS capture d'écran.
 * Ne regarde que l'appli Fortuneo (voir res/xml/fortuneo_access.xml). Rien ne sort du téléphone :
 * le dernier écran lu est écrit dans le dossier privé de l'appli (fortuneo_dump.txt).
 * Tu l'actives toi-même une seule fois : Réglages > Accessibilité > Capital · lecture Fortuneo.
 */
public class FortuneoReader extends AccessibilityService {
    private static final String PKG = "com.fortuneo.android";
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
            StringBuilder sb = new StringBuilder();
            sb.append("lu le ").append(new java.util.Date()).append('\n');
            if (root == null) {
                sb.append("(fenêtre illisible)\n");
            } else {
                List<String> out = new ArrayList<>();
                int[] n = {0};
                walk(root, out, 0, n);
                sb.append("noeuds=").append(n[0]).append(" textes=").append(out.size()).append('\n');
                for (String s : out) sb.append(s).append('\n');
            }
            File dir = getExternalFilesDir(null);
            if (dir == null) dir = getFilesDir();
            try (FileOutputStream f = new FileOutputStream(new File(dir, "fortuneo_dump.txt"))) {
                f.write(sb.toString().getBytes("UTF-8"));
            }
        } catch (Throwable t) {
            // jamais de plantage : on ignore
        }
    }

    private void walk(AccessibilityNodeInfo node, List<String> out, int depth, int[] n) {
        if (node == null || depth > 40 || n[0] > 800) return;
        n[0]++;
        CharSequence t = node.getText();
        CharSequence d = node.getContentDescription();
        if (t != null && t.length() > 0) out.add(depth + "|" + t);
        else if (d != null && d.length() > 0) out.add(depth + "|[desc] " + d);
        int c = node.getChildCount();
        for (int i = 0; i < c; i++) walk(node.getChild(i), out, depth + 1, n);
    }

    @Override
    public void onInterrupt() {
    }
}
