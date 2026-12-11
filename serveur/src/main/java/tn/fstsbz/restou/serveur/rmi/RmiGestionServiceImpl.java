package tn.fstsbz.restou.serveur.rmi;

import tn.fstsbz.restou.commun.dto.CarteDTO;
import tn.fstsbz.restou.commun.dto.MenuDTO;
import tn.fstsbz.restou.commun.dto.VenteDTO;
import tn.fstsbz.restou.commun.exception.CarteIntrouvableException;
import tn.fstsbz.restou.commun.exception.MontantInvalideException;
import tn.fstsbz.restou.commun.rmi.GestionnaireCallback;
import tn.fstsbz.restou.commun.rmi.RestoUGestionService;
import tn.fstsbz.restou.commun.util.LogUtil;
import tn.fstsbz.restou.serveur.core.RestoUCoreService;

import java.rmi.NoSuchObjectException;
import java.rmi.RemoteException;
import java.rmi.registry.LocateRegistry;
import java.rmi.registry.Registry;
import java.rmi.server.UnicastRemoteObject;
import java.util.List;

/**
 * Implementation du service RMI d'administration pour le Gestionnaire (Variante V1, exigence A6).
 */
public class RmiGestionServiceImpl extends UnicastRemoteObject implements RestoUGestionService {

    public static final String BINDING_NAME = "RestoUGestion";
    private static final String TAG = "RMI";

    private final RestoUCoreService core;
    private Registry registry;

    public RmiGestionServiceImpl(RestoUCoreService core) throws RemoteException {
        super(0);
        this.core = core;
    }

    public void startRegistry(int rmiPort) throws RemoteException {
        this.registry = LocateRegistry.createRegistry(rmiPort);
        this.registry.rebind(BINDING_NAME, this);
        LogUtil.info(TAG, "Registre RMI demarre sur le port " + rmiPort + " (service '" + BINDING_NAME + "')");
    }

    public void stop() {
        try {
            if (registry != null) {
                try {
                    registry.unbind(BINDING_NAME);
                } catch (Exception ignored) {
                }
            }
            UnicastRemoteObject.unexportObject(this, true);
        } catch (NoSuchObjectException ignored) {
        }
        LogUtil.info(TAG, "Service RMI arrete.");
    }

    @Override
    public CarteDTO creerCarte(String idCarte, String nomEtudiant, double soldeInitialDt)
            throws RemoteException, MontantInvalideException {
        core.simulerDelaiReseau();
        return core.creerCarte(idCarte, nomEtudiant, soldeInitialDt);
    }

    @Override
    public CarteDTO rechargerCarte(String idCarte, double montantDt)
            throws RemoteException, CarteIntrouvableException, MontantInvalideException {
        core.simulerDelaiReseau();
        return core.rechargerCarte(idCarte, montantDt);
    }

    @Override
    public MenuDTO publierMenu(String entree, String platPrincipal, String dessert) throws RemoteException {
        core.simulerDelaiReseau();
        return core.publierMenu(entree, platPrincipal, dessert);
    }

    @Override
    public List<VenteDTO> consulterVentesDuJour() throws RemoteException {
        core.simulerDelaiReseau();
        return core.consulterVentesDuJour();
    }

    @Override
    public List<CarteDTO> listerCartes() throws RemoteException {
        core.simulerDelaiReseau();
        return core.listerCartes();
    }

    @Override
    public void sabonnerAlertes(GestionnaireCallback callback) throws RemoteException {
        core.sabonnerAlertes(callback);
    }

    @Override
    public void seDesabonnerAlertes(GestionnaireCallback callback) throws RemoteException {
        core.seDesabonnerAlertes(callback);
    }
}
