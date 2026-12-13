package fr.aymeric.coupdebalai;

import android.app.AlarmManager;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.os.BatteryManager;
import android.provider.Settings;

import org.json.JSONObject;

import java.util.Calendar;
import java.util.Random;

/**
 * Couleur automatique (n'existe pas dans Android) : la couleur Material You change toute seule
 * chaque jour, selon l'heure ou selon le niveau de batterie.
 * C'est un BroadcastReceiver : un « récepteur » réveillé par une alarme toutes les 15 minutes
 * et au démarrage du téléphone.
 */
public class AutoColor extends BroadcastReceiver {
    static final String KEY = "theme_customization_overlay_packages";
    static final String ACTION = "fr.aymeric.coupdebalai.AUTOCOLOR";
    static final String[] PALETTE = {"0E7C66", "1A73E8", "6750A4", "B3261E", "E8710A", "F2B705",
            "00897B", "D81B60", "5D4037", "37474F", "8E24AA", "43A047", "0277BD", "C2185B", "FF7043", "7CB342"};

    @Override
    public void onReceive(Context c, Intent i) {
        String a = i.getAction();
        if (Intent.ACTION_BOOT_COMPLETED.equals(a) || Intent.ACTION_MY_PACKAGE_REPLACED.equals(a)) {
            schedule(c);
            if (prefs(c).getBoolean("speed_on", false)) SpeedService.start(c);
        }
        apply(c, false);
    }

    static SharedPreferences prefs(Context c) { return c.getSharedPreferences("auto", Context.MODE_PRIVATE); }

    static String mode(Context c) { return prefs(c).getString("mode", "off"); }

    static void setMode(Context c, String mode) {
        prefs(c).edit().putString("mode", mode).remove("last").apply();
        schedule(c);
        apply(c, true);
    }

    /** Programme (ou annule) l'alarme répétée toutes les 15 minutes. */
    static void schedule(Context c) {
        AlarmManager am = (AlarmManager) c.getSystemService(Context.ALARM_SERVICE);
        PendingIntent pi = PendingIntent.getBroadcast(c, 1, new Intent(c, AutoColor.class).setAction(ACTION),
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        am.cancel(pi);
        if (!"off".equals(mode(c)))
            am.setInexactRepeating(AlarmManager.RTC, System.currentTimeMillis() + AlarmManager.INTERVAL_FIFTEEN_MINUTES,
                    AlarmManager.INTERVAL_FIFTEEN_MINUTES, pi);
    }

    /** Choisit la couleur selon le mode. */
    static String pick(Context c, String mode) {
        Calendar now = Calendar.getInstance();
        switch (mode) {
            case "random": {
                // Même couleur toute la journée : la « graine » du hasard est la date du jour
                Random r = new Random(now.get(Calendar.YEAR) * 1000L + now.get(Calendar.DAY_OF_YEAR));
                return PALETTE[r.nextInt(PALETTE.length)];
            }
            case "time": {
                int h = now.get(Calendar.HOUR_OF_DAY);
                if (h >= 6 && h < 11) return "F2B705";   // matin : soleil
                if (h >= 11 && h < 17) return "1A73E8";  // journée : ciel bleu
                if (h >= 17 && h < 21) return "E8710A";  // soirée : coucher de soleil
                return "6750A4";                         // nuit : violet
            }
            case "battery": {
                Intent b = c.registerReceiver(null, new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
                int lvl = b == null ? 50 : b.getIntExtra(BatteryManager.EXTRA_LEVEL, 50) * 100
                        / Math.max(1, b.getIntExtra(BatteryManager.EXTRA_SCALE, 100));
                if (lvl > 60) return "43A047";
                if (lvl > 30) return "F2B705";
                if (lvl > 15) return "E8710A";
                return "B3261E";
            }
        }
        return null;
    }

    /** Applique la couleur, seulement si elle a changé (sinon l'écran « clignote » pour rien). */
    static void apply(Context c, boolean force) {
        String col = pick(c, mode(c));
        if (col == null) return;
        if (!force && col.equals(prefs(c).getString("last", ""))) return;
        try {
            String cur = Settings.Secure.getString(c.getContentResolver(), KEY);
            JSONObject o = cur == null || cur.isEmpty() ? new JSONObject() : new JSONObject(cur);
            o.put("android.theme.customization.color_source", "preset");
            o.put("android.theme.customization.system_palette", col);
            o.put("android.theme.customization.accent_color", col);
            if (!o.has("android.theme.customization.theme_style")) o.put("android.theme.customization.theme_style", "TONAL_SPOT");
            o.put("_applied_timestamp", System.currentTimeMillis());
            Settings.Secure.putString(c.getContentResolver(), KEY, o.toString());
            prefs(c).edit().putString("last", col).apply();
        } catch (Exception ignored) {}
    }
}
