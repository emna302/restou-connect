package tn.fstsbz.restou.serveur.core;

/** Resultat de la validation d'un passage au tourniquet (protocole TCP A1). */
public record PassageResult(
        boolean autorise,
        String idCarte,
        int ticketsRestants,
        String motifErreur
) {
    public String toTcpLine() {
        if (autorise) {
            return "OK " + idCarte + " TICKETS_RESTANTS=" + ticketsRestants;
        }
        return "ERR " + motifErreur;
    }
}
