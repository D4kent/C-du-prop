package fr.aymeric.coupdebalai;

import android.app.usage.StorageStats;
import android.app.usage.StorageStatsManager;
import android.app.usage.UsageStats;
import android.app.usage.UsageStatsManager;
import android.content.Context;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.drawable.Drawable;
import android.os.Process;
import android.util.Base64;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.util.List;
import java.util.Map;

/** Liste des applis avec leur taille, leur cache et leur dernière utilisation. */
class AppLister {
    static String run(Context c) throws Exception {
        PackageManager pm = c.getPackageManager();
        StorageStatsManager ssm = (StorageStatsManager) c.getSystemService(Context.STORAGE_STATS_SERVICE);
        UsageStatsManager usm = (UsageStatsManager) c.getSystemService(Context.USAGE_STATS_SERVICE);
        long now = System.currentTimeMillis();
        // Dernière utilisation de chaque appli sur l'année écoulée
        Map<String, UsageStats> usage = usm.queryAndAggregateUsageStats(now - 365L * 24 * 3600 * 1000, now);

        List<ApplicationInfo> list = pm.getInstalledApplications(0);
        JSONArray out = new JSONArray();
        for (ApplicationInfo ai : list) {
            if (ai.packageName.equals(c.getPackageName())) continue;
            boolean system = (ai.flags & ApplicationInfo.FLAG_SYSTEM) != 0;
            boolean updated = (ai.flags & ApplicationInfo.FLAG_UPDATED_SYSTEM_APP) != 0;
            boolean launchable = pm.getLaunchIntentForPackage(ai.packageName) != null;
            if (system && !updated && !launchable) continue; // composants internes d'Android : on les cache

            JSONObject o = new JSONObject();
            o.put("pkg", ai.packageName);
            o.put("name", String.valueOf(pm.getApplicationLabel(ai)));
            o.put("sys", system);
            try {
                StorageStats st = ssm.queryStatsForPackage(ai.storageUuid, ai.packageName, Process.myUserHandle());
                o.put("app", st.getAppBytes());
                o.put("data", st.getDataBytes());   // inclut le cache
                o.put("cache", st.getCacheBytes());
            } catch (Exception e) {
                o.put("app", 0); o.put("data", 0); o.put("cache", 0);
            }
            UsageStats u = usage.get(ai.packageName);
            o.put("last", u == null ? 0 : u.getLastTimeUsed());
            try {
                o.put("installed", pm.getPackageInfo(ai.packageName, 0).firstInstallTime);
            } catch (Exception e) { o.put("installed", 0); }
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
