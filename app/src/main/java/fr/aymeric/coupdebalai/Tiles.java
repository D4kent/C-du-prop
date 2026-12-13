package fr.aymeric.coupdebalai;

import android.content.ContentResolver;
import android.content.SharedPreferences;
import android.provider.Settings;
import android.service.quicksettings.Tile;
import android.service.quicksettings.TileService;
import android.widget.Toast;

/**
 * Tuiles des Réglages rapides (le panneau qu'on tire du haut de l'écran).
 * Chaque tuile est une petite classe « TileService ». Les classes sont « imbriquées » (static class)
 * dans Tiles pour tout garder dans un seul fichier.
 */
public class Tiles {

    /** Base commune : une tuile = un état (allumé/éteint) + une action quand on touche. */
    public abstract static class Base extends TileService {
        abstract boolean isOn();
        abstract void toggle() throws Exception;

        ContentResolver cr() { return getContentResolver(); }
        SharedPreferences prefs() { return getSharedPreferences("tiles", MODE_PRIVATE); }

        @Override public void onStartListening() { refresh(); }

        @Override public void onClick() {
            try { toggle(); }
            catch (Exception e) {
                Toast.makeText(this, "Ouvre Coup de Balai › Tweaks avec Shizuku pour activer cette tuile", Toast.LENGTH_LONG).show();
            }
            refresh();
        }

        void refresh() {
            Tile t = getQsTile();
            if (t == null) return;
            boolean on;
            try { on = isOn(); } catch (Exception e) { on = false; }
            t.setState(on ? Tile.STATE_ACTIVE : Tile.STATE_INACTIVE);
            t.updateTile();
        }
    }

    /** Caféine : l'écran ne se met plus en veille (n'existe pas sur Pixel). */
    public static class Cafeine extends Base {
        static final int FOREVER = Integer.MAX_VALUE;
        boolean isOn() { return Settings.System.getInt(cr(), Settings.System.SCREEN_OFF_TIMEOUT, 30000) == FOREVER; }
        void toggle() {
            if (isOn()) {
                Settings.System.putInt(cr(), Settings.System.SCREEN_OFF_TIMEOUT, prefs().getInt("prev", 30000));
            } else {
                prefs().edit().putInt("prev", Settings.System.getInt(cr(), Settings.System.SCREEN_OFF_TIMEOUT, 30000)).apply();
                Settings.System.putInt(cr(), Settings.System.SCREEN_OFF_TIMEOUT, FOREVER);
            }
        }
    }

    /** Anti-pub : bascule le DNS privé AdGuard. */
    public static class AntiPub extends Base {
        boolean isOn() {
            return "hostname".equals(Settings.Global.getString(cr(), "private_dns_mode"))
                    && "dns.adguard-dns.com".equals(Settings.Global.getString(cr(), "private_dns_specifier"));
        }
        void toggle() {
            if (isOn()) Settings.Global.putString(cr(), "private_dns_mode", "opportunistic");
            else {
                Settings.Global.putString(cr(), "private_dns_specifier", "dns.adguard-dns.com");
                Settings.Global.putString(cr(), "private_dns_mode", "hostname");
            }
        }
    }

    /** Noir & blanc : tout l'écran en niveaux de gris (moins tentant, plus reposant). */
    public static class NoirBlanc extends Base {
        boolean isOn() {
            return Settings.Secure.getInt(cr(), "accessibility_display_daltonizer_enabled", 0) == 1
                    && Settings.Secure.getInt(cr(), "accessibility_display_daltonizer", -1) == 0;
        }
        void toggle() {
            boolean on = isOn();
            Settings.Secure.putInt(cr(), "accessibility_display_daltonizer", 0);
            Settings.Secure.putInt(cr(), "accessibility_display_daltonizer_enabled", on ? 0 : 1);
        }
    }

    /** Animations rapides : ×0,5 ou ×1 d'un geste. */
    public static class Anims extends Base {
        static final String[] KEYS = {"window_animation_scale", "transition_animation_scale", "animator_duration_scale"};
        boolean isOn() { return Settings.Global.getFloat(cr(), "animator_duration_scale", 1f) <= 0.5f; }
        void toggle() {
            String v = isOn() ? "1.0" : "0.5";
            for (String k : KEYS) Settings.Global.putString(cr(), k, v);
        }
    }
}
