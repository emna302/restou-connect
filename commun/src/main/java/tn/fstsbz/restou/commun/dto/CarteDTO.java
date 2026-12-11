package tn.fstsbz.restou.commun.dto;

import tn.fstsbz.restou.commun.util.MontantUtil;

import java.io.Serializable;

/**
 * Objet de transfert serialisable representant une carte etudiante RestoU.
 * Utilise par l'interface RMI du gestionnaire (exigence A6).
 */
public class CarteDTO implements Serializable {
    private static final long serialVersionUID = 1L;

    private final String idCarte;
    private final String nomEtudiant;
    private final long soldeMillimes;
    private final int ticketsAchetesJour;
    private final int ticketsDisponibles;
    private final String dateJour;

    public CarteDTO(String idCarte, String nomEtudiant, long soldeMillimes,
                    int ticketsAchetesJour, int ticketsDisponibles, String dateJour) {
        this.idCarte = idCarte;
        this.nomEtudiant = nomEtudiant;
        this.soldeMillimes = soldeMillimes;
        this.ticketsAchetesJour = ticketsAchetesJour;
        this.ticketsDisponibles = ticketsDisponibles;
        this.dateJour = dateJour;
    }

    public String getIdCarte() { return idCarte; }
    public String getNomEtudiant() { return nomEtudiant; }
    public long getSoldeMillimes() { return soldeMillimes; }
    public double getSoldeDt() { return MontantUtil.millimesToDt(soldeMillimes); }
    public int getTicketsAchetesJour() { return ticketsAchetesJour; }
    public int getTicketsDisponibles() { return ticketsDisponibles; }
    public String getDateJour() { return dateJour; }

    @Override
    public String toString() {
        return String.format("Carte[%s | %s | solde=%s | achetes=%d | dispo=%d | date=%s]",
                idCarte, nomEtudiant, MontantUtil.formatDt(soldeMillimes),
                ticketsAchetesJour, ticketsDisponibles, dateJour);
    }
}
