package tn.fstsbz.restou.commun.util;

import java.util.Locale;

/**
 * Conversions exactes entre dinars tunisiens (DT) et millimes (entiers).
 * Utiliser des millimes (1 DT = 1000 millimes) evite toute erreur d'arrondi
 * flottant lors de debits repetes de 0,200 DT.
 */
public final class MontantUtil {

    public static final long MILLIMES_PAR_DT = 1000L;
    public static final long PRIX_TICKET_MILLIMES = 200L;

    private MontantUtil() {
    }

    /** Convertit un montant en DT (double) vers des millimes arrondis. */
    public static long dtToMillimes(double dt) {
        return Math.round(dt * MILLIMES_PAR_DT);
    }

    /** Convertit des millimes vers des DT (double). */
    public static double millimesToDt(long millimes) {
        return millimes / (double) MILLIMES_PAR_DT;
    }

    /** Formate des millimes en chaine lisible avec point decimal (ex. "1.800 DT"). */
    public static String formatDt(long millimes) {
        return String.format(Locale.ROOT, "%.3f DT", millimesToDt(millimes));
    }
}
