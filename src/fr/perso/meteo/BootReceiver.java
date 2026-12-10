package fr.perso.meteo;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/** Relance le suivi apres un redemarrage ou une mise a jour. */
public class BootReceiver extends BroadcastReceiver {
    @Override public void onReceive(Context context, Intent intent) {
        String action = intent.getAction();
        if (Intent.ACTION_BOOT_COMPLETED.equals(action) || Intent.ACTION_MY_PACKAGE_REPLACED.equals(action)) {
            // Android n'autorise ce demarrage qu'avec la position "Toujours autoriser".
            if (MainActivity.hasBackgroundLocation(context)) WeatherService.start(context);
        }
    }
}
