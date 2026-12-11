package tn.fstsbz.restou.commun.exception;

import tn.fstsbz.restou.commun.util.MontantUtil;

/** Exception metier levee lorsque le solde ne couvre pas le prix du ticket (0.200 DT). */
public class SoldeInsuffisantException extends Exception {
    private static final long serialVersionUID = 1L;

    private final long soldeActuelMillimes;
    private final long prixTicketMillimes;

    public SoldeInsuffisantException(String idCarte, long soldeActuelMillimes, long prixTicketMillimes) {
        super(String.format("Solde insuffisant pour la carte %s (%s disponible, %s requis)",
                idCarte, MontantUtil.formatDt(soldeActuelMillimes), MontantUtil.formatDt(prixTicketMillimes)));
        this.soldeActuelMillimes = soldeActuelMillimes;
        this.prixTicketMillimes = prixTicketMillimes;
    }

    public long getSoldeActuelMillimes() { return soldeActuelMillimes; }
    public long getPrixTicketMillimes() { return prixTicketMillimes; }
}
