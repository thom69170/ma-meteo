import fr.perso.meteo.Rules;
import java.util.HashMap;
import java.util.Map;

public class RulesTest {
    static int failures = 0;

    static void check(String name, Object expected, Object actual) {
        if (!java.util.Objects.equals(expected, actual)) {
            failures++;
            System.out.println("ECHEC " + name + " : attendu " + expected + ", obtenu " + actual);
        }
    }

    private static String texte(String[] warning) {
        return warning == null ? null : warning[0] + " | " + warning[1];
    }

    public static void main(String[] args) {
        long now = 1_000_000L;
        long[] times = {now - 600, now + 300, now + 600, now + 900};

        // Pluie : seules les cases a venir (ou en cours) d'intensite 2 a 4 comptent.
        check("sec", -1, Rules.minutesUntilRain(now, times, new int[]{1, 1, 1, 1}));
        check("inconnu", -1, Rules.minutesUntilRain(now, times, new int[]{0, 0, 0, 0}));
        check("pluie passee ignoree", -1, Rules.minutesUntilRain(now, times, new int[]{3, 1, 1, 1}));
        check("pluie dans 10 min", 10, Rules.minutesUntilRain(now, times, new int[]{1, 1, 2, 3}));
        check("pluie en cours", 0, Rules.minutesUntilRain(now, new long[]{now - 120}, new int[]{2}));
        check("au dela d'une heure", -1, Rules.minutesUntilRain(now, new long[]{now + 3900}, new int[]{4}));
        long[] ep = {now + 300, now + 600, now + 900, now + 1200, now + 1500};
        check("intensite de l'episode", 4, Rules.rainIntensity(now, ep, new int[]{1, 2, 4, 3, 1}, 3600));
        check("episode suivant ignore", 2, Rules.rainIntensity(now, ep, new int[]{2, 1, 4, 4, 4}, 3600));
        check("sans pluie", 0, Rules.rainIntensity(now, ep, new int[]{1, 1, 1, 1, 1}, 3600));
        check("phrase", "Pluie forte dans 15 minutes.", Rules.rainSpeech(15, 4));
        check("phrase en cours", "Pluie modérée en cours.", Rules.rainSpeech(0, 3));
        check("phrase une minute", "Pluie faible dans une minute.", Rules.rainSpeech(1, 2));
        check("maj plus recente", true, Rules.isNewerVersion("v1.19", "1.18"));
        check("maj 1.10 > 1.9", true, Rules.isNewerVersion("v1.10", "1.9"));
        check("maj identique", false, Rules.isNewerVersion("v1.18", "1.18"));
        check("maj plus ancienne", false, Rules.isNewerVersion("v1.17", "1.18"));
        check("maj illisible", false, Rules.isNewerVersion("test", "1.18"));
        check("hausse : jour du plus chaud", 3, Rules.temperatureTrendDay(new double[]{8, 9, 11, 14, 12, 10}));
        check("baisse : jour du plus froid", 2, Rules.temperatureTrendDay(new double[]{12, 10, 5, 6}));
        check("temperatures stables", 0, Rules.temperatureTrendDay(new double[]{8, 9, 11, 6}));
        check("au-dela de 5 jours ignore", 0, Rules.temperatureTrendDay(new double[]{8, 8, 8, 8, 8, 8, 20}));
        check("soleil apres deux jours gris", 2, Rules.sunReturnDay(new String[]{"Pluie", "Couvert", "Ensoleillé"}));
        check("soleil demain seulement", 0, Rules.sunReturnDay(new String[]{"Pluie", "Ciel clair"}));
        check("deja du soleil", 0, Rules.sunReturnDay(new String[]{"Peu nuageux", "Pluie", "Ensoleillé"}));
        check("eclaircies : pas encore le soleil", false, Rules.isSunny("Éclaircies"));
        check("widget : toute la fenetre", 65, Rules.minutesUntilRain(now, new long[]{now + 3900}, new int[]{4}, Long.MAX_VALUE));

        // Une alerte par episode, au plus une par heure.
        Map<String, Long> s = new HashMap<>();
        check("1re alerte", true, Rules.shouldAlertRain(s, now, 10));
        check("meme episode", false, Rules.shouldAlertRain(s, now + 600, 0));
        check("fin d'episode", false, Rules.shouldAlertRain(s, now + 1200, -1));
        check("reprise trop tot", false, Rules.shouldAlertRain(s, now + 1800, 5));
        check("fin 2", false, Rules.shouldAlertRain(s, now + 2400, -1));
        check("reprise apres 1 h", true, Rules.shouldAlertRain(s, now + 7200, 5));

        // Vigilance : orange/rouge, une fois par departement et phenomene.
        Map<String, Long> v = new HashMap<>();
        check("jaune", false, Rules.shouldAlertVigilance(v, "69", "4", 2));
        check("orange", true, Rules.shouldAlertVigilance(v, "69", "4", 3));
        check("orange repete", false, Rules.shouldAlertVigilance(v, "69", "4", 3));
        check("monte au rouge", true, Rules.shouldAlertVigilance(v, "69", "4", 4));
        check("redescend orange", false, Rules.shouldAlertVigilance(v, "69", "4", 3));
        check("autre departement", true, Rules.shouldAlertVigilance(v, "42", "4", 3));
        check("retour au 69", false, Rules.shouldAlertVigilance(v, "69", "4", 3));
        check("levee", false, Rules.shouldAlertVigilance(v, "69", "4", 1));
        check("nouvel episode", true, Rules.shouldAlertVigilance(v, "69", "4", 3));

        // Indice d'air europeen : 0 bonne ... 5 extremement mauvaise.
        int[] aqi = {0, 20, 21, 40, 60, 61, 80, 81, 100, 101};
        int[] attendu = {0, 0, 1, 1, 2, 3, 3, 4, 4, 5};
        for (int i = 0; i < aqi.length; i++) check("air " + aqi[i], attendu[i], Rules.airLevel(aqi[i]));

        // Pollens : 0 aucun, 1 faible, 2 moyen, 3 eleve.
        check("aucun", 0, Rules.pollenLevel("grass", 0.4));
        check("graminees faible", 1, Rules.pollenLevel("grass", 9));
        check("graminees moyen", 2, Rules.pollenLevel("grass", 10));
        check("graminees eleve", 3, Rules.pollenLevel("grass", 50));
        check("bouleau moyen", 2, Rules.pollenLevel("birch", 50));
        check("ambroisie eleve", 3, Rules.pollenLevel("ragweed", 20));
        check("olivier moyen", 2, Rules.pollenLevel("olive", 150));

        // Une alerte par jour, sauf aggravation.
        Map<String, Long> d = new HashMap<>();
        check("sous le seuil", false, Rules.shouldAlertDaily(d, "air", 2, 3, 100));
        check("air mauvais", true, Rules.shouldAlertDaily(d, "air", 3, 3, 100));
        check("meme jour", false, Rules.shouldAlertDaily(d, "air", 3, 3, 100));
        check("aggravation", true, Rules.shouldAlertDaily(d, "air", 4, 3, 100));
        check("amelioration", false, Rules.shouldAlertDaily(d, "air", 1, 3, 100));
        check("retour le meme jour", false, Rules.shouldAlertDaily(d, "air", 4, 3, 100));
        check("autre pollen", true, Rules.shouldAlertDaily(d, "grass", 3, 3, 100));
        check("lendemain", true, Rules.shouldAlertDaily(d, "air", 3, 3, 101));

        // Choix de l'icone du widget d'apres la description et le code Meteo-France.
        String[][] cas = {
                {"Orages", "p16j", "orage"}, {"Neige faible", "p17j", "neige"},
                {"Pluie faible", "p12n", "pluie"}, {"Averses faibles", "p13bisj", "pluie"},
                {"Bruine / pluie faible", "p10j", "pluie"}, {"Brouillard", "p7j", "brouillard"},
                {"Couvert", "p3bisn", "nuage"}, {"Très nuageux", "p3j", "nuage"},
                {"Eclaircies", "p2j", "eclaircie"}, {"Éclaircies", "p2n", "eclaircie_nuit"},
                {"Ciel voilé", "p4j", "eclaircie"}, {"Ensoleillé", "p1j", "soleil"},
                {"Ciel clair", "p1n", "lune"}};
        for (String[] c : cas) check("icone " + c[0] + " " + c[1], c[2], Rules.weatherKind(c[0], c[1]));

        // Resume des pollens : les plus forts d'abord, deux noms au maximum.
        String[] noms = {"Aulne", "Bouleau", "Graminées", "Ambroisie"};
        check("pollens absents", "Pollens : aucun", Rules.pollenSummary(noms, new int[]{0, 0, 0, 0}));
        check("un pollen", "Pollens : Bouleau moyen", Rules.pollenSummary(noms, new int[]{0, 2, 0, 0}));
        check("tri et reste", "Pollens : Graminées élevé, Bouleau moyen +1",
                Rules.pollenSummary(noms, new int[]{0, 2, 3, 1}));
        check("pas de donnees", "Pollens : indisponibles", Rules.pollenSummary(new String[0], new int[0]));

        // Alerte du soir : une seule decision par jour, a partir de l'heure choisie.
        check("avant l'heure", false, Rules.eveningDue(19 * 60 + 59, 20 * 60, 100, -1));
        check("a l'heure", true, Rules.eveningDue(20 * 60, 20 * 60, 100, -1));
        check("telephone eteint a l'heure", true, Rules.eveningDue(23 * 60, 20 * 60, 100, 99));
        check("deja fait", false, Rules.eveningDue(21 * 60, 20 * 60, 100, 100));
        check("desactivee", false, Rules.eveningDue(21 * 60, -1, 100, -1));

        // Le reveil se cale sur l'heure choisie quand elle est proche.
        long dix = 600000L;
        check("heure lointaine", dix, Rules.nextDelayMs(dix, 18 * 3600, 20 * 60));
        check("heure proche", 245000L, Rules.nextDelayMs(dix, 20 * 3600 - 240, 20 * 60));
        check("heure passee", dix, Rules.nextDelayMs(dix, 20 * 3600 + 1, 20 * 60));
        check("alerte coupee", dix, Rules.nextDelayMs(dix, 20 * 3600 - 240, -1));

        check("neige annoncee", true, Rules.isSnow("Neige faible", 0));
        check("quantite de neige", true, Rules.isSnow("Couvert", 0.4));
        check("pas de neige", false, Rules.isSnow("Pluie faible", 0));

        // Fenetres : gel jusqu'a demain 9 h, neige jusqu'a demain soir.
        java.time.ZoneId paris = java.time.ZoneId.of("Europe/Paris");
        long soir = java.time.ZonedDateTime.of(2026, 11, 27, 20, 0, 0, 0, paris).toEpochSecond();
        long h = 3600;
        // 22 h, 3 h, 8 h, 14 h demain, apres-demain 2 h
        long[] heures = {soir + 2 * h, soir + 7 * h, soir + 12 * h, soir + 18 * h, soir + 30 * h};
        boolean[] sec = {false, false, false, false, false};
        check("rien", null, texte(Rules.nightWarning(soir, paris, heures, new double[]{6, 4, 2, 9, -5}, sec)));
        check("gel", "Risque de gel cette nuit | Jusqu'à -3 °C vers 8 h",
                texte(Rules.nightWarning(soir, paris, heures, new double[]{2, -0.4, -2.6, 5, -8}, sec)));
        check("gel au sol des 1 degre", "Risque de gel cette nuit | Jusqu'à 1 °C vers 3 h",
                texte(Rules.nightWarning(soir, paris, heures, new double[]{3, 1, 2, 9, 9}, sec)));
        check("froid l'apres-midi seulement", null,
                texte(Rules.nightWarning(soir, paris, heures, new double[]{5, 5, 5, -2, -2}, sec)));
        check("neige demain", "Neige à prévoir | Neige prévue demain vers 14 h",
                texte(Rules.nightWarning(soir, paris, heures, new double[]{5, 5, 5, 3, 3},
                        new boolean[]{false, false, false, true, false})));
        check("neige ce soir et gel",
                "Neige et gel à prévoir | Neige prévue ce soir vers 22 h. Gel : jusqu'à -1 °C vers 3 h",
                texte(Rules.nightWarning(soir, paris, heures, new double[]{2, -1, 0, 3, 3},
                        new boolean[]{true, true, false, false, false})));
        check("neige cette nuit", "Neige à prévoir | Neige prévue cette nuit vers 3 h",
                texte(Rules.nightWarning(soir, paris, heures, new double[]{5, 5, 5, 5, 5},
                        new boolean[]{false, true, false, false, false})));
        check("neige apres-demain ignoree", null,
                texte(Rules.nightWarning(soir, paris, heures, new double[]{5, 5, 5, 5, 5},
                        new boolean[]{false, false, false, false, true})));

        if (failures > 0) System.exit(1);
        System.out.println("Tous les tests passent");
    }
}
