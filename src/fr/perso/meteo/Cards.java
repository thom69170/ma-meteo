package fr.perso.meteo;

import android.app.PendingIntent;
import android.appwidget.AppWidgetManager;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.view.View;
import android.widget.RemoteViews;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;
import java.util.TimeZone;

/** Remplit le widget d'accueil. */
final class Cards {
    private static final String[] PHENOMENA = {"vent", "pluie-inondation", "orages", "crues", "neige-verglas",
            "canicule", "grand froid", "avalanches", "vagues-submersion"};
    private static final String[] AIR = {"bonne", "correcte", "moyenne", "mauvaise", "très mauvaise",
            "extrêmement mauvaise"};

    static String phenomenonName(String id) {
        int i = Integer.parseInt(id) - 1;
        return i >= 0 && i < PHENOMENA.length ? PHENOMENA[i] : "phénomène " + id;
    }

    static JSONObject nearest(JSONArray hours, long now) throws JSONException {
        JSONObject best = hours.getJSONObject(0);
        for (int i = 1; i < hours.length(); i++) {
            JSONObject h = hours.getJSONObject(i);
            if (Math.abs(h.getLong("dt") - now) < Math.abs(best.getLong("dt") - now)) best = h;
        }
        return best;
    }

    /** Degres entiers ; un froid de -0,1 a -0,4 s'affiche "-0°" pour le distinguer d'un vrai 0. */
    static String degrees(double value) {
        long rounded = Math.round(value);
        return (rounded == 0 && value < 0 ? "-0" : String.valueOf(rounded)) + "°";
    }

    private static RemoteViews build(Context context, JSONObject data) {
        RemoteViews views = new RemoteViews(context.getPackageName(), R.layout.widget);
        views.setOnClickPendingIntent(R.id.w_racine, PendingIntent.getActivity(context, 1,
                new Intent(context, MainActivity.class), PendingIntent.FLAG_IMMUTABLE));
        try {
            if (data == null) throw new JSONException("pas encore de donnees");
            fill(views, data);
        } catch (JSONException e) {
            views.setTextViewText(R.id.w_ville, "Ma Météo");
            views.setTextViewText(R.id.w_temp, "–");
            views.setTextViewText(R.id.w_pluie, "Ouvre l'appli pour charger la météo");
            views.setViewVisibility(R.id.w_alerte, View.GONE);
            views.setViewVisibility(R.id.w_vigilance_ligne, View.GONE);
        }
        return views;
    }

    private static void fill(RemoteViews views, JSONObject data) throws JSONException {
        long now = System.currentTimeMillis() / 1000;
        JSONObject forecast = data.getJSONObject("forecast");
        JSONObject hour = nearest(forecast.getJSONArray("forecast"), now);
        JSONObject weather = hour.getJSONObject("weather");
        String city = forecast.getJSONObject("position").optString("name", "Ma position");

        views.setTextViewText(R.id.w_ville, city);
        views.setTextViewText(R.id.w_temp, degrees(hour.getJSONObject("T").getDouble("value")));
        views.setImageViewResource(R.id.w_icone,
                drawable(Rules.weatherKind(weather.optString("desc"), weather.optString("icon"))));
        views.setTextViewText(R.id.w_pluie, rainText(data.optJSONObject("rain"), data.getLong("fetchedAt"), now));

        // Vigilance : la plus forte du departement, a partir du jaune.
        int color = 1;
        String phenomenon = null;
        JSONObject warning = data.optJSONObject("warning");
        if (warning != null) {
            JSONArray list = warning.getJSONArray("phenomenons_max_colors");
            for (int i = 0; i < list.length(); i++) {
                int c = list.getJSONObject(i).optInt("phenomenon_max_color_id");
                if (c > color) {
                    color = c;
                    phenomenon = list.getJSONObject(i).getString("phenomenon_id");
                }
            }
        }
        int tint = color >= 4 ? 0xFFFF4040 : color == 3 ? 0xFFFFB82B : 0xFFFFF600;
        views.setViewVisibility(R.id.w_alerte, phenomenon == null ? View.GONE : View.VISIBLE);
        views.setInt(R.id.w_alerte, "setColorFilter", tint);

        JSONObject air = data.optJSONObject("air");
        int airLevel = air == null ? -1 : air.optInt("level", -1);
        String airText = airLevel < 0 ? "indisponible" : AIR[airLevel] + " (" + air.optInt("aqi") + ")";
        JSONArray pollens = air == null ? new JSONArray() : air.getJSONArray("pollens");
        String[] names = new String[pollens.length()];
        int[] levels = new int[pollens.length()];
        for (int i = 0; i < names.length; i++) {
            names[i] = pollens.getJSONObject(i).getString("name");
            levels[i] = pollens.getJSONObject(i).getInt("level");
        }
        String pollenText = Rules.pollenSummary(names, levels);

        views.setTextViewText(R.id.w_air, "Qualité de l'air : " + airText);
        views.setTextViewText(R.id.w_pollens, pollenText);
        views.setTextViewText(R.id.w_desc, weather.optString("desc"));
        views.setViewVisibility(R.id.w_vigilance_ligne, phenomenon == null ? View.GONE : View.VISIBLE);
        if (phenomenon != null) {
            String level = color >= 4 ? "rouge" : color == 3 ? "orange" : "jaune";
            views.setTextViewText(R.id.w_vigilance, "Vigilance " + level + " : " + phenomenonName(phenomenon));
            views.setTextColor(R.id.w_vigilance, tint);
        }
        String[] today = today(forecast.getJSONArray("daily_forecast"), forecast.getJSONObject("position"), now);
        views.setTextViewText(R.id.w_minmax, today[0]);
        views.setTextViewText(R.id.w_cumul, today[1]);
    }

    /** Le widget precise quand a eu lieu la derniere mise a jour de la ville affichee. */
    static RemoteViews widget(Context context, JSONObject data) {
        RemoteViews views = build(context, data);
        if (data != null && data.has("fetchedAt")) {
            Date fetched = new Date(data.optLong("fetchedAt") * 1000);
            SimpleDateFormat day = new SimpleDateFormat("dd/MM", Locale.FRANCE);
            // Sans reseau depuis la veille, l'heure seule serait trompeuse : ajouter le jour.
            String when = day.format(fetched).equals(day.format(new Date())) ? "" : "le " + day.format(fetched) + " ";
            views.setTextViewText(R.id.w_heure, "mis à jour " + when + "à "
                    + new SimpleDateFormat("HH:mm", Locale.FRANCE).format(fetched));
        }
        return views;
    }

    static void updateWidgets(Context context, JSONObject data) {
        AppWidgetManager manager = AppWidgetManager.getInstance(context);
        ComponentName name = new ComponentName(context, WeatherWidget.class);
        if (manager.getAppWidgetIds(name).length > 0) manager.updateAppWidget(name, widget(context, data));
    }

    private static String rainText(JSONObject rain, long fetchedAt, long now) throws JSONException {
        // Une prevision a une heure n'a plus de sens apres 30 minutes.
        if (rain == null || now - fetchedAt > 1800) return "Pluie dans l'heure : indisponible";
        JSONArray slots = rain.getJSONArray("forecast");
        long[] times = new long[slots.length()];
        int[] levels = new int[slots.length()];
        boolean unknown = true;
        for (int i = 0; i < slots.length(); i++) {
            times[i] = slots.getJSONObject(i).getLong("dt");
            levels[i] = slots.getJSONObject(i).optInt("rain");
            if (levels[i] > 0) unknown = false;
        }
        if (unknown) return "Pluie dans l'heure : indisponible";
        // Meme regle que l'appli : toute la fenetre fournie, pas seulement les 60 prochaines minutes.
        int minutes = Rules.minutesUntilRain(now, times, levels, Long.MAX_VALUE);
        if (minutes < 0) return "Pas de pluie dans l'heure";
        String kind = Rules.rainKind(Rules.rainIntensity(now, times, levels, Long.MAX_VALUE));
        if (minutes == 0) return kind + " en cours";
        // Une heure fixe reste juste meme si l'affichage n'est pas rafraichi.
        return kind + " vers " + new SimpleDateFormat("HH:mm", Locale.FRANCE)
                .format(new Date((now + minutes * 60L) * 1000));
    }

    /** {maximum / minimum, cumul de pluie} du jour. Les jours sont dates a minuit UTC. */
    private static String[] today(JSONArray days, JSONObject position, long now) throws JSONException {
        SimpleDateFormat local = new SimpleDateFormat("yyyy-MM-dd", Locale.US);
        local.setTimeZone(TimeZone.getTimeZone(position.optString("timezone", "Europe/Paris")));
        SimpleDateFormat utc = new SimpleDateFormat("yyyy-MM-dd", Locale.US);
        utc.setTimeZone(TimeZone.getTimeZone("UTC"));
        String wanted = local.format(new Date(now * 1000));
        for (int i = 0; i < days.length(); i++) {
            JSONObject d = days.getJSONObject(i);
            if (!utc.format(new Date(d.getLong("dt") * 1000)).equals(wanted)) continue;
            JSONObject t = d.getJSONObject("T");
            String range = t.isNull("max") || t.isNull("min") ? ""
                    : degrees(t.getDouble("max")) + " / " + degrees(t.getDouble("min"));
            JSONObject p = d.optJSONObject("precipitation");
            String total = p == null || p.isNull("24h") ? "" : p.getDouble("24h") + " mm/j";
            return new String[]{range, total};
        }
        return new String[]{"", ""};
    }

    private static int drawable(String kind) {
        switch (kind) {
            case "orage": return R.drawable.w_orage;
            case "neige": return R.drawable.w_neige;
            case "pluie": return R.drawable.w_pluie;
            case "brouillard": return R.drawable.w_brouillard;
            case "nuage": return R.drawable.w_nuage;
            case "eclaircie": return R.drawable.w_eclaircie;
            case "eclaircie_nuit": return R.drawable.w_eclaircie_nuit;
            case "lune": return R.drawable.w_lune;
            default: return R.drawable.w_soleil;
        }
    }
}
