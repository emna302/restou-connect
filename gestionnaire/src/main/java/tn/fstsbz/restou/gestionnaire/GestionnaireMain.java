package tn.fstsbz.restou.gestionnaire;

import tn.fstsbz.restou.commun.config.AppConfig;
import tn.fstsbz.restou.commun.dto.CarteDTO;
import tn.fstsbz.restou.commun.dto.MenuDTO;
import tn.fstsbz.restou.commun.dto.VenteDTO;
import tn.fstsbz.restou.commun.exception.CarteIntrouvableException;
import tn.fstsbz.restou.commun.exception.MontantInvalideException;
import tn.fstsbz.restou.commun.rmi.RestoUGestionService;
import tn.fstsbz.restou.commun.util.LogUtil;

import java.rmi.NoSuchObjectException;
import java.rmi.RemoteException;
import java.rmi.registry.LocateRegistry;
import java.rmi.registry.Registry;
import java.rmi.server.UnicastRemoteObject;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Scanner;

/**
 * Application Gestionnaire (Variante V1 : client RMI).
 * Permet de creer/recharger des cartes, publier le menu, consulter les ventes
 * et recevoir les alertes temps reel par rappel RMI (exigence A6).
 */
public class GestionnaireMain {

    private static final String TAG = "GESTIONNAIRE";
    private static final String SERVICE_NAME = "RestoUGestion";

    public static void main(String[] args) throws Exception {
        AppConfig config = AppConfig.load();
        LogUtil.info(TAG, String.format("Connexion RMI vers %s:%d/%s (%s)",
                config.getServerHost(), config.getRmiPort(), SERVICE_NAME, config.getVariant()));

        Registry registry = LocateRegistry.getRegistry(config.getServerHost(), config.getRmiPort());
        RestoUGestionService service = (RestoUGestionService) registry.lookup(SERVICE_NAME);

        GestionnaireCallbackImpl callback = new GestionnaireCallbackImpl();
        service.sabonnerAlertes(callback);
        final boolean[] subscribed = {true};

        LogUtil.info(TAG, "Abonne aux alertes serveur (solde faible & tourniquet hors ligne).");

        Runtime.getRuntime().addShutdownHook(new Thread(() -> {
            if (subscribed[0]) {
                try {
                    service.seDesabonnerAlertes(callback);
                } catch (RemoteException ignored) {
                }
            }
            try {
                UnicastRemoteObject.unexportObject(callback, true);
            } catch (NoSuchObjectException ignored) {
            }
        }));

        try (Scanner scanner = new Scanner(System.in, StandardCharsets.UTF_8)) {
            boolean running = true;
            while (running) {
                printMenu(subscribed[0]);
                String choice = scanner.nextLine().trim();
                try {
                    switch (choice) {
                        case "1" -> creerCarte(scanner, service);
                        case "2" -> rechargerCarte(scanner, service);
                        case "3" -> publierMenu(scanner, service);
                        case "4" -> consulterVentesEtCartes(service);
                        case "5" -> {
                            if (subscribed[0]) {
                                service.seDesabonnerAlertes(callback);
                                subscribed[0] = false;
                                LogUtil.info(TAG, "Desabonne des alertes RMI.");
                            } else {
                                service.sabonnerAlertes(callback);
                                subscribed[0] = true;
                                LogUtil.info(TAG, "Reabonne aux alertes RMI.");
                            }
                        }
                        case "0" -> running = false;
                        default -> System.out.println("Choix invalide.");
                    }
                } catch (MontantInvalideException | CarteIntrouvableException e) {
                    LogUtil.warn(TAG, "Erreur metier : " + e.getMessage());
                } catch (RemoteException e) {
                    LogUtil.warn(TAG, "Serveur RMI inaccessible : " + e.getMessage());
                }
            }
        }

        if (subscribed[0]) {
            try {
                service.seDesabonnerAlertes(callback);
                subscribed[0] = false;
            } catch (RemoteException ignored) {
            }
        }
        try {
            UnicastRemoteObject.unexportObject(callback, true);
        } catch (NoSuchObjectException ignored) {
        }
        LogUtil.info(TAG, "Client Gestionnaire ferme.");
    }

    private static void printMenu(boolean subscribed) {
        System.out.println("\n--- MENU GESTIONNAIRE (RMI) ---");
        System.out.println("1. Creer une carte etudiante");
        System.out.println("2. Recharger une carte");
        System.out.println("3. Publier le menu du jour");
        System.out.println("4. Consulter les ventes du jour et les cartes");
        System.out.println("5. " + (subscribed ? "Se desabonner des alertes" : "Se reabonner aux alertes"));
        System.out.println("0. Quitter");
        System.out.print("Choix : ");
    }

    private static void creerCarte(Scanner scanner, RestoUGestionService service)
            throws RemoteException, MontantInvalideException {
        System.out.print("ID carte (ex: C001) : ");
        String id = scanner.nextLine().trim();
        System.out.print("Nom etudiant : ");
        String nom = scanner.nextLine().trim();
        System.out.print("Solde initial en DT (ex: 2.200) : ");
        double solde = Double.parseDouble(scanner.nextLine().trim().replace(',', '.'));

        CarteDTO carte = service.creerCarte(id, nom, solde);
        LogUtil.info(TAG, "Carte creee : " + carte);
    }

    private static void rechargerCarte(Scanner scanner, RestoUGestionService service)
            throws RemoteException, CarteIntrouvableException, MontantInvalideException {
        System.out.print("ID carte : ");
        String id = scanner.nextLine().trim();
        System.out.print("Montant a ajouter en DT (ex: 1.000) : ");
        double montant = Double.parseDouble(scanner.nextLine().trim().replace(',', '.'));

        CarteDTO carte = service.rechargerCarte(id, montant);
        LogUtil.info(TAG, "Carte rechargee : " + carte);
    }

    private static void publierMenu(Scanner scanner, RestoUGestionService service) throws RemoteException {
        System.out.print("Entree : ");
        String entree = scanner.nextLine().trim();
        System.out.print("Plat principal : ");
        String plat = scanner.nextLine().trim();
        System.out.print("Dessert : ");
        String dessert = scanner.nextLine().trim();

        MenuDTO menu = service.publierMenu(entree, plat, dessert);
        LogUtil.info(TAG, "Menu publie avec succes : " + menu);
    }

    private static void consulterVentesEtCartes(RestoUGestionService service) throws RemoteException {
        List<VenteDTO> ventes = service.consulterVentesDuJour();
        List<CarteDTO> cartes = service.listerCartes();

        LogUtil.info(TAG, String.format("Ventes du jour (%d) :", ventes.size()));
        ventes.forEach(v -> System.out.println("  " + v));
        LogUtil.info(TAG, String.format("Cartes enregistrees (%d) :", cartes.size()));
        cartes.forEach(c -> System.out.println("  " + c));
    }
}
