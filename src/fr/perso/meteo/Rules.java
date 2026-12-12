package fr.perso.meteo;

import java.util.Map;

/** Regles d'alerte, sans dependance Android pour etre testables sur le PC. */
public final class Rules {
    /** Minutes avant la pluie dans l'heure (0 = en cours), ou -1. Niveaux : 0 inconnu, 1 sec, 2 a 4 pluie. */
    public static int minutesUntilRain(long nowSec, long[] times, int[] levels) {
        return minutesUntilRain(nowSec, times, levels, 3600);
    }

    /** Idem jusqu'a limitSec : le widget, comme l'appli, montre toute la fenetre de Meteo-France (~1 h 10). */
    public static int minutesUntilRain(long nowSec, long[] times, int[] levels, long limitSec) {
        for (int i = 0; i < times.length; i++) {
            long delta = times[i] - nowSec;
            if (levels[i] >= 2 && delta > -300 && delta <= limitSec) {
                return (int) (Math.max(0, delta) / 60);
            }
        }
        return -1;
    }

    /** Intensite la plus forte de l'episode qui commence (2 faible, 3 moderee, 4 forte), 0 sans pluie. */
    public static int rainIntensity(long nowSec, long[] times, int[] levels, long limitSec) {
        int max = 0;
        for (int i = 0; i < times.length; i++) {
            long delta = times[i] - nowSec;
            if (max == 0) {
                if (levels[i] >= 2 && delta > -300 && delta <= limitSec) max = levels[i];
            } else if (levels[i] >= 2) {
                max = Math.max(max, levels[i]);
            } else {
                break; // fin de l'episode
            }
        }
        return max;
    }

    public static String intensityName(int level) {
        switch (level) {
            case 2: return "faible";
            case 3: return "modérée";
            case 4: return "forte";
            default: return "";
        }
    }

    /** "Pluie forte" ; "Pluie" si l'intensite est inconnue. */
    public static String rainKind(int level) {
        return level >= 2 ? "Pluie " + intensityName(level) : "Pluie";
    }

    /** Phrase lue a voix haute avec l'alerte. */
    public static String rainSpeech(int minutes, int level) {
        if (minutes <= 0) return rainKind(level) + " en cours.";
        return rainKind(level) + " dans " + (minutes == 1 ? "une minute" : minutes + " minutes") + ".";
    }

    public static boolean isSunny(String description) {
        String d = description.toLowerCase(java.util.Locale.FRANCE);
        return d.contains("ensoleillé") || d.contains("ciel clair") || d.contains("ciel dégagé")
                || d.contains("peu nuageux");
    }

    /**
     * Jour (1 a 5) du plus grand ecart de maximale avec aujourd'hui (indice 0), s'il atteint 4 degres
     * dans un sens ou dans l'autre ; 0 sinon. NaN : jour inconnu.
     */
    public static int temperatureTrendDay(double[] max) {
        if (max.length == 0 || Double.isNaN(max[0])) return 0;
        int best = 0;
        double gap = 0;
        for (int i = 1; i < Math.min(max.length, 6); i++) {
            double g = Math.abs(max[i] - max[0]);
            if (!Double.isNaN(g) && g >= 4 && g > gap) {
                gap = g;
                best = i;
            }
        }
        return best;
    }

    /** Premier jour de soleil apres au moins deux jours sans (aujourd'hui compris), 2 a 5 ; 0 sinon. */
    public static int sunReturnDay(String[] descriptions) {
        for (int i = 0; i < Math.min(descriptions.length, 6); i++) {
            if (isSunny(descriptions[i])) return i >= 2 ? i : 0;
        }
        return 0;
    }

    /** "v1.19" plus recent que "1.18" ? Compare les nombres un par un. */
    public static boolean isNewerVersion(String remote, String local) {
        String[] r = remote.replaceFirst("^[vV]", "").split("\\."), l = local.replaceFirst("^[vV]", "").split("\\.");
        for (int i = 0; i < Math.max(r.length, l.length); i++) {
            int a, b;
            try {
                a = i < r.length ? Integer.parseInt(r[i].trim()) : 0;
                b = i < l.length ? Integer.parseInt(l[i].trim()) : 0;
            } catch (NumberFormatException e) {
                return false;
            }
            if (a != b) return a > b;
        }
        return false;
    }

    /** Une alerte par episode de pluie, et au plus une par heure. */
    public static boolean shouldAlertRain(Map<String, Long> state, long nowSec, int minutes) {
        if (minutes < 0) {
            state.remove("rainActive");
            return false;
        }
        if (state.containsKey("rainActive")) return false;
        state.put("rainActive", 1L);
        Long last = state.get("rainLast");
        if (last != null && nowSec - last < 3600) return false;
        state.put("rainLast", nowSec);
        return true;
    }

    /** Indice europeen : 0 bonne, 1 correcte, 2 moyenne, 3 mauvaise, 4 tres mauvaise, 5 extremement mauvaise. */
    public static int airLevel(double europeanAqi) {
        int[] upper = {20, 40, 60, 80, 100};
        for (int i = 0; i < upper.length; i++) {
            if (europeanAqi <= upper[i]) return i;
        }
        return upper.length;
    }

    /** 0 aucun, 1 faible, 2 moyen, 3 eleve. Seuils indicatifs en grains/m3, sans valeur medicale. */
    public static int pollenLevel(String pollen, double grains) {
        if (grains < 1) return 0;
        double medium = 10, high = 50; // graminees, armoise
        if (pollen.equals("alder") || pollen.equals("birch")) {
            high = 100;
        } else if (pollen.equals("olive")) {
            medium = 50;
            high = 200;
        } else if (pollen.equals("ragweed")) {
            medium = 5;
            high = 20;
        }
        return grains >= high ? 3 : grains >= medium ? 2 : 1;
    }

    /** Au plus une alerte par jour et par sujet, sauf si le niveau depasse celui deja signale. */
    public static boolean shouldAlertDaily(Map<String, Long> state, String key, int level, int threshold, long day) {
        if (level < threshold) return false;
        Long previous = state.get("env:" + key);
        if (previous != null && previous / 10 == day && level <= previous % 10) return false;
        state.put("env:" + key, day * 10 + level);
        return true;
    }

    /** Famille d'icone, d'apres la description Meteo-France ; un code finissant par n signale la nuit. */
    public static String weatherKind(String description, String icon) {
        String d = description.toLowerCase(java.util.Locale.FRANCE);
        boolean night = icon.endsWith("n");
        if (d.contains("orage")) return "orage";
        if (d.contains("neige") || d.contains("grésil") || d.contains("grêle")) return "neige";
        if (d.contains("pluie") || d.contains("averse") || d.contains("bruine") || d.contains("verglaç")) return "pluie";
        if (d.contains("brouillard") || d.contains("brume")) return "brouillard";
        if (d.contains("couvert") || d.contains("très nuageux")) return "nuage";
        if (d.contains("claircie") || d.contains("nuageux") || d.contains("voil") || d.contains("variable")) {
            return night ? "eclaircie_nuit" : "eclaircie";
        }
        return night ? "lune" : "soleil";
    }

    /** Les pollens detectes, les plus forts d'abord ; deux noms au maximum pour tenir sur une ligne. */
    public static String pollenSummary(String[] names, int[] levels) {
        if (names.length == 0) return "Pollens : indisponibles";
        String[] labels = {"", "faible", "moyen", "élevé"};
        StringBuilder out = new StringBuilder();
        int shown = 0, more = 0;
        for (int level = 3; level >= 1; level--) {
            for (int i = 0; i < names.length; i++) {
                if (levels[i] != level) continue;
                if (shown == 2) {
                    more++;
                    continue;
                }
                out.append(shown++ == 0 ? "" : ", ").append(names[i]).append(' ').append(labels[level]);
            }
        }
        if (shown == 0) return "Pollens : aucun";
        return "Pollens : " + out + (more > 0 ? " +" + more : "");
    }

    /** Alerte du soir : a examiner une fois par jour, des que l'heure choisie est passee (-1 : desactivee). */
    public static boolean eveningDue(int nowMinutes, int chosenMinutes, long today, long doneDay) {
        return chosenMinutes >= 0 && nowMinutes >= chosenMinutes && doneDay != today;
    }

    /** Delai avant le prochain reveil : la periode habituelle, raccourcie si l'heure choisie tombe avant. */
    public static long nextDelayMs(long periodMs, int nowSeconds, int chosenMinutes) {
        long wait = (chosenMinutes * 60L - nowSeconds) * 1000;
        return chosenMinutes >= 0 && wait > 0 ? Math.min(periodMs, wait + 5000) : periodMs;
    }

    public static boolean isSnow(String description, double amount) {
        return amount > 0 || description.toLowerCase(java.util.Locale.FRANCE).contains("neige");
    }

    /**
     * {titre, texte} s'il faut prevenir, sinon null. Gel : 1 degre ou moins d'ici demain 9 h
     * (le sol peut geler avant que l'air n'atteigne 0). Neige : d'ici la fin de la journee de demain.
     */
    public static String[] nightWarning(long now, java.time.ZoneId zone, long[] times, double[] temps, boolean[] snow) {
        java.time.LocalDate today = java.time.Instant.ofEpochSecond(now).atZone(zone).toLocalDate();
        long frostEnd = today.plusDays(1).atTime(9, 0).atZone(zone).toEpochSecond();
        long snowEnd = today.plusDays(2).atStartOfDay(zone).toEpochSecond();
        int coldest = -1, firstSnow = -1;
        for (int i = 0; i < times.length; i++) {
            if (times[i] <= now - 3600) continue; // heure deja terminee
            if (times[i] <= frostEnd && (coldest < 0 || temps[i] < temps[coldest])) coldest = i;
            if (times[i] < snowEnd && snow[i] && firstSnow < 0) firstSnow = i;
        }
        boolean frost = coldest >= 0 && temps[coldest] <= 1;
        if (!frost && firstSnow < 0) return null;
        String low = !frost ? "" : Math.round(temps[coldest]) + " °C vers " + hour(times[coldest], zone) + " h";
        if (firstSnow < 0) return new String[]{"Risque de gel cette nuit", "Jusqu'à " + low};
        java.time.ZonedDateTime at = java.time.Instant.ofEpochSecond(times[firstSnow]).atZone(zone);
        String when = at.toLocalDate().equals(today) ? (at.getHour() >= 18 ? "ce soir" : "aujourd'hui")
                : at.getHour() < 6 ? "cette nuit" : "demain";
        String text = "Neige prévue " + when + " vers " + at.getHour() + " h";
        if (!frost) return new String[]{"Neige à prévoir", text};
        return new String[]{"Neige et gel à prévoir", text + ". Gel : jusqu'à " + low};
    }

    private static int hour(long time, java.time.ZoneId zone) {
        return java.time.Instant.ofEpochSecond(time).atZone(zone).getHour();
    }

    /** Alerte orange (3) ou rouge (4) : une fois par departement et phenomene, sauf si le niveau monte. */
    public static boolean shouldAlertVigilance(Map<String, Long> state, String dept, String phenomenon, int color) {
        String key = "vig:" + dept + ":" + phenomenon;
        if (color < 3) {
            state.remove(key);
            return false;
        }
        Long previous = state.get(key);
        if (previous != null && color <= previous) return false;
        state.put(key, (long) color);
        return true;
    }
}
