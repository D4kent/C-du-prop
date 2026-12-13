package fr.aymeric.coupdebalai;

import android.app.Activity;
import android.app.AppOpsManager;
import android.app.usage.StorageStatsManager;
import android.content.Intent;
import android.media.MediaScannerConnection;
import android.net.Uri;
import android.os.Bundle;
import android.os.Environment;
import android.os.Handler;
import android.os.Looper;
import android.os.Process;
import android.os.storage.StorageManager;
import android.provider.Settings;
import android.webkit.JavascriptInterface;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;

import org.json.JSONArray;
import rikka.shizuku.Shizuku;
import org.json.JSONObject;

import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Écran principal : une WebView qui affiche l'interface (assets/index.html).
 * Le JavaScript de la page parle au Java via l'objet « Android » (classe Bridge plus bas).
 */
public class MainActivity extends Activity {
    private WebView web;
    private final Handler ui = new Handler(Looper.getMainLooper());
    // Un seul fil d'exécution en arrière-plan : les analyses ne bloquent jamais l'écran.
    private final ExecutorService bg = Executors.newSingleThreadExecutor();
    private volatile String lastScan = "{}";
    private volatile String lastApps = "[]";
    private volatile boolean busy = false;
    // Plusieurs fils pour les commandes Shizuku : une longue compilation ne bloque pas le reste
    private final ExecutorService shellPool = Executors.newCachedThreadPool();
    private final Shizuku.OnRequestPermissionResultListener shizukuPerm = (code, res) -> js("window.onShizuku && onShizuku()");
    private final Shizuku.OnBinderReceivedListener shizukuUp = () -> js("window.onShizuku && onShizuku()");
    private final Shizuku.OnBinderDeadListener shizukuDown = () -> js("window.onShizuku && onShizuku()");

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        web = new WebView(this);
        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setAllowFileAccess(true); // pour afficher les miniatures des photos (file:///storage/...)
        s.setMediaPlaybackRequiresUserGesture(false);
        web.addJavascriptInterface(new Bridge(), "Android");
        web.setWebViewClient(new WebViewClient() {
            @Override
            public boolean shouldOverrideUrlLoading(WebView v, WebResourceRequest r) {
                return !"file".equals(r.getUrl().getScheme());
            }
        });
        setContentView(web);
        // On écoute Shizuku : démarrage, arrêt, réponse à la demande d'autorisation
        try {
            Shizuku.addBinderReceivedListenerSticky(shizukuUp);
            Shizuku.addBinderDeadListener(shizukuDown);
            Shizuku.addRequestPermissionResultListener(shizukuPerm);
        } catch (Throwable ignored) {}
        web.loadUrl("file:///android_asset/index.html");
    }

    @Override
    protected void onDestroy() {
        try {
            Shizuku.removeBinderReceivedListener(shizukuUp);
            Shizuku.removeBinderDeadListener(shizukuDown);
            Shizuku.removeRequestPermissionResultListener(shizukuPerm);
        } catch (Throwable ignored) {}
        super.onDestroy();
    }

    @Override
    protected void onResume() {
        super.onResume();
        js("window.onResumeApp && onResumeApp()");
    }

    @Override
    public void onRequestPermissionsResult(int code, String[] perms, int[] res) {
        // Autorisation des notifications accordée : on relance la vitesse internet pour qu'elle s'affiche
        if (code == 5 && AutoColor.prefs(this).getBoolean("speed_on", false)) {
            SpeedService.stop(this);
            SpeedService.start(this);
        }
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        if (intent != null && intent.hasExtra("cacheDone")) {
            int n = intent.getIntExtra("cacheDone", 0);
            int total = intent.getIntExtra("cacheTotal", 0);
            js("window.onCacheDone && onCacheDone(" + n + "," + total + ")");
        }
    }

    @Override
    public void onBackPressed() {
        web.evaluateJavascript("window.onBack ? onBack() : 0", r -> { if (!"1".equals(r)) finish(); });
    }

    /** Exécute du JavaScript dans la page, depuis n'importe quel fil. */
    void js(String code) {
        ui.post(() -> { if (web != null) web.evaluateJavascript(code, null); });
    }

    static String q(String s) { return JSONObject.quote(s); }

    /** Le vidage du cache passe maintenant par Shizuku, plus de service d'accessibilité. */
    boolean hasService() { return false; }

    boolean hasStorage() { return Environment.isExternalStorageManager(); }

    boolean hasUsage() {
        AppOpsManager ops = (AppOpsManager) getSystemService(APP_OPS_SERVICE);
        int mode = ops.unsafeCheckOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), getPackageName());
        return mode == AppOpsManager.MODE_ALLOWED;
    }

    void open(Intent i) {
        try { startActivity(i); } catch (Exception e) { js("toast('Impossible d\\'ouvrir cette page')"); }
    }

    /** Toutes les méthodes marquées @JavascriptInterface sont appelables depuis la page : Android.nom() */
    class Bridge {
        @JavascriptInterface
        public String perms() {
            try {
                JSONObject o = new JSONObject();
                o.put("storage", hasStorage());
                o.put("usage", hasUsage());
                o.put("access", false);
                o.put("auto", hasService());
                o.put("pkg", getPackageName());
                return o.toString();
            } catch (Exception e) { return "{}"; }
        }

        @JavascriptInterface
        public void askStorage() {
            try {
                startActivity(new Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
                        Uri.parse("package:" + getPackageName())));
            } catch (Exception e) {
                open(new Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION));
            }
        }

        @JavascriptInterface
        public void askUsage() {
            try {
                startActivity(new Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS,
                        Uri.parse("package:" + getPackageName())));
            } catch (Exception e) {
                open(new Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS));
            }
        }

        @JavascriptInterface
        public void askAccess() { open(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)); }

        /** Espace total / libre du téléphone, en octets. */
        @JavascriptInterface
        public String storage() {
            try {
                StorageStatsManager ssm = (StorageStatsManager) getSystemService(STORAGE_STATS_SERVICE);
                JSONObject o = new JSONObject();
                o.put("total", ssm.getTotalBytes(StorageManager.UUID_DEFAULT));
                o.put("free", ssm.getFreeBytes(StorageManager.UUID_DEFAULT));
                return o.toString();
            } catch (Exception e) {
                File d = Environment.getDataDirectory();
                return "{\"total\":" + d.getTotalSpace() + ",\"free\":" + d.getUsableSpace() + "}";
            }
        }

        @JavascriptInterface
        public void scan() {
            if (busy) return;
            busy = true;
            bg.execute(() -> {
                try {
                    File root = Environment.getExternalStorageDirectory();
                    lastScan = Scanner.run(root, msg -> js("onProgress(" + q(msg) + ")"));
                    js("onScanDone()");
                } catch (Throwable t) {
                    js("onError(" + q("Analyse interrompue : " + t.getMessage()) + ")");
                } finally { busy = false; }
            });
        }

        @JavascriptInterface
        public String scanResult() { return lastScan; }

        /** Supprime les chemins reçus (tableau JSON). Ne touche qu'au stockage partagé. */
        @JavascriptInterface
        public void delete(String json) {
            bg.execute(() -> {
                int n = 0; long bytes = 0;
                List<String> gone = new ArrayList<>();
                JSONArray done = new JSONArray();
                try {
                    String root = Environment.getExternalStorageDirectory().getCanonicalPath();
                    JSONArray a = new JSONArray(json);
                    for (int i = 0; i < a.length(); i++) {
                        File f = new File(a.getString(i));
                        String p = f.getCanonicalPath();
                        // Sécurité : jamais en dehors du stockage partagé, jamais Android/data ni obb
                        if (!p.startsWith(root + "/") || p.startsWith(root + "/Android/data")
                                || p.startsWith(root + "/Android/obb")) continue;
                        if (f.isDirectory()) {
                            if (Scanner.deleteEmptyTree(f)) { n++; done.put(a.getString(i)); }
                        } else {
                            long len = f.length();
                            if (f.delete()) { n++; bytes += len; gone.add(p); done.put(a.getString(i)); }
                        }
                        if (i % 50 == 0) js("onProgress(" + q("Suppression… " + i + " / " + a.length()) + ")");
                    }
                } catch (Exception ignored) {}
                // Prévient la galerie que ces fichiers n'existent plus
                if (!gone.isEmpty())
                    MediaScannerConnection.scanFile(MainActivity.this, gone.toArray(new String[0]), null, null);
                js("onDeleted(" + n + "," + bytes + "," + done + ")");
            });
        }

        @JavascriptInterface
        public void apps() {
            bg.execute(() -> {
                try {
                    lastApps = AppLister.run(MainActivity.this);
                    js("onAppsDone()");
                } catch (Throwable t) {
                    js("onError(" + q("Liste des applis impossible : " + t.getMessage()) + ")");
                }
            });
        }

        @JavascriptInterface
        public String appsResult() { return lastApps; }

        @JavascriptInterface
        public void openApp(String pkg) {
            open(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + pkg)));
        }

        @JavascriptInterface
        public void uninstall(String pkg) {
            open(new Intent(Intent.ACTION_DELETE, Uri.parse("package:" + pkg)));
        }

        // ================= Optimiser =================

        /** Batterie, mémoire, chauffe, stockage, réglages : appelé souvent, c'est rapide. */
        @JavascriptInterface
        public String sysInfo() { return SystemInfo.run(MainActivity.this); }

        /** Ouvre une page des Paramètres à partir de son nom d'action (ex. android.settings.DISPLAY_SETTINGS). */
        @JavascriptInterface
        public void openSetting(String action) { open(new Intent(action)); }

        /** Libère la mémoire vive sans Shizuku. Répond avec le nombre d'octets gagnés. */
        @JavascriptInterface
        public void killBg() {
            shellPool.execute(() -> {
                long gained = SystemInfo.killBackground(MainActivity.this);
                js("onKilled(" + gained + ")");
            });
        }

        // ================= Shizuku (mode avancé) =================

        @JavascriptInterface
        public String shizuku() { return Shell.state(MainActivity.this); }

        @JavascriptInterface
        public void shizukuAsk() {
            String st = Shell.state(MainActivity.this);
            if ("denied".equals(st)) {
                try { Shizuku.requestPermission(42); } catch (Throwable t) { js("toast('Shizuku ne répond pas')"); }
            } else if ("stopped".equals(st)) {
                Intent i = getPackageManager().getLaunchIntentForPackage(Shell.SHIZUKU_PKG);
                if (i != null) open(i);
            } else if ("absent".equals(st)) {
                try { startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse("market://details?id=" + Shell.SHIZUKU_PKG))); }
                catch (Exception e) { open(new Intent(Intent.ACTION_VIEW, Uri.parse("https://play.google.com/store/apps/details?id=" + Shell.SHIZUKU_PKG))); }
            }
        }

        /** Lance une commande système via Shizuku. La page reçoit onShell(id, réussi, texte). */
        @JavascriptInterface
        public void sh(String id, String cmd) {
            shellPool.execute(() -> {
                try {
                    String out = Shell.run(cmd);
                    js("onShell(" + q(id) + ",true," + q(out) + ")");
                } catch (Throwable t) {
                    String msg = t.getCause() != null ? t.getCause().toString() : t.getMessage();
                    js("onShell(" + q(id) + ",false," + q(String.valueOf(msg)) + ")");
                }
            });
        }

        /** Conso réelle par appli depuis la dernière charge (via Shizuku). */
        @JavascriptInterface
        public void batteryStats() {
            shellPool.execute(() -> {
                try { js("onBatStats(" + Shell.batteryStats(MainActivity.this) + ")"); }
                catch (Throwable t) { js("onBatStats(null)"); }
            });
        }
        // ================= Tweaks =================

        /** Lit un réglage système. ns = "global", "secure" ou "system". Renvoie null s'il n'existe pas. */
        @JavascriptInterface
        public String getSetting(String ns, String key) {
            try {
                android.content.ContentResolver r = getContentResolver();
                if ("global".equals(ns)) return Settings.Global.getString(r, key);
                if ("secure".equals(ns)) return Settings.Secure.getString(r, key);
                return Settings.System.getString(r, key);
            } catch (Throwable t) { return "__err__"; }
        }

        /** Écrit un réglage directement (marche si la permission WRITE_SECURE_SETTINGS a été accordée). */
        @JavascriptInterface
        public boolean putSetting(String ns, String key, String val) {
            try {
                android.content.ContentResolver r = getContentResolver();
                if ("global".equals(ns)) return Settings.Global.putString(r, key, val);
                if ("secure".equals(ns)) return Settings.Secure.putString(r, key, val);
                return Settings.System.putString(r, key, val);
            } catch (Throwable t) { return false; }
        }

        /** Vrai si l'appli a le droit permanent de modifier les réglages (même sans Shizuku démarré). */
        @JavascriptInterface
        public boolean canWriteSecure() {
            return checkSelfPermission(android.Manifest.permission.WRITE_SECURE_SETTINGS)
                    == android.content.pm.PackageManager.PERMISSION_GRANTED;
        }

        /** Fréquence d'affichage maximale de l'écran (ex. 120 Hz). */
        @JavascriptInterface
        public float maxHz() {
            float max = 60;
            for (android.view.Display.Mode m : getDisplay().getSupportedModes()) max = Math.max(max, m.getRefreshRate());
            return max;
        }

        /** Garde une petite valeur sur le téléphone (sauvegarde des réglages d'origine). */
        @JavascriptInterface
        public void store(String key, String val) {
            getSharedPreferences("tweaks", MODE_PRIVATE).edit().putString(key, val).apply();
        }

        @JavascriptInterface
        public String stored() {
            return new JSONObject(getSharedPreferences("tweaks", MODE_PRIVATE).getAll()).toString();
        }

        @JavascriptInterface
        public void unstore(String key) {
            getSharedPreferences("tweaks", MODE_PRIVATE).edit().remove(key).apply();
        }
        // ================= Exclusivités =================

        @JavascriptInterface
        public String autoColor() { return AutoColor.mode(MainActivity.this); }

        /** mode = "off", "random" (chaque jour), "time" (selon l'heure) ou "battery" (selon la batterie). */
        @JavascriptInterface
        public void setAutoColor(String mode) { AutoColor.setMode(MainActivity.this, mode); }

        @JavascriptInterface
        public boolean speedOn() { return AutoColor.prefs(MainActivity.this).getBoolean("speed_on", false); }

        /** Allume / éteint la vitesse internet dans la barre d'état. */
        @JavascriptInterface
        public void speed(boolean on) {
            AutoColor.prefs(MainActivity.this).edit().putBoolean("speed_on", on).apply();
            if (on) {
                if (android.os.Build.VERSION.SDK_INT >= 33 && checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS)
                        != android.content.pm.PackageManager.PERMISSION_GRANTED)
                    ui.post(() -> requestPermissions(new String[]{android.Manifest.permission.POST_NOTIFICATIONS}, 5));
                SpeedService.start(MainActivity.this);
            } else SpeedService.stop(MainActivity.this);
        }

        /** Propose d'ajouter une tuile dans les Réglages rapides (Android 13+). */
        @JavascriptInterface
        public void addTile(String name) {
            Class<?> cls; String label; int icon;
            switch (name) {
                case "cafe": cls = Tiles.Cafeine.class; label = "Caféine"; icon = R.drawable.ic_t_cafe; break;
                case "pub": cls = Tiles.AntiPub.class; label = "Anti-pub"; icon = R.drawable.ic_t_shield; break;
                case "bw": cls = Tiles.NoirBlanc.class; label = "Noir & blanc"; icon = R.drawable.ic_t_bw; break;
                default: cls = Tiles.Anims.class; label = "Animations rapides"; icon = R.drawable.ic_t_anim;
            }
            if (android.os.Build.VERSION.SDK_INT < 33) { js("toast('Ajoute-la à la main : tire le panneau › crayon ✏️')"); return; }
            android.app.StatusBarManager sbm = getSystemService(android.app.StatusBarManager.class);
            ui.post(() -> sbm.requestAddTileService(new android.content.ComponentName(MainActivity.this, cls), label,
                    android.graphics.drawable.Icon.createWithResource(MainActivity.this, icon), getMainExecutor(),
                    r -> js("toast(" + q(r == 2 ? "Tuile ajoutée ✓" : r == 1 ? "Tuile déjà présente" : r == 0 ? "Ajout annulé" : "Ajout impossible ici") + ")")));
        }
    }
}
