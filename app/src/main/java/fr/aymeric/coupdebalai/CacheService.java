package fr.aymeric.coupdebalai;

import android.accessibilityservice.AccessibilityService;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityNodeInfo;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Service d'accessibilité : Android interdit à une appli de vider le cache des autres.
 * Ce service fait donc ce que tu ferais à la main : pour chaque appli,
 * Paramètres › Infos de l'appli › « Stockage et cache » › « Vider le cache ».
 * Il ne fait rien tant qu'un nettoyage n'a pas été lancé depuis Coup de Balai.
 */
public class CacheService extends AccessibilityService {
    static CacheService inst;

    // Textes cherchés à l'écran (Pixel en français, puis en anglais au cas où)
    static final String[] STORAGE = {"Stockage et cache", "Storage & cache", "Storage and cache", "Stockage", "Storage"};
    static final String[] CLEAR = {"Vider le cache", "Effacer le cache", "Clear cache"};

    private final Handler h = new Handler(Looper.getMainLooper());
    private ArrayList<String> queue = new ArrayList<>();
    private int idx = 0, step = 0, tries = 0, cleaned = 0;
    private boolean running = false;
    private long appStart;

    static boolean isEnabled(Context c) {
        String s = Settings.Secure.getString(c.getContentResolver(), Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES);
        return s != null && s.contains(c.getPackageName() + "/");
    }

    static boolean start(List<String> pkgs) {
        CacheService s = inst;
        if (s == null || pkgs.isEmpty()) return false;
        s.h.post(() -> {
            s.queue = new ArrayList<>(pkgs);
            s.idx = 0; s.cleaned = 0; s.running = true;
            s.next();
        });
        return true;
    }

    @Override protected void onServiceConnected() { inst = this; }

    @Override public boolean onUnbind(Intent i) { inst = null; running = false; return super.onUnbind(i); }

    @Override public void onInterrupt() { }

    @Override
    public void onAccessibilityEvent(AccessibilityEvent e) {
        // Si tu reviens toi-même dans Coup de Balai pendant le nettoyage, on s'arrête.
        if (running && e != null && e.getEventType() == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED
                && getPackageName().contentEquals(e.getPackageName() == null ? "" : e.getPackageName())
                && System.currentTimeMillis() - appStart > 1500) {
            finishAll();
        }
    }

    /** Ouvre la page « Infos de l'appli » de l'appli suivante. */
    private void next() {
        h.removeCallbacksAndMessages(null);
        if (!running) return;
        if (idx >= queue.size()) { finishAll(); return; }
        step = 1; tries = 0;
        appStart = System.currentTimeMillis();
        Intent i = new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + queue.get(idx)));
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK | Intent.FLAG_ACTIVITY_NO_ANIMATION);
        try { startActivity(i); } catch (Exception ex) { idx++; h.postDelayed(this::next, 200); return; }
        h.postDelayed(this::tick, 600);
    }

    /** Regarde l'écran toutes les 350 ms et appuie au bon endroit. */
    private void tick() {
        if (!running) return;
        if (System.currentTimeMillis() - appStart > 9000) { idx++; next(); return; } // bloqué : appli suivante
        AccessibilityNodeInfo root = getRootInActiveWindow();
        if (root == null || root.getPackageName() == null
                || !root.getPackageName().toString().contains("settings")) {
            h.postDelayed(this::tick, 350);
            return;
        }
        if (step == 1) {
            AccessibilityNodeInfo n = find(root, STORAGE);
            if (n != null && click(n)) { step = 2; tries = 0; h.postDelayed(this::tick, 700); return; }
            // Pas visible : on fait défiler la page
            if (++tries % 3 == 0) scroll(root);
        } else if (step == 2) {
            AccessibilityNodeInfo n = find(root, CLEAR);
            if (n != null) {
                AccessibilityNodeInfo b = clickable(n);
                if (b != null && b.isEnabled() && n.isEnabled()) {
                    b.performAction(AccessibilityNodeInfo.ACTION_CLICK);
                    cleaned++;
                }
                // Bouton grisé = cache déjà vide. Dans les deux cas : appli suivante.
                idx++;
                h.postDelayed(this::next, 500);
                return;
            }
            if (++tries % 3 == 0) scroll(root);
        }
        h.postDelayed(this::tick, 350);
    }

    private void finishAll() {
        boolean was = running;
        running = false; step = 0;
        h.removeCallbacksAndMessages(null);
        if (!was) return;
        Intent i = new Intent(this, MainActivity.class);
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_REORDER_TO_FRONT);
        i.putExtra("cacheDone", cleaned);
        i.putExtra("cacheTotal", queue.size());
        h.postDelayed(() -> { try { startActivity(i); } catch (Exception ignored) {} }, 300);
    }

    /** Cherche un texte à l'écran, en préférant la correspondance exacte. */
    private static AccessibilityNodeInfo find(AccessibilityNodeInfo root, String[] texts) {
        for (String t : texts) {
            List<AccessibilityNodeInfo> l = root.findAccessibilityNodeInfosByText(t);
            if (l == null) continue;
            for (AccessibilityNodeInfo n : l) {
                CharSequence s = n.getText();
                if (s != null && s.toString().trim().toLowerCase(Locale.ROOT).equals(t.toLowerCase(Locale.ROOT))) return n;
            }
        }
        return null;
    }

    private static AccessibilityNodeInfo clickable(AccessibilityNodeInfo n) {
        while (n != null && !n.isClickable()) n = n.getParent();
        return n;
    }

    private static boolean click(AccessibilityNodeInfo n) {
        AccessibilityNodeInfo c = clickable(n);
        return c != null && c.performAction(AccessibilityNodeInfo.ACTION_CLICK);
    }

    private static void scroll(AccessibilityNodeInfo root) {
        ArrayDeque<AccessibilityNodeInfo> q = new ArrayDeque<>();
        q.add(root);
        while (!q.isEmpty()) {
            AccessibilityNodeInfo n = q.poll();
            if (n == null) continue;
            if (n.isScrollable()) { n.performAction(AccessibilityNodeInfo.ACTION_SCROLL_FORWARD); return; }
            for (int i = 0; i < n.getChildCount(); i++) q.add(n.getChild(i));
        }
    }
}
