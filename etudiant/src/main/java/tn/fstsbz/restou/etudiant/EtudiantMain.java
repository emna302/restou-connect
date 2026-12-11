package tn.fstsbz.restou.etudiant;

import io.grpc.ManagedChannel;
import io.grpc.ManagedChannelBuilder;
import io.grpc.StatusRuntimeException;
import io.grpc.stub.StreamObserver;
import tn.fstsbz.restou.commun.config.AppConfig;
import tn.fstsbz.restou.commun.util.LogUtil;
import tn.fstsbz.restou.grpc.AcheterTicketRequest;
import tn.fstsbz.restou.grpc.AcheterTicketResponse;
import tn.fstsbz.restou.grpc.ConsulterSoldeRequest;
import tn.fstsbz.restou.grpc.EtudiantServiceGrpc;
import tn.fstsbz.restou.grpc.MenuNotification;
import tn.fstsbz.restou.grpc.SoldeResponse;
import tn.fstsbz.restou.grpc.SuivreMenusRequest;

import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.Scanner;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

/**
 * Application Etudiant (Variante V1 : client gRPC).
 * - Utilise withDeadlineAfter sur les appels unaires (A7).
 * - Genere un requestId UUID sur AcheterTicket et permet le rejeu (A5).
 * - Ecoute en arriere-plan le flux serveur SuivreMenus (A7).
 */
public class EtudiantMain {

    private static final String TAG = "ETUDIANT";

    private final AppConfig config;
    private final ManagedChannel channel;
    private final EtudiantServiceGrpc.EtudiantServiceBlockingStub blockingStub;
    private final EtudiantServiceGrpc.EtudiantServiceStub asyncStub;

    private String lastCardId;
    private String lastRequestId;

    public EtudiantMain(AppConfig config) {
        this.config = config;
        this.channel = ManagedChannelBuilder
                .forAddress(config.getServerHost(), config.getGrpcPort())
                .usePlaintext()
                .build();
        this.blockingStub = EtudiantServiceGrpc.newBlockingStub(channel);
        this.asyncStub = EtudiantServiceGrpc.newStub(channel);
    }

    public static void main(String[] args) {
        AppConfig config = AppConfig.load();
        LogUtil.info(TAG, String.format("Client Etudiant gRPC -> %s:%d (deadline=%dms, %s)",
                config.getServerHost(), config.getGrpcPort(), config.getGrpcDeadlineMs(), config.getVariant()));

        EtudiantMain app = new EtudiantMain(config);
        app.startMenuStream();
        app.runInteractiveLoop();
    }

    /** Abonnement asynchrone au flux serveur SuivreMenus (A7). */
    private void startMenuStream() {
        SuivreMenusRequest req = SuivreMenusRequest.newBuilder()
                .setIdEtudiant("etudiant-cli")
                .build();

        asyncStub.suivreMenus(req, new StreamObserver<>() {
            @Override
            public void onNext(MenuNotification menu) {
                LogUtil.info(TAG, String.format(
                        "[MENU DU JOUR %s] Entree: %s | Plat: %s | Dessert: %s (publie a %s)",
                        menu.getDateJour(), menu.getEntree(), menu.getPlatPrincipal(),
                        menu.getDessert(), menu.getHorodatagePublication()));
            }

            @Override
            public void onError(Throwable t) {
                LogUtil.warn(TAG, "Flux SuivreMenus interrompu : " + formatGrpcError(t));
            }

            @Override
            public void onCompleted() {
                LogUtil.info(TAG, "Flux SuivreMenus termine par le serveur.");
            }
        });
    }

    private void runInteractiveLoop() {
        try (Scanner scanner = new Scanner(System.in, StandardCharsets.UTF_8)) {
            boolean running = true;
            while (running) {
                printMenu();
                String choice = scanner.nextLine().trim();
                switch (choice) {
                    case "1" -> consulterSolde(scanner);
                    case "2" -> acheterTicket(scanner);
                    case "3" -> rejouerDernierAchat();
                    case "4" -> testerDeadlineCourt(scanner);
                    case "5" -> testerCarteInexistante();
                    case "0" -> running = false;
                    default -> System.out.println("Choix invalide.");
                }
            }
        } finally {
            shutdown();
        }
    }

    private void printMenu() {
        System.out.println("\n--- MENU ETUDIANT (gRPC) ---");
        System.out.println("1. Consulter solde d'une carte");
        System.out.println("2. Acheter un ticket (0.200 DT, nouvel UUID)");
        System.out.println("3. Rejouer le dernier achat (meme requestId - test A5)");
        System.out.println("4. Tester deadline courte 50ms (test A5/A7)");
        System.out.println("5. Tester carte inexistante (test NOT_FOUND)");
        System.out.println("0. Quitter");
        System.out.print("Choix : ");
    }

    private void consulterSolde(Scanner scanner) {
        System.out.print("ID carte (ex: C001) : ");
        String idCarte = scanner.nextLine().trim();
        try {
            SoldeResponse resp = blockingStub
                    .withDeadlineAfter(config.getGrpcDeadlineMs(), TimeUnit.MILLISECONDS)
                    .consulterSolde(ConsulterSoldeRequest.newBuilder().setIdCarte(idCarte).build());

            LogUtil.info(TAG, String.format(Locale.ROOT,
                    "Carte %s (%s) | Solde=%.3f DT | Achetes=%d/%d | Disponibles=%d%s",
                    resp.getIdCarte(), resp.getNomEtudiant(), resp.getSoldeDt(),
                    resp.getTicketsAchetesJour(), resp.getLmax(), resp.getTicketsDisponibles(),
                    resp.getAlerteSoldeFaible()
                            ? String.format(Locale.ROOT, " [ALERTE SOLDE < %.3f DT]", resp.getSeuilAlerteDt())
                            : ""));
        } catch (StatusRuntimeException e) {
            LogUtil.warn(TAG, "Erreur gRPC ConsulterSolde : " + formatGrpcError(e));
        }
    }

    private void acheterTicket(Scanner scanner) {
        System.out.print("ID carte (ex: C001) : ");
        String idCarte = scanner.nextLine().trim();
        String requestId = UUID.randomUUID().toString();
        this.lastCardId = idCarte;
        this.lastRequestId = requestId;
        executeAchat(idCarte, requestId, config.getGrpcDeadlineMs());
    }

    private void rejouerDernierAchat() {
        if (lastCardId == null || lastRequestId == null) {
            System.out.println("Aucun achat precedent a rejouer. Faites d'abord l'option 2.");
            return;
        }
        LogUtil.info(TAG, String.format("Rejeu du meme requestId=%s pour carte=%s...", lastRequestId, lastCardId));
        executeAchat(lastCardId, lastRequestId, config.getGrpcDeadlineMs());
    }

    private void testerDeadlineCourt(Scanner scanner) {
        System.out.print("ID carte (ex: C001) : ");
        String idCarte = scanner.nextLine().trim();
        try {
            LogUtil.info(TAG, "Appel ConsulterSolde avec withDeadlineAfter(50ms)...");
            blockingStub
                    .withDeadlineAfter(50, TimeUnit.MILLISECONDS)
                    .consulterSolde(ConsulterSoldeRequest.newBuilder().setIdCarte(idCarte).build());
            LogUtil.info(TAG, "Reponse recue dans les 50ms.");
        } catch (StatusRuntimeException e) {
            LogUtil.warn(TAG, "Deadline depassee comme prevu : " + formatGrpcError(e));
        }
    }

    private void testerCarteInexistante() {
        try {
            blockingStub
                    .withDeadlineAfter(config.getGrpcDeadlineMs(), TimeUnit.MILLISECONDS)
                    .consulterSolde(ConsulterSoldeRequest.newBuilder().setIdCarte("CARTE_INCONNUE_999").build());
        } catch (StatusRuntimeException e) {
            LogUtil.warn(TAG, "Code gRPC attendu recu : " + formatGrpcError(e));
        }
    }

    private void executeAchat(String idCarte, String requestId, long deadlineMs) {
        try {
            AcheterTicketResponse resp = blockingStub
                    .withDeadlineAfter(deadlineMs, TimeUnit.MILLISECONDS)
                    .acheterTicket(AcheterTicketRequest.newBuilder()
                            .setIdCarte(idCarte)
                            .setRequestId(requestId)
                            .build());

            LogUtil.info(TAG, String.format(Locale.ROOT,
                    "%s | vente=%s | req=%s | solde=%.3f DT | tickets=%d/%d | dispo=%d | dejaTraite=%s%s",
                    resp.getMessage(), resp.getIdVente(), resp.getRequestId(),
                    resp.getSoldeApresDt(), resp.getTicketsAchetesJour(), resp.getLmax(),
                    resp.getTicketsDisponibles(), resp.getDejaTraite(),
                    resp.getAlerteSoldeFaible() ? " [ALERTE SOLDE FAIBLE]" : ""));
        } catch (StatusRuntimeException e) {
            LogUtil.warn(TAG, "Achat refuse (" + e.getStatus().getCode() + ") : " + e.getStatus().getDescription());
        }
    }

    private static String formatGrpcError(Throwable t) {
        if (t instanceof StatusRuntimeException sre) {
            return sre.getStatus().getCode() + " - " + sre.getStatus().getDescription();
        }
        return t.getMessage();
    }

    private void shutdown() {
        channel.shutdown();
        try {
            channel.awaitTermination(2, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        LogUtil.info(TAG, "Client Etudiant ferme.");
    }
}
