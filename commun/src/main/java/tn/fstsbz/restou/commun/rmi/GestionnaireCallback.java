package tn.fstsbz.restou.commun.rmi;

import java.rmi.Remote;
import java.rmi.RemoteException;

/**
 * Interface de rappel (observer RMI) implementee par l'application Gestionnaire (Variante V1, A6).
 * Le serveur appelle onAlerte lors d'un solde faible (< S) ou d'un tourniquet hors ligne (> 6 s).
 */
public interface GestionnaireCallback extends Remote {

    /**
     * Notification asynchrone envoyee par le serveur.
     *
     * @param typeAlerte type d'alerte (ex: SOLDE_FAIBLE, TOURNIQUET_HORS_LIGNE, INFO)
     * @param message    description detaillee de l'evenement
     * @param horodatage horodatage de l'alerte cote serveur
     */
    void onAlerte(String typeAlerte, String message, String horodatage) throws RemoteException;
}
