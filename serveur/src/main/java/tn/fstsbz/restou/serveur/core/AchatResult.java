package tn.fstsbz.restou.serveur.core;

/** Resultat d'un achat de ticket (utilise aussi comme reponse memorisee pour A5). */
public record AchatResult(
        String idCarte,
        String requestId,
        String idVente,
        long soldeApresMillimes,
        int ticketsAchetesJour,
        int ticketsDisponibles,
        int lmax,
        boolean alerteSoldeFaible,
        boolean dejaTraite,
        String message
) {
    public AchatResult asReplay() {
        return new AchatResult(
                idCarte, requestId, idVente, soldeApresMillimes,
                ticketsAchetesJour, ticketsDisponibles, lmax,
                alerteSoldeFaible, true,
                message + " [REJEU AT-MOST-ONCE]"
        );
    }
}
