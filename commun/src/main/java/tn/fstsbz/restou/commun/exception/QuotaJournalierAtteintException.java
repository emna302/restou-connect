package tn.fstsbz.restou.commun.exception;

/** Exception metier levee lorsqu'un etudiant atteint le plafond journalier Lmax. */
public class QuotaJournalierAtteintException extends Exception {
    private static final long serialVersionUID = 1L;

    private final int ticketsAchetes;
    private final int lmax;

    public QuotaJournalierAtteintException(String idCarte, int ticketsAchetes, int lmax) {
        super(String.format("Quota journalier Lmax=%d atteint pour la carte %s (%d tickets achetes aujourd'hui)",
                lmax, idCarte, ticketsAchetes));
        this.ticketsAchetes = ticketsAchetes;
        this.lmax = lmax;
    }

    public int getTicketsAchetes() { return ticketsAchetes; }
    public int getLmax() { return lmax; }
}
