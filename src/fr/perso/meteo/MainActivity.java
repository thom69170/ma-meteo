package fr.perso.meteo;

import android.location.LocationManager;
import android.app.NotificationChannel;
import android.Manifest;
import android.annotation.SuppressLint;
import android.app.Activity;
import android.app.AlertDialog;
import android.app.NotificationManager;
import android.app.TimePickerDialog;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.DialogInterface;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.graphics.Insets;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.PowerManager;
import android.provider.Settings;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.view.WindowManager;
import android.webkit.WebResourceRequest;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.view.inputmethod.EditorInfo;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

/** Affiche la page locale et guide les autorisations. */
public class MainActivity extends Activity {
    private static final int DIALOG = android.R.style.Theme_DeviceDefault_Dialog_Alert;
    private WebView web;
    private boolean pageReady;
    private String fixing; // etape en cours de reglage, null sinon

    private final BroadcastReceiver updates = new BroadcastReceiver() {
        @Override public void onReceive(Context context, Intent intent) {
            render();
        }
    };

    static boolean hasBackgroundLocation(Context context) {
        return context.checkSelfPermission(Manifest.permission.ACCESS_BACKGROUND_LOCATION)
                == PackageManager.PERMISSION_GRANTED;
    }

    @SuppressLint("SetJavaScriptEnabled")
    @Override protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        // Dessiner aussi autour de l'appareil photo.
        getWindow().getAttributes().layoutInDisplayCutoutMode =
                WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES;
        getWindow().setDecorFitsSystemWindows(false);
        web = new WebView(this);
        web.setBackgroundColor(0xFF0C1533);
        web.getSettings().setJavaScriptEnabled(true);
        web.getSettings().setDomStorageEnabled(true); // utilise par la carte Windy
        web.setWebViewClient(new WebViewClient() {
            @Override public void onPageFinished(WebView view, String url) {
                pageReady = true;
                render();
            }
            @Override public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
                // La carte (cadre interne) navigue librement ; un lien externe s'ouvre dans le navigateur.
                if (!request.isForMainFrame()) return false;
                String url = request.getUrl().toString();
                if (url.startsWith("https://")) {
                    try {
                        startActivity(new Intent(Intent.ACTION_VIEW, request.getUrl()));
                    } catch (RuntimeException ignored) {
                    }
                    return true;
                }
                if (url.equals("app://refresh")) WeatherService.start(MainActivity.this);
                if (url.equals("app://setup")) {
                    fixing = missingStep();
                    setup();
                }
                if (url.equals("app://soir")) chooseEveningTime();
                if (url.equals("app://ville")) chooseEveningCity();
                return true;
            }
        });
        // La marge ne sert qu'a ne rien cacher derriere l'appareil photo.
        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(0xFF0C1533);
        root.addView(web);
        root.setOnApplyWindowInsetsListener((view, insets) -> {
            Insets cutout = insets.getInsets(WindowInsets.Type.displayCutout());
            view.setPadding(cutout.left, cutout.top, cutout.right, cutout.bottom);
            return insets;
        });
        setContentView(root);
        hideSystemBars();
        web.loadUrl("file:///android_asset/index.html");
        if (saved == null) checkPermissionsAtLaunch();
    }

    /** Ce que chaque etape manquante veut dire, en clair. */
    private static String stepName(String step) {
        switch (step) {
            case "position": return "la position";
            case "precise": return "la position précise";
            case "notifications": return "les notifications";
            case "canaux": return "certaines alertes (coupées dans les réglages)";
            case "arriere-plan": return "la position « Toujours autoriser »";
            case "batterie": return "l'exception à l'économie de batterie";
            case "localisation": return "la localisation du téléphone (coupée)";
            default: return step;
        }
    }

    /** A chaque lancement : s'il manque quelque chose, le dire et proposer de tout regler d'un coup. */
    private void checkPermissionsAtLaunch() {
        List<String> missing = missingSteps();
        if (missing.isEmpty()) return;
        StringBuilder list = new StringBuilder("Pour bien marcher, Ma Météo a besoin de :\n");
        for (String step : missing) list.append("\n• ").append(stepName(step));
        new AlertDialog.Builder(this, DIALOG)
                .setTitle("Autorisations manquantes")
                .setMessage(list)
                .setPositiveButton("Régler", (d, which) -> {
                    fixing = missingStep();
                    setup();
                })
                .setNegativeButton("Plus tard", null)
                .show();
    }

    @Override public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (hasFocus) hideSystemBars();
    }

    /** Plein ecran : un balayage depuis le bord fait reapparaitre les barres un instant. */
    private void hideSystemBars() {
        WindowInsetsController bars = getWindow().getInsetsController();
        if (bars == null) return;
        bars.setSystemBarsBehavior(WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
        bars.hide(WindowInsets.Type.systemBars());
    }

    @SuppressLint("UnspecifiedRegisterReceiverFlag")
    @Override protected void onResume() {
        super.onResume();
        web.onResume();
        web.resumeTimers();
        IntentFilter filter = new IntentFilter(WeatherService.ACTION_UPDATED);
        if (Build.VERSION.SDK_INT >= 33) registerReceiver(updates, filter, Context.RECEIVER_NOT_EXPORTED);
        else registerReceiver(updates, filter);
        WeatherService.start(this);
        render();
        continueFixing();
    }

    /**
     * Au retour d'une demande ou des reglages : passer a l'etape suivante. On s'arrete si la meme
     * etape manque encore (refusee), pour ne pas renvoyer sans fin dans les reglages.
     */
    private void continueFixing() {
        if (fixing == null) return;
        String now = missingStep();
        if (now == null) {
            fixing = null;
            Toast.makeText(this, "Tout est autorisé 👍", Toast.LENGTH_SHORT).show();
        } else if (!now.equals(fixing)) {
            fixing = now;
            setup();
        } else {
            fixing = null;
        }
    }

    @Override protected void onPause() {
        unregisterReceiver(updates);
        web.onPause(); // arrete les animations hors ecran
        web.pauseTimers();
        super.onPause();
    }

    @Override public void onRequestPermissionsResult(int code, String[] permissions, int[] results) {
        WeatherService.start(this);
        render();
    }

    /** Premiere autorisation manquante, ou null si tout est pret. */
    private String missingStep() {
        List<String> missing = missingSteps();
        return missing.isEmpty() ? null : missing.get(0);
    }

    /** Toutes les autorisations et reglages manquants, dans l'ordre ou on les demande. */
    private List<String> missingSteps() {
        List<String> missing = new ArrayList<>();
        NotificationManager nm = getSystemService(NotificationManager.class);
        if (!WeatherService.hasLocationPermission(this)) missing.add("position");
        else if (checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION)
                != PackageManager.PERMISSION_GRANTED) missing.add("precise");
        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)
                != PackageManager.PERMISSION_GRANTED) missing.add("notifications");
        else if (!nm.areNotificationsEnabled()) missing.add("notifications");
        else {
            for (NotificationChannel channel : nm.getNotificationChannels()) {
                if (channel.getImportance() == NotificationManager.IMPORTANCE_NONE) {
                    missing.add("canaux");
                    break;
                }
            }
        }
        if (!hasBackgroundLocation(this)) missing.add("arriere-plan");
        if (!getSystemService(PowerManager.class).isIgnoringBatteryOptimizations(getPackageName())) missing.add("batterie");
        if (!getSystemService(LocationManager.class).isLocationEnabled()) missing.add("localisation");
        return missing;
    }

    @SuppressLint("BatteryLife")
    private void setup() {
        String step = missingStep();
        if (step == null) return;
        Intent appSettings = new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                Uri.parse("package:" + getPackageName()));
        boolean askedBefore = WeatherService.prefs(this).getBoolean("asked:" + step, false);
        WeatherService.prefs(this).edit().putBoolean("asked:" + step, true).apply();
        switch (step) {
            case "position":
            case "notifications": {
                List<String> wanted = new ArrayList<>();
                if (!WeatherService.hasLocationPermission(this)) {
                    wanted.add(Manifest.permission.ACCESS_COARSE_LOCATION);
                    wanted.add(Manifest.permission.ACCESS_FINE_LOCATION);
                }
                if (Build.VERSION.SDK_INT >= 33) wanted.add(Manifest.permission.POST_NOTIFICATIONS);
                // Notifications coupees dans les reglages (pas une simple autorisation) : y aller directement.
                if (step.equals("notifications") && (Build.VERSION.SDK_INT < 33 || checkSelfPermission(
                        Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED)) {
                    startActivity(new Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                            .putExtra(Settings.EXTRA_APP_PACKAGE, getPackageName()));
                    break;
                }
                // Apres un refus, Android n'affiche plus la demande : passer par les reglages.
                if (askedBefore && !shouldShowRequestPermissionRationale(wanted.get(0))) startActivity(appSettings);
                else requestPermissions(wanted.toArray(new String[0]), 1);
                break;
            }
            case "precise":
                requestPermissions(new String[]{Manifest.permission.ACCESS_FINE_LOCATION}, 3);
                break;
            case "canaux":
                startActivity(new Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                        .putExtra(Settings.EXTRA_APP_PACKAGE, getPackageName()));
                break;
            case "localisation":
                startActivity(new Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS));
                break;
            case "arriere-plan":
                // Apres deux refus, Android n'affiche plus la demande : passer par les reglages.
                if (askedBefore && !shouldShowRequestPermissionRationale(Manifest.permission.ACCESS_BACKGROUND_LOCATION)) {
                    startActivity(appSettings);
                } else requestPermissions(new String[]{Manifest.permission.ACCESS_BACKGROUND_LOCATION}, 2);
                break;
            default:
                startActivity(new Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                        Uri.parse("package:" + getPackageName())));
        }
    }

    private void chooseEveningTime() {
        int current = WeatherService.eveningMinutes(this);
        int shown = current < 0 ? 20 * 60 : current;
        TimePickerDialog dialog = new TimePickerDialog(this, android.R.style.Theme_DeviceDefault_Dialog_Alert,
                (picker, hour, minute) -> {
                    if (hour < 12) {
                        Toast.makeText(this, "Choisis une heure entre 12 h et 23 h 59.", Toast.LENGTH_LONG).show();
                    } else saveEveningTime(hour * 60 + minute);
                }, shown / 60, shown % 60, true);
        dialog.setTitle("Alerte neige et gel la veille");
        dialog.setButton(DialogInterface.BUTTON_NEUTRAL, "Désactiver", (d, which) -> saveEveningTime(-1));
        dialog.show();
    }

    private void saveEveningTime(int minutes) {
        // Oublier l'examen du jour : la nouvelle heure vaut des ce soir.
        WeatherService.prefs(this).edit().putInt(WeatherService.EVENING_TIME, minutes)
                .remove(WeatherService.EVENING_DONE).apply();
        WeatherService.start(this); // recale le prochain reveil
        render();
    }

    private void chooseEveningCity() {
        EditText field = new EditText(this);
        field.setHint("Nom de la ville ou code postal");
        field.setSingleLine(true);
        field.setImeOptions(EditorInfo.IME_ACTION_SEARCH);
        AlertDialog dialog = new AlertDialog.Builder(this, DIALOG)
                .setTitle("Ville de l'alerte neige et gel")
                .setView(inDialog(field))
                .setPositiveButton("Chercher", (d, which) -> searchCity(field.getText().toString()))
                .setNeutralButton("Là où je suis", (d, which) -> saveEveningCity(null))
                .setNegativeButton("Annuler", null)
                .create();
        field.setOnEditorActionListener((view, action, event) -> {
            if (action != EditorInfo.IME_ACTION_SEARCH) return false;
            dialog.dismiss();
            searchCity(field.getText().toString());
            return true;
        });
        dialog.show();
    }

    /** Garde un peu de marge autour du champ de saisie. */
    private FrameLayout inDialog(EditText field) {
        FrameLayout box = new FrameLayout(this);
        int side = Math.round(20 * getResources().getDisplayMetrics().density);
        box.setPadding(side, 0, side, 0);
        box.addView(field);
        return box;
    }

    private void searchCity(String typed) {
        String query = typed.trim();
        if (query.isEmpty()) return;
        new Thread(() -> {
            JSONArray places = null;
            try {
                places = MeteoApi.places(query);
            } catch (java.io.IOException | org.json.JSONException ignored) {
            }
            final JSONArray found = places;
            runOnUiThread(() -> showCities(found));
        }).start();
    }

    private void showCities(JSONArray found) {
        if (isFinishing() || isDestroyed()) return;
        if (found == null || found.length() == 0) {
            Toast.makeText(this, found == null ? "Recherche impossible. Vérifie la connexion."
                    : "Aucune ville trouvée.", Toast.LENGTH_LONG).show();
            chooseEveningCity();
            return;
        }
        String[] labels = new String[found.length()];
        for (int i = 0; i < labels.length; i++) {
            JSONObject p = found.optJSONObject(i);
            String detail = p.optString("postCode");
            if (detail.isEmpty()) detail = p.optString("country");
            labels[i] = p.optString("name") + " (" + detail + ")";
        }
        new AlertDialog.Builder(this, DIALOG)
                .setTitle("Choisis la ville")
                .setItems(labels, (d, which) -> {
                    JSONObject p = found.optJSONObject(which);
                    try {
                        saveEveningCity(new JSONObject().put("name", p.getString("name"))
                                .put("lat", p.getDouble("lat")).put("lon", p.getDouble("lon")));
                    } catch (org.json.JSONException e) {
                        Toast.makeText(this, "Cette ville est inutilisable.", Toast.LENGTH_LONG).show();
                    }
                })
                .setNegativeButton("Annuler", null)
                .show();
    }

    private void saveEveningCity(JSONObject city) {
        SharedPreferences.Editor editor = WeatherService.prefs(this).edit();
        if (city == null) editor.remove(WeatherService.EVENING_CITY);
        else editor.putString(WeatherService.EVENING_CITY, city.toString());
        // Oublier l'examen du jour et l'alerte de l'ancienne ville.
        editor.remove(WeatherService.EVENING_DONE).apply();
        getSystemService(NotificationManager.class).cancel(WeatherService.EVENING_ID);
        WeatherService.start(this);
        render();
    }

    private void render() {
        if (!pageReady) return;
        try {
            JSONObject status = new JSONObject();
            String step = missingStep();
            if (step != null) status.put("setup", step);
            int evening = WeatherService.eveningMinutes(this);
            status.put("soir", evening < 0 ? "désactivée"
                    : String.format(java.util.Locale.FRANCE, "%02d:%02d", evening / 60, evening % 60));
            JSONObject city = WeatherService.eveningCity(this);
            if (city != null) status.put("ville", city.optString("name"));
            String error = WeatherService.prefs(this).getString("error", null);
            if (error != null) status.put("error", error);
            String data = WeatherService.prefs(this).getString("data", null);
            web.evaluateJavascript("render(" + (data == null ? "null" : new JSONObject(data).toString())
                    + "," + status + ")", null);
        } catch (org.json.JSONException e) {
            WeatherService.prefs(this).edit().remove("data").apply();
        }
    }
}
