package fr.perso.meteo;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.util.Locale;

/** Meteo-France (service non documente de son application mobile) et Open-Meteo pour l'air et les pollens. */
final class MeteoApi {
    private static final String BASE = "https://webservice.meteofrance.com/";
    // Cle publique ecrite dans la bibliotheque libre hacf-fr/meteofrance-api.
    private static final String TOKEN = "__Wj7dVSTjV9YGu1guveLyDq0g7S7TfTjaHBTPTpO0kj8__";

    /** Les previsions sont obligatoires ; pluie et vigilance restent absentes en cas d'echec. */
    static JSONObject fetch(double lat, double lon) throws IOException, JSONException {
        String where = String.format(Locale.US, "lat=%.3f&lon=%.3f&lang=fr", lat, lon);
        String near = String.format(Locale.US, "%.2f,%.2f", lat, lon); // environ 1 km
        JSONObject forecast = cached("previsions " + near, 25, BASE + "forecast?" + where + "&token=" + TOKEN);
        if (forecast.getJSONArray("forecast").length() == 0) throw new IOException("previsions vides");
        JSONObject out = new JSONObject();
        out.put("fetchedAt", System.currentTimeMillis() / 1000);
        out.put("forecast", forecast);
        JSONObject position = forecast.getJSONObject("position");
        if (position.optInt("rain_product_available") == 1) {
            try {
                out.put("rain", cached("pluie " + near, 4, BASE + "rain?" + where + "&token=" + TOKEN));
            } catch (IOException | JSONException ignored) {
            }
        }
        String dept = position.optString("dept");
        if (dept.matches("\\d\\d|2[AB]")) {
            try {
                out.put("warning", cached("vigilance " + dept, 25,
                        BASE + "v3/warning/currentphenomenons?depth=1&domain=" + dept + "&token=" + TOKEN));
            } catch (IOException | JSONException ignored) {
            }
        }
        try {
            out.put("ephemeris", cached("ephemeride " + near + java.time.LocalDate.now(), 360,
                    BASE + "ephemeris?" + where + "&token=" + TOKEN).getJSONObject("properties")
                    .getJSONObject("ephemeris"));
        } catch (IOException | JSONException ignored) {
        }
        try {
            out.put("air", air(lat, lon));
        } catch (IOException | JSONException ignored) {
        }
        return out;
    }

    /** Villes correspondant a un nom ou un code postal. */
    static JSONArray places(String query) throws IOException, JSONException {
        return new JSONArray(download(BASE + "places?q=" + URLEncoder.encode(query, "UTF-8") + "&token=" + TOKEN));
    }

    /** Previsions heure par heure d'un lieu choisi. */
    static JSONArray hours(double lat, double lon) throws IOException, JSONException {
        JSONArray hours = meteoFrance(String.format(Locale.US, "forecast?lat=%.3f&lon=%.3f&lang=fr", lat, lon))
                .getJSONArray("forecast");
        if (hours.length() == 0) throw new IOException("previsions vides");
        return hours;
    }

    private static final String[][] POLLENS = {{"alder", "Aulne"}, {"birch", "Bouleau"}, {"grass", "Graminées"},
            {"mugwort", "Armoise"}, {"olive", "Olivier"}, {"ragweed", "Ambroisie"}};

    /** Open-Meteo (modele CAMS). La position n'y est envoyee qu'a 2 decimales, environ 1 km. */
    private static JSONObject air(double lat, double lon) throws IOException, JSONException {
        StringBuilder fields = new StringBuilder("european_aqi,pm2_5,pm10,nitrogen_dioxide,ozone");
        for (String[] p : POLLENS) fields.append(',').append(p[0]).append("_pollen");
        JSONObject answer = cached(String.format(Locale.US, "air %.2f,%.2f", lat, lon), 55, String.format(Locale.US,
                "https://air-quality-api.open-meteo.com/v1/air-quality?latitude=%.2f&longitude=%.2f&current=%s"
                        + "&hourly=european_aqi&forecast_hours=24&timeformat=unixtime", lat, lon, fields));
        JSONObject current = answer.getJSONObject("current");
        JSONObject air = new JSONObject();
        if (!current.isNull("european_aqi")) {
            double aqi = current.getDouble("european_aqi");
            air.put("aqi", Math.round(aqi));
            air.put("level", Rules.airLevel(Math.round(aqi)));
        }
        String[][] pollutants = {{"pm2_5", "pm25"}, {"pm10", "pm10"}, {"nitrogen_dioxide", "no2"}, {"ozone", "o3"}};
        for (String[] p : pollutants) {
            if (!current.isNull(p[0])) air.put(p[1], Math.round(current.getDouble(p[0])));
        }
        // Indice heure par heure sur 24 h : [heure, indice] ; heures sans valeur omises.
        JSONObject hourly = answer.optJSONObject("hourly");
        JSONArray hours = new JSONArray();
        if (hourly != null) {
            JSONArray times = hourly.getJSONArray("time"), values = hourly.getJSONArray("european_aqi");
            for (int i = 0; i < times.length() && i < values.length(); i++) {
                if (!values.isNull(i)) hours.put(new JSONArray().put(times.getLong(i)).put(Math.round(values.getDouble(i))));
            }
        }
        air.put("hours", hours);
        JSONArray pollens = new JSONArray();
        for (String[] p : POLLENS) {
            if (current.isNull(p[0] + "_pollen")) continue;
            pollens.put(new JSONObject().put("id", p[0]).put("name", p[1])
                    .put("level", Rules.pollenLevel(p[0], current.getDouble(p[0] + "_pollen"))));
        }
        air.put("pollens", pollens);
        return air;
    }

    private static final java.util.Map<String, Object[]> CACHE = new java.util.HashMap<>(); // {heure, texte}

    /** Reutilise la reponse precedente si elle a moins de "minutes" minutes (la radio coute cher). */
    private static synchronized JSONObject cached(String key, int minutes, String url)
            throws IOException, JSONException {
        long now = android.os.SystemClock.elapsedRealtime();
        Object[] old = CACHE.get(key);
        if (old != null && now - (Long) old[0] < minutes * 60_000L) return new JSONObject((String) old[1]);
        String text = download(url);
        JSONObject answer = new JSONObject(text);
        if (CACHE.size() > 40) CACHE.clear();
        CACHE.put(key, new Object[]{now, text});
        return answer;
    }

    private static JSONObject meteoFrance(String pathAndQuery) throws IOException, JSONException {
        return get(BASE + pathAndQuery + "&token=" + TOKEN);
    }

    private static JSONObject get(String url) throws IOException, JSONException {
        return new JSONObject(download(url));
    }

    private static String download(String url) throws IOException {
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        c.setConnectTimeout(15000);
        c.setReadTimeout(15000);
        try {
            if (c.getResponseCode() != 200) throw new IOException("HTTP " + c.getResponseCode());
            try (InputStream in = c.getInputStream()) {
                ByteArrayOutputStream bytes = new ByteArrayOutputStream();
                byte[] buffer = new byte[8192];
                for (int n; (n = in.read(buffer)) > 0; ) bytes.write(buffer, 0, n);
                return bytes.toString("UTF-8");
            }
        } finally {
            c.disconnect();
        }
    }
}
