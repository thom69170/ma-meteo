# Ma Météo

Appli météo Android perso : la météo là où tu es (données Météo-France), pluie dans l'heure avec alerte
sonore et vocale, vigilances, qualité de l'air et pollens, alerte neige et gel la veille au soir, widget.

## Installer (première fois)

1. Sur le téléphone, ouvre la page **[Dernière version](https://github.com/thom69170/ma-meteo/releases/latest)**.
2. Touche **MaMeteo.apk** pour le télécharger.
3. Ouvre le fichier téléchargé. Android demande d'autoriser l'installation depuis le navigateur :
   accepte, puis touche **Installer**.
4. Ouvre Ma Météo et accepte la **localisation « Toujours »** et les **notifications**.

## Mises à jour

Une fois par jour, l'appli regarde s'il y a une nouvelle version. Si oui, une notification
**« Mise à jour disponible »** apparaît : touche-la, puis ouvre le fichier et choisis **Mettre à jour**.
Tes réglages sont conservés.

## Pour le développeur

Construction sans Gradle : `bash build.sh` (SDK Android 34, build-tools 35, JDK 17). La clé de
signature `meteo.keystore` n'est pas dans le dépôt : la garder précieusement, sans elle les
mises à jour ne s'installent plus par-dessus.

Données : Météo-France, Open-Meteo / CAMS (air et pollens), Windy (carte).
