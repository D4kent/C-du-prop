package fr.aymeric.coupdebalai;

import android.app.ActivityManager;
import android.app.usage.StorageStatsManager;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.res.Configuration;
import android.location.LocationManager;
import android.os.BatteryManager;
import android.os.PowerManager;
import android.os.storage.StorageManager;
import android.provider.Settings;

import org.json.JSONObject;

/** Photo instantanée du téléphone : batterie, mémoire vive, température, stockage et réglages. */
class SystemInfo {
    static String run(Context c) {
        JSONObject o = new JSONObject();
        try {
            // ---------- Batterie ----------
            // ACTION_BATTERY_CHANGED est un « sticky broadcast » : on lit la dernière valeur sans s'abonner.
            Intent b = c.registerReceiver(null, new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
            BatteryManager bm = (BatteryManager) c.getSystemService(Context.BATTERY_SERVICE);
            JSONObject bat = new JSONObject();
            if (b != null) {
                int level = b.getIntExtra(BatteryManager.EXTRA_LEVEL, -1);
                int scale = b.getIntExtra(BatteryManager.EXTRA_SCALE, 100);
                bat.put("level", scale > 0 ? level * 100 / scale : level);
                bat.put("status", b.getIntExtra(BatteryManager.EXTRA_STATUS, 0));     // 2 = en charge, 5 = pleine
                bat.put("plugged", b.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0));   // 1 secteur, 2 USB, 4 sans fil
                bat.put("temp", b.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 0) / 10.0);
                bat.put("volt", b.getIntExtra(BatteryManager.EXTRA_VOLTAGE, 0));
                bat.put("health", b.getIntExtra(BatteryManager.EXTRA_HEALTH, 0));
                bat.put("tech", b.getStringExtra(BatteryManager.EXTRA_TECHNOLOGY));
                bat.put("cycles", b.getIntExtra("android.os.extra.CYCLE_COUNT", -1)); // Android 14+
            }
            bat.put("currentNow", bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CURRENT_NOW));   // µA
            bat.put("currentAvg", bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CURRENT_AVERAGE));
            bat.put("counter", bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CHARGE_COUNTER));   // µAh restants
            bat.put("toFull", bm.computeChargeTimeRemaining()); // ms, -1 si inconnu
            o.put("bat", bat);

            // ---------- Mémoire vive ----------
            ActivityManager am = (ActivityManager) c.getSystemService(Context.ACTIVITY_SERVICE);
            ActivityManager.MemoryInfo mi = new ActivityManager.MemoryInfo();
            am.getMemoryInfo(mi);
            JSONObject ram = new JSONObject();
            ram.put("total", mi.totalMem);
            ram.put("avail", mi.availMem);
            ram.put("low", mi.lowMemory);
            o.put("ram", ram);

            // ---------- Chauffe ----------
            PowerManager pm = (PowerManager) c.getSystemService(Context.POWER_SERVICE);
            o.put("thermal", pm.getCurrentThermalStatus()); // 0 normal … 6 arrêt
            float head = pm.getThermalHeadroom(10);         // 1.0 = limite de bridage
            o.put("headroom", Float.isNaN(head) ? -1 : head);
            o.put("saver", pm.isPowerSaveMode());

            // ---------- Stockage ----------
            StorageStatsManager ssm = (StorageStatsManager) c.getSystemService(Context.STORAGE_STATS_SERVICE);
            o.put("diskTotal", ssm.getTotalBytes(StorageManager.UUID_DEFAULT));
            o.put("diskFree", ssm.getFreeBytes(StorageManager.UUID_DEFAULT));

            // ---------- Réglages ----------
            JSONObject set = new JSONObject();
            set.put("autoBright", Settings.System.getInt(c.getContentResolver(), Settings.System.SCREEN_BRIGHTNESS_MODE, 0) == 1);
            set.put("timeout", Settings.System.getInt(c.getContentResolver(), Settings.System.SCREEN_OFF_TIMEOUT, 30000));
            int night = c.getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK;
            set.put("dark", night == Configuration.UI_MODE_NIGHT_YES);
            LocationManager lm = (LocationManager) c.getSystemService(Context.LOCATION_SERVICE);
            set.put("location", lm.isLocationEnabled());
            set.put("anim", Settings.Global.getFloat(c.getContentResolver(), Settings.Global.ANIMATOR_DURATION_SCALE, 1f));
            set.put("winAnim", Settings.Global.getFloat(c.getContentResolver(), Settings.Global.WINDOW_ANIMATION_SCALE, 1f));
            // Options pour les développeurs activées ? (nécessaires pour les animations et Shizuku)
            // Sur les Android récents ce réglage n'est pas toujours lisible : on croise plusieurs indices
            boolean dev = Settings.Global.getInt(c.getContentResolver(), Settings.Global.DEVELOPMENT_SETTINGS_ENABLED, 0) == 1
                    || Settings.Secure.getInt(c.getContentResolver(), "development_settings_enabled", 0) == 1
                    || Settings.Global.getInt(c.getContentResolver(), Settings.Global.ADB_ENABLED, 0) == 1;
            set.put("dev", dev);
            o.put("set", set);
        } catch (Exception e) {
            try { o.put("error", e.toString()); } catch (Exception ignored) {}
        }
        return o.toString();
    }

    /** Sans Shizuku : demande à Android de fermer les processus en arrière-plan de toutes les applis. */
    static long killBackground(Context c) {
        ActivityManager am = (ActivityManager) c.getSystemService(Context.ACTIVITY_SERVICE);
        ActivityManager.MemoryInfo before = new ActivityManager.MemoryInfo();
        am.getMemoryInfo(before);
        for (android.content.pm.ApplicationInfo ai : c.getPackageManager().getInstalledApplications(0)) {
            if (!ai.packageName.equals(c.getPackageName())) am.killBackgroundProcesses(ai.packageName);
        }
        try { Thread.sleep(800); } catch (InterruptedException ignored) {}
        ActivityManager.MemoryInfo after = new ActivityManager.MemoryInfo();
        am.getMemoryInfo(after);
        return Math.max(0, after.availMem - before.availMem);
    }
}
