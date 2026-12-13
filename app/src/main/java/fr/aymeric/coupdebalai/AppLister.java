package fr.aymeric.coupdebalai;

import android.Manifest;
import android.app.usage.StorageStats;
import android.app.usage.StorageStatsManager;
import android.app.usage.UsageStats;
import android.app.usage.UsageStatsManager;
import android.content.Context;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.drawable.Drawable;
import android.os.PowerManager;
import android.os.Process;
import android.util.Base64;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.util.Calendar;
import java.util.List;
import java.util.Map;

/**
 * Liste des applis avec : taille, cache, dernière utilisation, temps d'écran du jour,
 * temps passé en arrière-plan (service de premier plan) et les « drapeaux » qui coûtent de la batterie.
 */
class AppLister {
    static String run(Context c) throws Exception {
        PackageManager pm = c.getPackageManager();
        StorageStatsManager ssm = (StorageStatsManager) c.getSystemService(Context.STORAGE_STATS_SERVICE);
        UsageStatsManager usm = (UsageStatsManager) c.getSystemService(Context.USAGE_STATS_SERVICE);
        PowerManager power = (PowerManager) c.getSystemService(Context.POWER_SERVICE);
        long now = System.currentTimeMillis();
        // Dernière utilisation de chaque appli sur l'année écoulée
        Map<String, UsageStats> year = usm.queryAndAggregateUsageStats(now - 365L * 24 * 3600 * 1000, now);
        // Utilisation depuis minuit
        Calendar cal = Calendar.getInstance();
        cal.set(Calendar.HOUR_OF_DAY, 0); cal.set(Calendar.MINUTE, 0); cal.set(Calendar.SECOND, 0);
        Map<String, UsageStats> today = usm.queryAndAggregateUsageStats(cal.getTimeInMillis(), now);

        // MATCH_DISABLED_COMPONENTS : on voit aussi les applis désactivées (pour pouvoir les réactiver)
        List<ApplicationInfo> list = pm.getInstalledApplications(PackageManager.MATCH_DISABLED_COMPONENTS);
        JSONArray out = new JSONArray();
        for (ApplicationInfo ai : list) {
            if (ai.packageName.equals(c.getPackageName())) continue;
            boolean system = (ai.flags & ApplicationInfo.FLAG_SYSTEM) != 0;
            boolean updated = (ai.flags & ApplicationInfo.FLAG_UPDATED_SYSTEM_APP) != 0;
            boolean launchable = pm.getLaunchIntentForPackage(ai.packageName) != null;
            if (system && !updated && !launchable && ai.enabled) continue; // composants internes d'Android : on les cache

            JSONObject o = new JSONObject();
            o.put("pkg", ai.packageName);
            o.put("name", String.valueOf(pm.getApplicationLabel(ai)));
            o.put("sys", system);
            o.put("off", !ai.enabled);
            try {
                StorageStats st = ssm.queryStatsForPackage(ai.storageUuid, ai.packageName, Process.myUserHandle());
                o.put("app", st.getAppBytes());
                o.put("data", st.getDataBytes());   // inclut le cache
                o.put("cache", st.getCacheBytes());
            } catch (Exception e) {
                o.put("app", 0); o.put("data", 0); o.put("cache", 0);
            }
            UsageStats u = year.get(ai.packageName);
            o.put("last", u == null ? 0 : u.getLastTimeUsed());
            UsageStats t = today.get(ai.packageName);
            o.put("fg", t == null ? 0 : t.getTotalTimeInForeground());          // temps à l'écran aujourd'hui
            o.put("fgs", t == null ? 0 : t.getTotalTimeForegroundServiceUsed()); // temps « actif en arrière-plan »
            // Exemptée d'optimisation batterie = peut tourner en arrière-plan sans limite
            o.put("bat", power.isIgnoringBatteryOptimizations(ai.packageName));
            o.put("loc", pm.checkPermission(Manifest.permission.ACCESS_BACKGROUND_LOCATION, ai.packageName)
                    == PackageManager.PERMISSION_GRANTED);
            boolean boot = false;
            try {
                PackageInfo pi = pm.getPackageInfo(ai.packageName, PackageManager.GET_PERMISSIONS);
                o.put("installed", pi.firstInstallTime);
                if (pi.requestedPermissions != null)
                    for (String p : pi.requestedPermissions)
                        if (Manifest.permission.RECEIVE_BOOT_COMPLETED.equals(p)) { boot = true; break; }
            } catch (Exception e) { o.put("installed", 0); }
            o.put("boot", boot); // se lance au démarrage du téléphone
            o.put("icon", icon(pm.getApplicationIcon(ai)));
            out.put(o);
        }
        return out.toString();
    }

    /** Icône convertie en petite image PNG (texte base64) pour l'afficher dans la page. */
    static String icon(Drawable d) {
        try {
            int s = 72;
            Bitmap b = Bitmap.createBitmap(s, s, Bitmap.Config.ARGB_8888);
            Canvas cv = new Canvas(b);
            d.setBounds(0, 0, s, s);
            d.draw(cv);
            ByteArrayOutputStream os = new ByteArrayOutputStream();
            b.compress(Bitmap.CompressFormat.PNG, 100, os);
            return "data:image/png;base64," + Base64.encodeToString(os.toByteArray(), Base64.NO_WRAP);
        } catch (Exception e) { return ""; }
    }
}
