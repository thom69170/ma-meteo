package fr.perso.meteo;

import android.Manifest;
import android.app.AlarmManager;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.content.pm.ServiceInfo;
import android.location.Location;
import android.location.LocationListener;
import android.location.LocationManager;
import android.media.AudioAttributes;
import android.media.AudioManager;
import android.speech.tts.TextToSpeech;
import android.speech.tts.UtteranceProgressListener;
import android.net.Uri;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.PowerManager;
import android.os.SystemClock;
import android.util.Log;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Suit la position, actualise la meteo toutes les 10 minutes et envoie les alertes. */
public class WeatherService extends Service {
    static final String ACTION_UPDATED = "fr.perso.meteo.UPDATED";
    static final String ACTION_REFRESH = "fr.perso.meteo.REFRESH";
    private static final String TAG = "MaMeteo";
    private static final long PERIOD_MS = 10 * 60 * 1000;
    private static final float MOVE_METERS = 2000;
    private static final int ONGOING_ID = 1;
    private static final String CHANNEL_ONGOING = "suivi";
    // Le son d'un canal ne change plus apres sa creation : nouveaux identifiants pour les nouveaux sons.
    private static final String CHANNEL_VIGILANCE = "vigilance_son";
    private static final String CHANNEL_AIR = "air_pollens_son";
    private static final String CHANNEL_RAIN = "pluie_gouttes";
    private static final int RAIN_ID = 10;
    private static final String CHANNEL_EVENING = "soir_son";
    static final int EVENING_ID = 300;
    private static final String CHANNEL_TREND = "tendances";
    private static final int TREND_ID = 310;
    private static final int TREND_HOUR = 18;
    static final String EVENING_TIME = "soir_minutes"; // minutes depuis minuit, -1 : desactivee
    static final String EVENING_DONE = "soir_fait";    // jour du dernier examen
    static final String EVENING_CITY = "soir_ville";   // {name, lat, lon} ; absente : la ou je suis

    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private final Handler main = new Handler(Looper.getMainLooper());
    private LocationManager locations;
    private Location lastFix;          // derniere position connue
    private Location lastFetched;      // position de la derniere actualisation reussie
    private long lastAttemptMs;
    private boolean busy;
    private boolean listening;
    private boolean foreground;

    private final LocationListener listener = new LocationListener() {
        @Override public void onLocationChanged(Location location) {
            if (!accept(location)) return;
            boolean moved = lastFetched == null || lastFix.distanceTo(lastFetched) > MOVE_METERS;
            if (moved && SystemClock.elapsedRealtime() - lastAttemptMs > 60000) fetch();
        }
        @Override public void onProviderEnabled(String provider) { }
        @Override public void onProviderDisabled(String provider) { }
    };

    static boolean hasLocationPermission(Context context) {
        return context.checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION)
                == PackageManager.PERMISSION_GRANTED;
    }

    static void start(Context context) {
        if (!hasLocationPermission(context)) return;
        try {
            context.startForegroundService(new Intent(context, WeatherService.class).setAction(ACTION_REFRESH));
        } catch (RuntimeException e) {
            Log.w(TAG, "demarrage refuse", e);
        }
    }

    static SharedPreferences prefs(Context context) {
        return context.getSharedPreferences("meteo", MODE_PRIVATE);
    }

    /** Canal d'alerte avec son propre son (res/raw) et sa vibration. */
    private static NotificationChannel soundChannel(Context context, String id, String name, String sound, long[] buzz) {
        NotificationChannel channel = new NotificationChannel(id, name, NotificationManager.IMPORTANCE_HIGH);
        channel.setSound(Uri.parse("android.resource://" + context.getPackageName() + "/raw/" + sound),
                new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_NOTIFICATION)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build());
        channel.enableVibration(true);
        channel.setVibrationPattern(buzz);
        return channel;
    }

    /** Canal a part pour la pluie : son de gouttes et vibration, reglables dans Android. */
    private static void createRainChannel(Context context) {
        NotificationChannel rain = new NotificationChannel(CHANNEL_RAIN, "Pluie dans l'heure",
                NotificationManager.IMPORTANCE_HIGH);
        Uri sound = Uri.parse("android.resource://" + context.getPackageName() + "/raw/gouttes");
        rain.setSound(sound, new AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_NOTIFICATION)
                .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build());
        rain.enableVibration(true);
        rain.setVibrationPattern(new long[]{0, 250, 150, 250});
        context.getSystemService(NotificationManager.class).deleteNotificationChannel("pluie");
        context.getSystemService(NotificationManager.class).createNotificationChannel(rain);
    }

    static void notifyRain(Context context, String title, String text) {
        createRainChannel(context);
        context.getSystemService(NotificationManager.class).notify(RAIN_ID,
                new Notification.Builder(context, CHANNEL_RAIN).setSmallIcon(R.drawable.ic_stat)
                        .setContentTitle(title).setContentText(text)
                        .setContentIntent(PendingIntent.getActivity(context, 1,
                                new Intent(context, MainActivity.class), PendingIntent.FLAG_IMMUTABLE))
                        .setAutoCancel(true).build());
    }

    /**
     * Lit la phrase a voix haute apres le son de gouttes, seulement en mode sonnerie normal
     * et hors "Ne pas deranger".
     */
    static void speak(Context context, String speech) {
        AudioManager audio = context.getSystemService(AudioManager.class);
        NotificationManager nm = context.getSystemService(NotificationManager.class);
        if (audio.getRingerMode() != AudioManager.RINGER_MODE_NORMAL
                || nm.getCurrentInterruptionFilter() > NotificationManager.INTERRUPTION_FILTER_ALL) return;
        TextToSpeech[] holder = new TextToSpeech[1];
        holder[0] = new TextToSpeech(context.getApplicationContext(), status -> {
            TextToSpeech tts = holder[0];
            if (status != TextToSpeech.SUCCESS) {
                tts.shutdown();
                return;
            }
            tts.setLanguage(java.util.Locale.FRANCE);
            tts.setAudioAttributes(new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_NOTIFICATION)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build());
            tts.setOnUtteranceProgressListener(new UtteranceProgressListener() {
                @Override public void onStart(String id) { }
                @Override public void onDone(String id) {
                    if ("pluie".equals(id)) tts.shutdown();
                }
                @Override public void onError(String id) {
                    tts.shutdown();
                }
            });
            tts.playSilentUtterance(1500, TextToSpeech.QUEUE_FLUSH, "pause"); // laisser finir les gouttes
            tts.speak(speech, TextToSpeech.QUEUE_ADD, null, "pluie");
        });
    }

    /** Heure de l'alerte neige et gel, en minutes depuis minuit ; 20 h par defaut. */
    static int eveningMinutes(Context context) {
        return prefs(context).getInt(EVENING_TIME, 20 * 60);
    }

    /** Ville choisie pour l'alerte neige et gel, ou null pour suivre la position. */
    static JSONObject eveningCity(Context context) {
        String city = prefs(context).getString(EVENING_CITY, null);
        try {
            return city == null ? null : new JSONObject(city);
        } catch (org.json.JSONException e) {
            return null;
        }
    }

    private boolean eveningDueNow() {
        java.time.LocalTime clock = java.time.LocalTime.now();
        return Rules.eveningDue(clock.getHour() * 60 + clock.getMinute(), eveningMinutes(this),
                java.time.LocalDate.now().toEpochDay(), prefs(this).getLong(EVENING_DONE, -1));
    }

    /** Ajoute les previsions de la ville choisie quand l'alerte est a examiner. Hors du fil principal. */
    private void addEveningForecast(JSONObject data) {
        JSONObject city = eveningCity(this);
        if (city == null || !eveningDueNow()) return;
        try {
            JSONArray hours = MeteoApi.hours(city.getDouble("lat"), city.getDouble("lon"));
            data.put("soir", new JSONObject().put("ville", city.toString()).put("heures", hours));
        } catch (java.io.IOException | org.json.JSONException e) {
            Log.w(TAG, "ville de l'alerte injoignable : " + e.getClass().getSimpleName());
        }
    }

    static JSONObject lastData(Context context) {
        String data = prefs(context).getString("data", null);
        try {
            return data == null ? null : new JSONObject(data);
        } catch (org.json.JSONException e) {
            return null;
        }
    }

    @Override public IBinder onBind(Intent intent) {
        return null;
    }

    @Override public void onCreate() {
        super.onCreate();
        locations = getSystemService(LocationManager.class);
        NotificationManager nm = getSystemService(NotificationManager.class);
        NotificationChannel ongoing = new NotificationChannel(CHANNEL_ONGOING, "Suivi de ta position (silencieux)",
                NotificationManager.IMPORTANCE_LOW);
        ongoing.setShowBadge(false);
        nm.deleteNotificationChannel("meteo");
        nm.deleteNotificationChannel("meteo_ecran");
        nm.createNotificationChannel(ongoing);
        nm.deleteNotificationChannel("alertes");
        nm.deleteNotificationChannel("soir");
        nm.createNotificationChannel(new NotificationChannel(CHANNEL_TREND, "Tendances des prochains jours",
                NotificationManager.IMPORTANCE_DEFAULT));
        nm.createNotificationChannel(soundChannel(this, CHANNEL_VIGILANCE, "Vigilance orange et rouge", "vigilance",
                new long[]{0, 400, 200, 400, 200, 400}));
        nm.createNotificationChannel(soundChannel(this, CHANNEL_AIR, "Qualité de l'air et pollens", "air",
                new long[]{0, 200, 150, 200}));
        createRainChannel(this);
        nm.createNotificationChannel(soundChannel(this, CHANNEL_EVENING, "Neige et gel, la veille au soir", "gel",
                new long[]{0, 150, 100, 150, 100, 300}));
    }

    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        // Chaque envoi, meme silencieux, peut faire vibrer une montre : la notification
        // obligatoire du suivi n'est envoyee qu'une fois, au demarrage du service.
        if (!foreground) {
            try {
                startForeground(ONGOING_ID, ongoing(), ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION);
                foreground = true;
            } catch (RuntimeException e) {
                Log.w(TAG, "premier plan refuse", e);
                stopSelf();
                return START_NOT_STICKY;
            }
        }
        listen();
        scheduleNext();
        refresh();
        return START_STICKY;
    }

    @Override public void onDestroy() {
        if (listening) locations.removeUpdates(listener);
        worker.shutdown();
        super.onDestroy();
    }

    private void listen() {
        if (listening || !hasLocationPermission(this)) return;
        // Le GPS est ce qui coute le plus : il n'est ecoute que s'il n'y a pas de position par le reseau.
        boolean network = locations.getProviders(false).contains(LocationManager.NETWORK_PROVIDER);
        for (String provider : locations.getProviders(false)) {
            if (provider.equals(LocationManager.PASSIVE_PROVIDER)
                    || provider.equals(LocationManager.NETWORK_PROVIDER)
                    || (!network && provider.equals(LocationManager.GPS_PROVIDER))) {
                try {
                    locations.requestLocationUpdates(provider, 10 * 60 * 1000, 500, listener, Looper.getMainLooper());
                    listening = true;
                } catch (SecurityException | IllegalArgumentException e) {
                    Log.w(TAG, "position " + provider, e);
                }
            }
        }
    }

    private void scheduleNext() {
        PendingIntent again = PendingIntent.getForegroundService(this, 2,
                new Intent(this, WeatherService.class).setAction(ACTION_REFRESH),
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        long delay = Rules.nextDelayMs(PERIOD_MS, java.time.LocalTime.now().toSecondOfDay(), eveningMinutes(this));
        getSystemService(AlarmManager.class).setAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP,
                SystemClock.elapsedRealtime() + delay, again);
    }

    /** Garde la position la plus recente, sauf si elle est nettement moins precise que la precedente. */
    private boolean accept(Location candidate) {
        if (candidate == null) return false;
        if (lastFix != null) {
            long age = candidate.getElapsedRealtimeNanos() - lastFix.getElapsedRealtimeNanos();
            if (age < 0) return false;
            if (candidate.getAccuracy() > 3000 && age < 5L * 60 * 1_000_000_000L) return false;
        }
        lastFix = candidate;
        return true;
    }

    /** Demande une position fraiche puis actualise ; a defaut, reprend la derniere connue. */
    private void refresh() {
        if (!hasLocationPermission(this)) return;
        for (String provider : locations.getProviders(true)) {
            try {
                accept(locations.getLastKnownLocation(provider));
            } catch (SecurityException ignored) {
            }
        }
        if (lastFix != null && lastFix.getAccuracy() <= 1000
                && SystemClock.elapsedRealtimeNanos() - lastFix.getElapsedRealtimeNanos() < 5L * 60 * 1_000_000_000L) {
            fetch();
            return;
        }
        String provider = null;
        if (Build.VERSION.SDK_INT >= 31 && locations.isProviderEnabled(LocationManager.FUSED_PROVIDER)) {
            provider = LocationManager.FUSED_PROVIDER;
        } else if (locations.isProviderEnabled(LocationManager.NETWORK_PROVIDER)) {
            provider = LocationManager.NETWORK_PROVIDER;
        } else if (locations.isProviderEnabled(LocationManager.GPS_PROVIDER)) {
            provider = LocationManager.GPS_PROVIDER;
        }
        if (provider == null) {
            fetch();
            return;
        }
        locateThenFetch(provider, wakeLock());
    }

    /** Un relevé ; si rien de recent n'arrive par le reseau, un seul essai au GPS. */
    private void locateThenFetch(String provider, PowerManager.WakeLock lock) {
        try {
            locations.getCurrentLocation(provider, null, getMainExecutor(), location -> {
                accept(location);
                boolean stale = lastFix == null
                        || SystemClock.elapsedRealtimeNanos() - lastFix.getElapsedRealtimeNanos() > 30L * 60 * 1_000_000_000L;
                if (stale && !provider.equals(LocationManager.GPS_PROVIDER)
                        && locations.isProviderEnabled(LocationManager.GPS_PROVIDER)) {
                    locateThenFetch(LocationManager.GPS_PROVIDER, lock);
                    return;
                }
                fetch();
                if (lock.isHeld()) lock.release();
            });
        } catch (SecurityException e) {
            Log.w(TAG, "position", e);
        }
    }

    private PowerManager.WakeLock wakeLock() {
        PowerManager.WakeLock lock = getSystemService(PowerManager.class)
                .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "meteo:actualisation");
        lock.acquire(60000);
        return lock;
    }

    private void fetch() {
        if (busy || worker.isShutdown()) return;
        if (lastFix == null) {
            publishError("Position indisponible. Vérifie que la localisation est activée.");
            return;
        }
        busy = true;
        lastAttemptMs = SystemClock.elapsedRealtime();
        final Location at = new Location(lastFix);
        final PowerManager.WakeLock lock = wakeLock();
        worker.execute(() -> {
            try {
                JSONObject data = MeteoApi.fetch(at.getLatitude(), at.getLongitude());
                addEveningForecast(data);
                Updates.checkIfDue(WeatherService.this);
                main.post(() -> {
                    busy = false;
                    lastFetched = at;
                    publish(data);
                });
            } catch (Exception e) {
                // Ne jamais journaliser l'URL : elle contient la position.
                Log.w(TAG, "actualisation impossible : " + e.getClass().getSimpleName());
                main.post(() -> {
                    busy = false;
                    publishError("Météo-France injoignable. Nouvel essai dans quelques minutes.");
                });
            } finally {
                if (lock.isHeld()) lock.release();
            }
        });
    }

    private void publishError(String message) {
        prefs(this).edit().putString("error", message).apply();
        Cards.updateWidgets(this, lastData(this));
        sendBroadcast(new Intent(ACTION_UPDATED).setPackage(getPackageName()));
    }

    private void publish(JSONObject data) {
        try {
            long now = System.currentTimeMillis() / 1000;
            JSONObject forecast = data.getJSONObject("forecast");
            String city = forecast.getJSONObject("position").optString("name", "Ma position");

            Map<String, Long> state = loadState();
            JSONObject rain = data.optJSONObject("rain");
            if (rain != null) {
                JSONArray slots = rain.getJSONArray("forecast");
                long[] times = new long[slots.length()];
                int[] levels = new int[slots.length()];
                for (int i = 0; i < slots.length(); i++) {
                    times[i] = slots.getJSONObject(i).getLong("dt");
                    levels[i] = slots.getJSONObject(i).optInt("rain");
                }
                int minutes = Rules.minutesUntilRain(now, times, levels);
                int level = Rules.rainIntensity(now, times, levels, 3600);
                String text = Rules.rainKind(level) + (minutes == 0 ? " en cours" : " dans environ " + minutes + " min");
                if (Rules.shouldAlertRain(state, now, minutes)) {
                    notifyRain(this, text, city);
                    speak(this, Rules.rainSpeech(minutes, level));
                }
            }
            JSONObject warning = data.optJSONObject("warning");
            if (warning != null) {
                JSONArray list = warning.getJSONArray("phenomenons_max_colors");
                String dept = warning.optString("domain_id");
                for (int i = 0; i < list.length(); i++) {
                    String id = list.getJSONObject(i).getString("phenomenon_id");
                    int color = list.getJSONObject(i).optInt("phenomenon_max_color_id");
                    if (Rules.shouldAlertVigilance(state, dept, id, color)) {
                        alert(CHANNEL_VIGILANCE, 100 + Integer.parseInt(id),
                                "Vigilance " + (color >= 4 ? "rouge" : "orange") + " : " + Cards.phenomenonName(id),
                                city + " (département " + dept + ")");
                    }
                }
            }
            JSONObject air = data.optJSONObject("air");
            if (air != null) alertAir(air, state, city);
            saveState(state);
            // Les previsions de la ville choisie ne servent qu'ici : ne pas les garder.
            alertTrend(forecast, city);
            JSONObject evening = (JSONObject) data.remove("soir");
            JSONObject chosen = eveningCity(this);
            if (chosen == null) {
                alertEvening(forecast.getJSONArray("forecast"), now, city);
            } else if (evening != null && evening.getString("ville").equals(chosen.toString())) {
                alertEvening(evening.getJSONArray("heures"), now, chosen.getString("name"));
            } // sinon : nouvel essai a la prochaine actualisation

            prefs(this).edit().putString("data", data.toString()).remove("error")
                    .remove("title").remove("text").apply();
            Cards.updateWidgets(this, data);
            sendBroadcast(new Intent(ACTION_UPDATED).setPackage(getPackageName()));
        } catch (Exception e) {
            Log.w(TAG, "reponse inattendue", e);
            publishError("Réponse inattendue de Météo-France.");
        }
    }

    /** Alerte a partir d'un air "mauvais" et d'un pollen "eleve". */
    private void alertAir(JSONObject air, Map<String, Long> state, String city) throws org.json.JSONException {
        long day = java.time.LocalDate.now().toEpochDay();
        int level = air.optInt("level", -1);
        if (Rules.shouldAlertDaily(state, "air", level, 3, day)) {
            String[] names = {"mauvaise", "très mauvaise", "extrêmement mauvaise"};
            alert(CHANNEL_AIR, 200, "Qualité de l'air " + names[level - 3], city + " · indice " + air.optInt("aqi"));
        }
        JSONArray pollens = air.getJSONArray("pollens");
        for (int i = 0; i < pollens.length(); i++) {
            JSONObject p = pollens.getJSONObject(i);
            if (Rules.shouldAlertDaily(state, p.getString("id"), p.getInt("level"), 3, day)) {
                alert(CHANNEL_AIR, 210 + i, "Pollens : niveau élevé", p.getString("name") + " · " + city);
            }
        }
    }

    /** Tendance des 5 prochains jours : un examen par soir, a partir de 18 h. */
    private void alertTrend(JSONObject forecast, String city) throws org.json.JSONException {
        int hour = java.time.LocalTime.now().getHour();
        long today = java.time.LocalDate.now().toEpochDay();
        if (hour < TREND_HOUR || hour >= 23 || prefs(this).getLong("tendance_faite", -1) == today) return;
        JSONArray daily = forecast.optJSONArray("daily_forecast");
        if (daily == null) return;
        double[] max = new double[6];
        String[] desc = new String[6];
        java.util.Arrays.fill(max, Double.NaN);
        java.util.Arrays.fill(desc, "");
        for (int i = 0; i < daily.length(); i++) {
            JSONObject d = daily.getJSONObject(i);
            // Les jours sont dates en temps universel.
            long offset = Math.floorDiv(d.getLong("dt"), 86400L) - today;
            if (offset < 0 || offset > 5) continue;
            JSONObject t = d.optJSONObject("T");
            if (t != null) max[(int) offset] = t.optDouble("max", Double.NaN);
            JSONObject weather = d.optJSONObject("weather12H");
            if (weather != null && !weather.isNull("desc")) desc[(int) offset] = weather.optString("desc");
        }
        if (Double.isNaN(max[0]) && desc[0].isEmpty()) return; // previsions pas a jour : reessayer

        SharedPreferences.Editor done = prefs(this).edit().putLong("tendance_faite", today);
        java.util.List<String[]> news = new java.util.ArrayList<>();
        int t = Rules.temperatureTrendDay(max);
        if (t > 0) {
            boolean up = max[t] > max[0];
            String key = up ? "tendance_hausse" : "tendance_baisse";
            // Pas la meme nouvelle tous les soirs.
            if (today - prefs(this).getLong(key, -10) >= 3) {
                done.putLong(key, today);
                news.add(new String[]{(up ? "Hausse" : "Baisse") + " des températures dans les 5 prochains jours",
                        "Jusqu'à " + Cards.degrees(max[t]) + " " + dayName(t) + " (" + Cards.degrees(max[0])
                                + " aujourd'hui)"});
            }
        }
        int s = Rules.sunReturnDay(desc);
        if (s > 0 && prefs(this).getLong("tendance_soleil", -1) != today + s) {
            done.putLong("tendance_soleil", today + s);
            news.add(new String[]{"Retour du beau temps ☀️", "Le soleil revient " + dayName(s)});
        }
        if (!news.isEmpty()) {
            String title = news.get(0)[0];
            String text = news.get(0)[1] + (news.size() > 1 ? ". " + news.get(1)[1] : "") + " · " + city;
            getSystemService(NotificationManager.class).notify(TREND_ID,
                    new Notification.Builder(this, CHANNEL_TREND).setSmallIcon(R.drawable.ic_stat)
                            .setContentTitle(title).setContentText(text)
                            .setStyle(new Notification.BigTextStyle().bigText(text))
                            .setContentIntent(openApp()).setAutoCancel(true).build());
        }
        done.apply();
    }

    private static String dayName(int offset) {
        if (offset == 1) return "demain";
        return java.time.LocalDate.now().plusDays(offset).getDayOfWeek()
                .getDisplayName(java.time.format.TextStyle.FULL, java.util.Locale.FRANCE);
    }

    /** Une seule decision par soir, prise avec la premiere actualisation reussie apres l'heure choisie. */
    private void alertEvening(JSONArray hours, long now, String city) throws org.json.JSONException {
        if (!eveningDueNow()) return;
        long day = java.time.LocalDate.now().toEpochDay();
        long[] times = new long[hours.length()];
        double[] temps = new double[times.length];
        boolean[] snow = new boolean[times.length];
        for (int i = 0; i < times.length; i++) {
            JSONObject h = hours.getJSONObject(i);
            times[i] = h.getLong("dt");
            temps[i] = h.getJSONObject("T").optDouble("value", 99);
            JSONObject amounts = h.optJSONObject("snow");
            double amount = amounts == null ? 0
                    : amounts.optDouble("1h", amounts.optDouble("3h", amounts.optDouble("6h", 0)));
            snow[i] = Rules.isSnow(h.getJSONObject("weather").optString("desc"), amount);
        }
        String[] warning = Rules.nightWarning(now, java.time.ZoneId.systemDefault(), times, temps, snow);
        if (warning != null) {
            String text = warning[1] + " · " + city;
            getSystemService(NotificationManager.class).notify(EVENING_ID,
                    new Notification.Builder(this, CHANNEL_EVENING).setSmallIcon(R.drawable.ic_stat)
                            .setContentTitle(warning[0]).setContentText(text)
                            .setStyle(new Notification.BigTextStyle().bigText(text))
                            .setContentIntent(openApp()).setAutoCancel(true).build());
        }
        prefs(this).edit().putLong(EVENING_DONE, day).apply();
    }

    private Map<String, Long> loadState() {
        Map<String, Long> state = new HashMap<>();
        for (Map.Entry<String, ?> e : getSharedPreferences("alertes", MODE_PRIVATE).getAll().entrySet()) {
            state.put(e.getKey(), (Long) e.getValue());
        }
        return state;
    }

    private void saveState(Map<String, Long> state) {
        SharedPreferences.Editor editor = getSharedPreferences("alertes", MODE_PRIVATE).edit().clear();
        for (Map.Entry<String, Long> e : state.entrySet()) editor.putLong(e.getKey(), e.getValue());
        editor.apply();
    }

    private PendingIntent openApp() {
        return PendingIntent.getActivity(this, 1, new Intent(this, MainActivity.class),
                PendingIntent.FLAG_IMMUTABLE);
    }

    /** Texte fixe, exige par Android pour le suivi. setLocalOnly : pas de copie vers une montre. */
    private Notification ongoing() {
        return new Notification.Builder(this, CHANNEL_ONGOING).setSmallIcon(R.drawable.ic_stat)
                .setContentTitle("Ma Météo").setContentText("Suivi de ta position actif")
                .setContentIntent(openApp()).setOngoing(true).setOnlyAlertOnce(true).setShowWhen(false)
                .setLocalOnly(true)
                .setForegroundServiceBehavior(Build.VERSION.SDK_INT >= 31
                        ? Notification.FOREGROUND_SERVICE_IMMEDIATE : 0)
                .build();
    }

    private void alert(String channel, int id, String title, String text) {
        getSystemService(NotificationManager.class).notify(id,
                new Notification.Builder(this, channel).setSmallIcon(R.drawable.ic_stat)
                        .setContentTitle(title).setContentText(text).setContentIntent(openApp())
                        .setAutoCancel(true).build());
    }
}
