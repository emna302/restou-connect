package tn.fstsbz.restou.commun.dto;

import tn.fstsbz.restou.commun.util.MontantUtil;

import java.io.Serializable;

/**
 * Objet de transfert serialisable representant une vente de ticket.
 */
public class VenteDTO implements Serializable {
    private static final long serialVersionUID = 1L;

    private final String idVente;
    private final String idCarte;
    private final String requestId;
    private final long montantMillimes;
    private final long soldeApresMillimes;
    private final String horodatage;

    public VenteDTO(String idVente, String idCarte, String requestId,
                    long montantMillimes, long soldeApresMillimes, String horodatage) {
        this.idVente = idVente;
        this.idCarte = idCarte;
        this.requestId = requestId;
        this.montantMillimes = montantMillimes;
        this.soldeApresMillimes = soldeApresMillimes;
        this.horodatage = horodatage;
    }

    public String getIdVente() { return idVente; }
    public String getIdCarte() { return idCarte; }
    public String getRequestId() { return requestId; }
    public long getMontantMillimes() { return montantMillimes; }
    public long getSoldeApresMillimes() { return soldeApresMillimes; }
    public String getHorodatage() { return horodatage; }

    @Override
    public String toString() {
        return String.format("Vente[%s | carte=%s | montant=%s | soldeApres=%s | req=%s | %s]",
                idVente, idCarte, MontantUtil.formatDt(montantMillimes),
                MontantUtil.formatDt(soldeApresMillimes), requestId, horodatage);
    }
}
