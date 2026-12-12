# Appli météo : conception et plan

## Validé
- Appli Android personnelle. Écran calqué sur la carte de la photo, sans la température du capteur maison.
- Aucun lien avec Home Assistant.
- La météo suit la position, aussi en arrière-plan.
- Notification permanente, alerte pluie dans l'heure, alerte vigilance orange ou rouge.
- Actualisation toutes les 10 min environ et après un déplacement important.

## Choix techniques (les miens)
- Java, sans bibliothèque externe ni Gradle (aapt2, javac, d8, apksigner). Android 11 minimum.
- Écran : page HTML locale dans une WebView. Les données lui sont passées par le Java.
- Service de premier plan « location » + alarme de 10 min + mises à jour de position (2 km = actualisation).
- Données : webservice.meteofrance.com (`forecast`, `rain`, `v3/warning/currentphenomenons`),
  avec la clé publique de la bibliothèque libre hacf-fr/meteofrance-api. Service non documenté.
- Coordonnées envoyées arrondies à 3 décimales (environ 100 m).
- Vent reçu en m/s, affiché en km/h. Le département des vigilances vient de `position.dept`.
- Alerte pluie : intensité 2 à 4, une fois par épisode, au plus une par heure.
- Alerte vigilance : niveau 3 ou 4, une fois par département et phénomène, de nouveau si le niveau monte.
- Hors réseau : dernières données conservées avec leur heure. Pas d'alerte sur d'anciennes données.

## Ajout : air et pollens (validé)
- Source : Open-Meteo (modèle CAMS), sans compte. Position envoyée à 2 décimales (environ 1 km).
- Bloc sous les vigilances : indice d'air européen et six pollens (seuls les pollens détectés sont nommés).
- Alertes : air « mauvais » ou pire, pollen « élevé » (seuils indicatifs). Une par jour et par sujet, sauf aggravation.

## Ajout : écran verrouillé et widget (demandé)
- Notification permanente personnalisée, priorité normale sans son, visible sur l'écran verrouillé.
- Widget d'accueil 4 x 3. Les deux montrent météo, vigilance, pluie dans l'heure, air et pollens (`Cards.java`).

## Étapes
1. `Rules.java` et ses tests (`test/RulesTest.java`).
2. `MeteoApi`, `WeatherService`, `MainActivity`, `BootReceiver`.
3. `assets/index.html`.
4. `build.sh`, puis essai sur l'émulateur Pixel_8.

## 1.8 : plus de vibration à chaque actualisation (demandé)
- La montre vibrait à chaque actualisation : la notification météo était renvoyée 2 fois à chaque fois.
- La notification du suivi, obligatoire sous Android, a un texte fixe, est envoyée au seul démarrage
  du service et n'affiche plus la météo (remplace la section « écran verrouillé »). La météo est dans le widget.
- Les alertes (pluie, vigilance, air, pollens) sont inchangées.

## 1.9 : alerte neige et gel la veille au soir (demandé)
- Heure réglable en bas de l'appli (20:00 par défaut, entre 12:00 et 23:59), désactivable.
- Notification seulement s'il y a un risque : gel si 1 °C ou moins d'ici demain 9 h, neige d'ici demain soir.
- Une seule décision par soir, à la première actualisation réussie après l'heure choisie
  (réveil non exact : quelques minutes de décalage possibles). Changer l'heure relance l'examen du jour.

## 1.11 (demandé)
- Ville de l'alerte neige et gel au choix (recherche Météo-France par nom ou code postal), ou « là où je suis ».
  Elle ne concerne que cette alerte ; le reste suit toujours la position.
- Widget : contenu collé en haut.

## 1.12 (demandé)
- Widget en deux colonnes : ville, mise à jour, pluie, air et pollens suivent directement la date ;
  le cumul de pluie passe sous le maximum / minimum à droite.

## 1.13 : le widget affiche -0° pour un froid de -0,1 à -0,4 (et 0° pour un vrai zéro).

## 1.14 (demandé, façon Weawow)
- Sous le premier écran : « Météo actuelle » (grille), « Qualité de l'air » (jauge, polluants, 24 h),
  « Soleil et Lune » (arc du soleil, durée du jour, phase, lever et coucher de lune : éphémérides Météo-France).
- Dates des prochaines nouvelle et pleine lune : calcul approché (« vers »).

## 1.15 (demandé)
- Carte météo Windy (vent animé, températures) intégrée avant « Météo actuelle », centrée sur la position
  arrondie à 2 décimales ; rechargée seulement après ~5 km. « Agrandir » ouvre windy.com dans le navigateur.

## 1.16
- Widget : la pluie annoncée couvre toute la fenêtre Météo-France, comme l'appli (avant : 60 min seulement). La notification reste limitée à l'heure.

## 1.17 (demandé)
- Style A « ciel qui change » : fond selon nuit / pluie / lever-coucher / beau temps, blocs translucides.
- Intensité de la pluie (faible, modérée, forte = la plus forte de l'épisode) dans l'appli, le widget et l'alerte.
- L'alerte pluie est lue à voix haute après le son de gouttes (« Pluie forte dans 15 minutes. »),
  seulement en mode sonnerie normal et hors « Ne pas déranger ».

## 1.18 (demandé)
- Icône adaptative à fond plein (plus de cadre blanc ajouté par le lanceur).

## 1.19 (demandé)
- Publiée sur GitHub (dépôt public). Une fois par jour, l'appli regarde la dernière version publiée
  et affiche « Mise à jour disponible » ; la notification ouvre le téléchargement de l'APK.

## 1.20 (demandé)
- À chaque lancement, l'appli vérifie tout ce dont elle a besoin (position, position précise, notifications,
  alertes coupées, « Toujours autoriser », batterie, localisation du téléphone) et propose de tout régler à la suite.
- Un son propre à chaque alerte : vigilance (alarme), air et pollens (carillon), neige et gel (clochettes).

## 1.21 (demandé)
- Notification de tendance, au plus une par jour, à partir de 18 h : hausse ou baisse d'au moins 4° de la
  maximale dans les 5 jours, et retour du soleil après au moins deux jours sans.
  La même tendance n'est pas répétée avant 3 jours ; le même retour du soleil une seule fois.

## 1.22 (demandé : économiser la batterie)
- Plus d'écoute GPS en continu (réseau et positions passives, toutes les 10 min) ; position de moins de 5 min réutilisée.
- Téléchargements gardés en mémoire : pluie 4 min, prévisions et vigilance 25 min, air 55 min, éphéméride 6 h.
- Si aucune position de moins de 30 min n'arrive par le réseau, un seul relevé GPS.
- Le réveil reste toutes les 10 min pour ne pas retarder l'alerte pluie.
