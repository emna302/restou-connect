package tn.fstsbz.restou.serveur.core;

import tn.fstsbz.restou.commun.dto.CarteDTO;

import java.time.LocalDate;
import java.util.concurrent.locks.ReentrantLock;

/**
 * Etat interne mutable d'une carte etudiante protege par son propre ReentrantLock (A3).
 * Le verrouillage fin par carte evite toute contention globale tout en empechant
 * le double debit ou le depassement de Lmax sous acces concurrent.
 */
final class CarteState {

    private final ReentrantLock lock = new ReentrantLock();
    private final String idCarte;
    private final String nomEtudiant;
    private long soldeMillimes;
    private int ticketsAchetesJour;
    private int ticketsDisponibles;
    private String dateJour;

    CarteState(String idCarte, String nomEtudiant, long soldeMillimes,
               int ticketsAchetesJour, int ticketsDisponibles, String dateJour) {
        this.idCarte = idCarte;
        this.nomEtudiant = nomEtudiant;
        this.soldeMillimes = soldeMillimes;
        this.ticketsAchetesJour = ticketsAchetesJour;
        this.ticketsDisponibles = ticketsDisponibles;
        this.dateJour = dateJour;
    }

    static CarteState fromDTO(CarteDTO dto) {
        return new CarteState(
                dto.getIdCarte(),
                dto.getNomEtudiant(),
                dto.getSoldeMillimes(),
                dto.getTicketsAchetesJour(),
                dto.getTicketsDisponibles(),
                dto.getDateJour()
        );
    }

    ReentrantLock lock() {
        return lock;
    }

    /** Reinitialise les compteurs journaliers si la date courante a change. */
    void resetSiNouveauJour(String aujourdhui) {
        if (!aujourdhui.equals(this.dateJour)) {
            this.ticketsAchetesJour = 0;
            this.ticketsDisponibles = 0;
            this.dateJour = aujourdhui;
        }
    }

    String getIdCarte() { return idCarte; }
    String getNomEtudiant() { return nomEtudiant; }
    long getSoldeMillimes() { return soldeMillimes; }
    int getTicketsAchetesJour() { return ticketsAchetesJour; }
    int getTicketsDisponibles() { return ticketsDisponibles; }
    String getDateJour() { return dateJour; }

    void crediter(long montantMillimes) {
        this.soldeMillimes += montantMillimes;
    }

    void debiterPourTicket(long prixTicketMillimes) {
        this.soldeMillimes -= prixTicketMillimes;
        this.ticketsAchetesJour += 1;
        this.ticketsDisponibles += 1;
    }

    boolean consommerTicketPassage() {
        if (this.ticketsDisponibles <= 0) {
            return false;
        }
        this.ticketsDisponibles -= 1;
        return true;
    }

    CarteDTO toDTO() {
        return new CarteDTO(idCarte, nomEtudiant, soldeMillimes,
                ticketsAchetesJour, ticketsDisponibles,
                dateJour != null ? dateJour : LocalDate.now().toString());
    }
}
