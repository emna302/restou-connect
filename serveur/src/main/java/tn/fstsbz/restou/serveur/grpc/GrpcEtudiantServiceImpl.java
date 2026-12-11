package tn.fstsbz.restou.serveur.grpc;

import io.grpc.Server;
import io.grpc.Status;
import io.grpc.netty.shaded.io.grpc.netty.NettyServerBuilder;
import io.grpc.stub.ServerCallStreamObserver;
import io.grpc.stub.StreamObserver;
import tn.fstsbz.restou.commun.dto.CarteDTO;
import tn.fstsbz.restou.commun.dto.MenuDTO;
import tn.fstsbz.restou.commun.exception.CarteIntrouvableException;
import tn.fstsbz.restou.commun.exception.QuotaJournalierAtteintException;
import tn.fstsbz.restou.commun.exception.SoldeInsuffisantException;
import tn.fstsbz.restou.commun.util.LogUtil;
import tn.fstsbz.restou.commun.util.MontantUtil;
import tn.fstsbz.restou.grpc.AcheterTicketRequest;
import tn.fstsbz.restou.grpc.AcheterTicketResponse;
import tn.fstsbz.restou.grpc.ConsulterSoldeRequest;
import tn.fstsbz.restou.grpc.EtudiantServiceGrpc;
import tn.fstsbz.restou.grpc.MenuNotification;
import tn.fstsbz.restou.grpc.SoldeResponse;
import tn.fstsbz.restou.grpc.SuivreMenusRequest;
import tn.fstsbz.restou.serveur.core.AchatResult;
import tn.fstsbz.restou.serveur.core.RestoUCoreService;

import java.io.IOException;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

/**
 * Service gRPC pour l'application Etudiant (Variante V1, exigence A7).
 * Expose 2 RPC unaires (ConsulterSolde, AcheterTicket) et 1 flux serveur (SuivreMenus),
 * avec codes d'erreur normalises (NOT_FOUND, INVALID_ARGUMENT, FAILED_PRECONDITION).
 */
public class GrpcEtudiantServiceImpl extends EtudiantServiceGrpc.EtudiantServiceImplBase {

    private static final String TAG = "gRPC";

    private final int port;
    private final RestoUCoreService core;
    private Server server;

    public GrpcEtudiantServiceImpl(int port, RestoUCoreService core) {
        this.port = port;
        this.core = core;
    }

    public void start() throws IOException {
        this.server = NettyServerBuilder.forPort(port)
                .addService(this)
                .build()
                .start();
        LogUtil.info(TAG, "Serveur gRPC Etudiant demarre sur le port " + this.server.getPort());
    }

    public int getPort() {
        return server != null ? server.getPort() : port;
    }

    public void stop() {
        if (server != null) {
            server.shutdown();
            try {
                if (!server.awaitTermination(2, TimeUnit.SECONDS)) {
                    server.shutdownNow();
                }
            } catch (InterruptedException e) {
                server.shutdownNow();
                Thread.currentThread().interrupt();
            }
            LogUtil.info(TAG, "Serveur gRPC arrete.");
        }
    }

    @Override
    public void consulterSolde(ConsulterSoldeRequest request, StreamObserver<SoldeResponse> responseObserver) {
        core.simulerDelaiReseau();
        try {
            if (request.getIdCarte() == null || request.getIdCarte().isBlank()) {
                responseObserver.onError(Status.INVALID_ARGUMENT
                        .withDescription("Le champ id_carte est obligatoire.")
                        .asRuntimeException());
                return;
            }
            CarteDTO carte = core.consulterSolde(request.getIdCarte());
            boolean alerte = carte.getSoldeMillimes() < core.getConfig().getSeuilAlerteMillimes();
            SoldeResponse resp = SoldeResponse.newBuilder()
                    .setIdCarte(carte.getIdCarte())
                    .setNomEtudiant(carte.getNomEtudiant())
                    .setSoldeDt(carte.getSoldeDt())
                    .setTicketsAchetesJour(carte.getTicketsAchetesJour())
                    .setTicketsDisponibles(carte.getTicketsDisponibles())
                    .setLmax(core.getConfig().getLmax())
                    .setAlerteSoldeFaible(alerte)
                    .setSeuilAlerteDt(core.getConfig().getSeuilAlerteDt())
                    .build();
            responseObserver.onNext(resp);
            responseObserver.onCompleted();
        } catch (CarteIntrouvableException e) {
            responseObserver.onError(Status.NOT_FOUND
                    .withDescription(e.getMessage())
                    .asRuntimeException());
        } catch (IllegalArgumentException e) {
            responseObserver.onError(Status.INVALID_ARGUMENT
                    .withDescription(e.getMessage())
                    .asRuntimeException());
        }
    }

    @Override
    public void acheterTicket(AcheterTicketRequest request, StreamObserver<AcheterTicketResponse> responseObserver) {
        core.simulerDelaiReseau();
        try {
            AchatResult res = core.acheterTicket(request.getIdCarte(), request.getRequestId());
            AcheterTicketResponse grpcResp = AcheterTicketResponse.newBuilder()
                    .setIdCarte(res.idCarte())
                    .setRequestId(res.requestId())
                    .setIdVente(res.idVente())
                    .setSoldeApresDt(MontantUtil.millimesToDt(res.soldeApresMillimes()))
                    .setTicketsAchetesJour(res.ticketsAchetesJour())
                    .setTicketsDisponibles(res.ticketsDisponibles())
                    .setLmax(res.lmax())
                    .setAlerteSoldeFaible(res.alerteSoldeFaible())
                    .setDejaTraite(res.dejaTraite())
                    .setMessage(res.message())
                    .build();
            responseObserver.onNext(grpcResp);
            responseObserver.onCompleted();
        } catch (IllegalArgumentException e) {
            responseObserver.onError(Status.INVALID_ARGUMENT
                    .withDescription("Parametre invalide : " + e.getMessage())
                    .asRuntimeException());
        } catch (CarteIntrouvableException e) {
            responseObserver.onError(Status.NOT_FOUND
                    .withDescription(e.getMessage())
                    .asRuntimeException());
        } catch (QuotaJournalierAtteintException | SoldeInsuffisantException e) {
            responseObserver.onError(Status.FAILED_PRECONDITION
                    .withDescription(e.getMessage())
                    .asRuntimeException());
        }
    }

    @Override
    public void suivreMenus(SuivreMenusRequest request, StreamObserver<MenuNotification> responseObserver) {
        String etudiant = (request.getIdEtudiant() == null || request.getIdEtudiant().isBlank())
                ? "anonyme" : request.getIdEtudiant().trim();
        LogUtil.info(TAG, "Nouvel abonnement flux SuivreMenus pour : " + etudiant);

        ServerCallStreamObserver<MenuNotification> serverObserver =
                (ServerCallStreamObserver<MenuNotification>) responseObserver;
        Object sendLock = new Object();

        Consumer<MenuDTO> subscriber = menu -> {
            synchronized (sendLock) {
                if (serverObserver.isCancelled()) {
                    return;
                }
                serverObserver.onNext(toProto(menu));
            }
        };

        serverObserver.setOnCancelHandler(() -> {
            core.desabonnerMenus(subscriber);
            LogUtil.info(TAG, "Flux SuivreMenus annule par le client : " + etudiant);
        });

        core.abonnerMenus(subscriber);

        // Si un menu du jour est deja publie au moment de la connexion, on l'envoie immediatement
        MenuDTO current = core.getMenuDuJour();
        if (current != null) {
            subscriber.accept(current);
        }
    }

    private static MenuNotification toProto(MenuDTO menu) {
        return MenuNotification.newBuilder()
                .setDateJour(menu.getDateJour())
                .setEntree(menu.getEntree())
                .setPlatPrincipal(menu.getPlatPrincipal())
                .setDessert(menu.getDessert())
                .setHorodatagePublication(menu.getHorodatagePublication())
                .build();
    }
}
