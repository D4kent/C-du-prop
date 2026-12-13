package fr.aymeric.coupdebalai;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Typeface;
import android.graphics.drawable.Icon;
import android.net.TrafficStats;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.PowerManager;

import java.util.Locale;

/**
 * Vitesse internet dans la barre d'état (absent des Pixel).
 * Astuce : l'icône d'une notification peut être une image dessinée à la volée.
 * On dessine donc la vitesse en texte dans une petite image, mise à jour toutes les 1,5 s.
 */
public class SpeedService extends Service {
    static final String CH = "vitesse";
    static final int ID = 7;
    private final Handler h = new Handler(Looper.getMainLooper());
    private long lastBytes, lastTime;
    private NotificationManager nm;

    static void start(Context c) {
        try { c.startForegroundService(new Intent(c, SpeedService.class)); } catch (Exception ignored) {}
    }

    static void stop(Context c) { c.stopService(new Intent(c, SpeedService.class)); }

    @Override
    public void onCreate() {
        super.onCreate();
        nm = getSystemService(NotificationManager.class);
        NotificationChannel ch = new NotificationChannel(CH, "Vitesse internet", NotificationManager.IMPORTANCE_LOW);
        ch.setShowBadge(false);
        ch.setDescription("Affiche la vitesse de connexion dans la barre d'état");
        nm.createNotificationChannel(ch);
        lastBytes = TrafficStats.getTotalRxBytes() + TrafficStats.getTotalTxBytes();
        lastTime = System.currentTimeMillis();
        // Service « au premier plan » : Android le laisse tourner, en échange d'une notification visible
        startForeground(ID, build(0, 0), ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE);
        h.postDelayed(tick, 1500);
    }

    private long lastRx, lastTx;
    private final Runnable tick = new Runnable() {
        @Override public void run() {
            PowerManager pm = getSystemService(PowerManager.class);
            long rx = TrafficStats.getTotalRxBytes(), tx = TrafficStats.getTotalTxBytes(), t = System.currentTimeMillis();
            if (lastRx == 0) { lastRx = rx; lastTx = tx; }
            double sec = Math.max(0.5, (t - lastTime) / 1000.0);
            long down = (long) ((rx - lastRx) / sec), up = (long) ((tx - lastTx) / sec);
            lastRx = rx; lastTx = tx; lastTime = t;
            // Écran éteint : on ne redessine pas, pour économiser la batterie
            if (pm.isInteractive()) nm.notify(ID, build(down, up));
            h.postDelayed(this, pm.isInteractive() ? 1500 : 5000);
        }
    };

    static String human(long b) {
        if (b < 1024) return b + " o/s";
        if (b < 1024 * 1024) return Math.round(b / 1024.0) + " Ko/s";
        return String.format(Locale.FRANCE, "%.1f Mo/s", b / 1048576.0);
    }

    /** Dessine la vitesse (descendante, la plus parlante) sur deux lignes dans une icône 96×96. */
    Icon icon(long b) {
        String num, unit;
        if (b < 1024 * 1024) { num = String.valueOf(Math.round(b / 1024.0)); unit = "Ko/s"; }
        else { double m = b / 1048576.0; num = m < 10 ? String.format(Locale.FRANCE, "%.1f", m) : String.valueOf(Math.round(m)); unit = "Mo/s"; }
        Bitmap bmp = Bitmap.createBitmap(96, 96, Bitmap.Config.ARGB_8888);
        Canvas cv = new Canvas(bmp);
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        p.setColor(Color.WHITE);
        p.setTextAlign(Paint.Align.CENTER);
        p.setTypeface(Typeface.create(Typeface.DEFAULT, Typeface.BOLD));
        p.setTextSize(num.length() > 3 ? 44 : 56);
        cv.drawText(num, 48, 52, p);
        p.setTextSize(34);
        p.setTypeface(Typeface.DEFAULT);
        cv.drawText(unit, 48, 90, p);
        return Icon.createWithBitmap(bmp);
    }

    Notification build(long down, long up) {
        PendingIntent open = PendingIntent.getActivity(this, 0, new Intent(this, MainActivity.class),
                PendingIntent.FLAG_IMMUTABLE);
        return new Notification.Builder(this, CH)
                .setSmallIcon(icon(down))
                .setContentTitle("↓ " + human(down) + "   ↑ " + human(up))
                .setContentText("Vitesse internet · Coup de Balai")
                .setOngoing(true).setOnlyAlertOnce(true).setShowWhen(false)
                .setVisibility(Notification.VISIBILITY_PUBLIC)
                .setContentIntent(open)
                .build();
    }

    @Override public int onStartCommand(Intent i, int f, int id) { return START_STICKY; }

    @Override public void onDestroy() { h.removeCallbacks(tick); super.onDestroy(); }

    @Override public IBinder onBind(Intent i) { return null; }
}
