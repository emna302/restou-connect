package tn.fstsbz.restou.commun.rmi;

import tn.fstsbz.restou.commun.dto.CarteDTO;
import tn.fstsbz.restou.commun.dto.MenuDTO;
import tn.fstsbz.restou.commun.dto.VenteDTO;
import tn.fstsbz.restou.commun.exception.CarteIntrouvableException;
import tn.fstsbz.restou.commun.exception.MontantInvalideException;

import java.rmi.Remote;
import java.rmi.RemoteException;
import java.util.List;

/**
 * Interface RMI d'administration reservee au Gestionnaire (Variante V1, exigence A6).
 */
public interface RestoUGestionService extends Remote {

    CarteDTO creerCarte(String idCarte, String nomEtudiant, double soldeInitialDt)
            throws RemoteException, MontantInvalideException;

    CarteDTO rechargerCarte(String idCarte, double montantDt)
            throws RemoteException, CarteIntrouvableException, MontantInvalideException;

    MenuDTO publierMenu(String entree, String platPrincipal, String dessert)
            throws RemoteException;

    List<VenteDTO> consulterVentesDuJour() throws RemoteException;

    List<CarteDTO> listerCartes() throws RemoteException;

    void sabonnerAlertes(GestionnaireCallback callback) throws RemoteException;

    void seDesabonnerAlertes(GestionnaireCallback callback) throws RemoteException;
}
