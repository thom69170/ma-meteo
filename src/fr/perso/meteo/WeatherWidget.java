package fr.perso.meteo;

import android.appwidget.AppWidgetManager;
import android.appwidget.AppWidgetProvider;
import android.content.Context;

import org.json.JSONException;
import org.json.JSONObject;

/** Widget d'accueil ; le service le rafraichit a chaque actualisation. */
public class WeatherWidget extends AppWidgetProvider {
    @Override public void onUpdate(Context context, AppWidgetManager manager, int[] ids) {
        manager.updateAppWidget(ids, Cards.widget(context, WeatherService.lastData(context)));
        WeatherService.start(context);
    }
}
