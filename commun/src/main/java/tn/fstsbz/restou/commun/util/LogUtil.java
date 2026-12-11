package tn.fstsbz.restou.commun.util;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;

/**
 * Utilitaire simple de journalisation horodatee (exigence A8).
 * Produit des lignes uniformes de la forme :
 * [2026-12-04 19:45:12.123] [SERVEUR] Message...
 */
public final class LogUtil {

    private static final DateTimeFormatter FORMATTER =
            DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss.SSS");

    private LogUtil() {
    }

    /** Retourne l'horodatage courant formate. */
    public static String now() {
        return LocalDateTime.now().format(FORMATTER);
    }

    /** Affiche un message informatif horodate sur la sortie standard. */
    public static void info(String composant, String message) {
        System.out.printf("[%s] [%s] %s%n", now(), composant, message);
    }

    /** Affiche un avertissement ou erreur horodate sur la sortie erreur. */
    public static void warn(String composant, String message) {
        System.err.printf("[%s] [%s] [ALERTE] %s%n", now(), composant, message);
    }
}
