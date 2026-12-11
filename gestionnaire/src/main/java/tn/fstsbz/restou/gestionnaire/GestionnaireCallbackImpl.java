package tn.fstsbz.restou.gestionnaire;

import tn.fstsbz.restou.commun.rmi.GestionnaireCallback;
import tn.fstsbz.restou.commun.util.LogUtil;

import java.rmi.RemoteException;
import java.rmi.server.UnicastRemoteObject;

/**
 * Implementation locale de l'observateur RMI (exigence A6).
 * Recoit les alertes poussees par le serveur (solde faible < S, tourniquet hors ligne).
 */
public class GestionnaireCallbackImpl extends UnicastRemoteObject implements GestionnaireCallback {

    private static final String TAG = "GEST-ALERTE";

    public GestionnaireCallbackImpl() throws RemoteException {
        super(0);
    }

    @Override
    public void onAlerte(String typeAlerte, String message, String horodatage) throws RemoteException {
        LogUtil.warn(TAG, String.format("[%s] %s (emis a %s)", typeAlerte, message, horodatage));
    }
}
