package fr.aymeric.coupdebalai;

import android.content.Context;
import android.content.pm.PackageManager;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.lang.reflect.Method;
import java.util.HashSet;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import rikka.shizuku.Shizuku;

/**
 * Mode avancé : Shizuku donne à l'appli les mêmes droits qu'un ordinateur branché en « débogage ADB ».
 * On peut alors lancer des commandes système (vider tous les caches, forcer l'arrêt d'une appli…).
 */
class Shell {
    static final String SHIZUKU_PKG = "moe.shizuku.privileged.api";

    /** "absent" (pas installé), "stopped" (pas démarré), "denied" (pas autorisé) ou "ok". */
    static String state(Context c) {
        try {
            if (Shizuku.pingBinder()) {
                if (Shizuku.isPreV11()) return "denied";
                return Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED ? "ok" : "denied";
            }
        } catch (Throwable ignored) {}
        try {
            c.getPackageManager().getPackageInfo(SHIZUKU_PKG, 0);
            return "stopped";
        } catch (Exception e) { return "absent"; }
    }

    static boolean ready() {
        try { return Shizuku.pingBinder() && Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED; }
        catch (Throwable t) { return false; }
    }

    /**
     * Lance une commande avec les droits « shell ». Shizuku.newProcess est masquée dans la bibliothèque
     * (privée), on l'appelle donc par « réflexion » : on va chercher la méthode par son nom.
     */
    static String run(String cmd) throws Exception {
        if (!ready()) throw new IllegalStateException("Shizuku n'est pas connecté");
        Method m = Shizuku.class.getDeclaredMethod("newProcess", String[].class, String[].class, String.class);
        m.setAccessible(true);
        Process p = (Process) m.invoke(null, new String[]{"sh", "-c", cmd}, null, null);
        String out = read(p.getInputStream());
        String err = read(p.getErrorStream());
        int code = p.waitFor();
        if (code != 0 && out.isEmpty()) throw new Exception(err.isEmpty() ? "code " + code : err.trim());
        return out;
    }

    static String read(InputStream in) throws Exception {
        StringBuilder sb = new StringBuilder();
        try (BufferedReader r = new BufferedReader(new InputStreamReader(in))) {
            String l;
            while ((l = r.readLine()) != null) sb.append(l).append('\n');
        }
        return sb.toString();
    }

    /**
     * Consommation réelle par appli depuis la dernière charge complète, lue dans « dumpsys batterystats ».
     * Lignes cherchées :  « UID u0a234: 123.4 ( cpu=… ) »  et  « Capacity: 4355, Computed drain: … ».
     */
    static String batteryStats(Context c) throws Exception {
        String txt = run("dumpsys batterystats --charged | grep -E 'Capacity:|^ *UID '");
        PackageManager pm = c.getPackageManager();
        JSONObject o = new JSONObject();
        Matcher cap = Pattern.compile("Capacity: ?(\\d+).*?Computed drain: ?([\\d.]+)").matcher(txt);
        if (cap.find()) { o.put("capacity", Integer.parseInt(cap.group(1))); o.put("drain", Double.parseDouble(cap.group(2))); }
        Pattern line = Pattern.compile("^\\s*UID (?:u(\\d+)a(\\d+)|(\\d+)): ([\\d.]+)", Pattern.MULTILINE);
        Matcher m = line.matcher(txt);
        JSONArray apps = new JSONArray();
        Set<Integer> seen = new HashSet<>();
        while (m.find()) {
            int uid = m.group(3) != null ? Integer.parseInt(m.group(3))
                    : Integer.parseInt(m.group(1)) * 100000 + 10000 + Integer.parseInt(m.group(2));
            if (!seen.add(uid)) continue;
            double mah = Double.parseDouble(m.group(4));
            if (mah < 0.5) continue;
            JSONObject a = new JSONObject();
            a.put("uid", uid);
            a.put("mah", mah);
            String[] pk = pm.getPackagesForUid(uid);
            String name;
            if (uid < 10000) name = uid == 1000 ? "Système Android" : uid == 0 ? "Noyau (root)" : "Service système " + uid;
            else if (pk != null && pk.length > 0) {
                a.put("pkg", pk[0]);
                try { name = String.valueOf(pm.getApplicationLabel(pm.getApplicationInfo(pk[0], 0))); }
                catch (Exception e) { name = pk[0]; }
            } else name = "Appli désinstallée";
            a.put("name", name);
            apps.put(a);
        }
        o.put("apps", apps);
        return o.toString();
    }
}
