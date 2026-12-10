package fr.perso.meteo;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.net.Uri;
import android.util.Log;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;

/** Une fois par jour, regarde sur GitHub si une version plus recente de l'appli est publiee. */
final class Updates {
    static final String REPO = "thom69170/ma-meteo";
    private static final String CHANNEL = "mises_a_jour";
    private static final int ID = 400;
    private static final String CHECKED_AT = "maj_verifiee"; // ms
    private static final String NOTIFIED = "maj_annoncee";   // derniere version annoncee
    private static final long EVERY_MS = 20L * 3600 * 1000;

    private Updates() { }

    /** A appeler hors du fil principal. */
    static void checkIfDue(Context context) {
        SharedPreferences prefs = context.getSharedPreferences("etat", Context.MODE_PRIVATE);
        long now = System.currentTimeMillis();
        if (now - prefs.getLong(CHECKED_AT, 0) < EVERY_MS) return;
        try {
            JSONObject release = new JSONObject(get("https://api.github.com/repos/" + REPO + "/releases/latest"));
            prefs.edit().putLong(CHECKED_AT, now).apply();
            String remote = release.getString("tag_name");
            String local = context.getPackageManager().getPackageInfo(context.getPackageName(), 0).versionName;
            if (!Rules.isNewerVersion(remote, local) || remote.equals(prefs.getString(NOTIFIED, ""))) return;
            String link = release.getString("html_url");
            JSONArray assets = release.optJSONArray("assets");
            for (int i = 0; assets != null && i < assets.length(); i++) {
                JSONObject a = assets.getJSONObject(i);
                if (a.getString("name").endsWith(".apk")) link = a.getString("browser_download_url");
            }
            notify(context, remote.replaceFirst("^v", ""), link);
            prefs.edit().putString(NOTIFIED, remote).apply();
        } catch (Exception e) {
            Log.w("MaMeteo", "verification de mise a jour", e); // on reessaiera au prochain rafraichissement
        }
    }

    private static void notify(Context context, String version, String link) {
        NotificationManager nm = context.getSystemService(NotificationManager.class);
        nm.createNotificationChannel(new NotificationChannel(CHANNEL, "Mises à jour de l'appli",
                NotificationManager.IMPORTANCE_DEFAULT));
        Intent open = new Intent(Intent.ACTION_VIEW, Uri.parse(link)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        PendingIntent tap = PendingIntent.getActivity(context, ID, open,
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        nm.notify(ID, new Notification.Builder(context, CHANNEL).setSmallIcon(R.drawable.ic_stat)
                .setContentTitle("Mise à jour disponible : Ma Météo " + version)
                .setContentText("Touche pour télécharger, puis ouvre le fichier pour l'installer.")
                .setContentIntent(tap).setAutoCancel(true).build());
    }

    private static String get(String url) throws Exception {
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        c.setConnectTimeout(15000);
        c.setReadTimeout(15000);
        c.setRequestProperty("Accept", "application/vnd.github+json");
        c.setRequestProperty("User-Agent", "MaMeteo-Android");
        try (InputStream in = c.getInputStream()) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            for (int n; (n = in.read(buf)) > 0; ) out.write(buf, 0, n);
            return out.toString("UTF-8");
        } finally {
            c.disconnect();
        }
    }
}
