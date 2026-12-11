package tn.fstsbz.restou.serveur;

import io.grpc.ManagedChannel;
import io.grpc.ManagedChannelBuilder;
import io.grpc.Status;
import io.grpc.StatusRuntimeException;
import io.grpc.stub.StreamObserver;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import tn.fstsbz.restou.commun.config.AppConfig;
import tn.fstsbz.restou.commun.rmi.GestionnaireCallback;
import tn.fstsbz.restou.commun.rmi.RestoUGestionService;
import tn.fstsbz.restou.grpc.AcheterTicketRequest;
import tn.fstsbz.restou.grpc.AcheterTicketResponse;
import tn.fstsbz.restou.grpc.ConsulterSoldeRequest;
import tn.fstsbz.restou.grpc.EtudiantServiceGrpc;
import tn.fstsbz.restou.grpc.MenuNotification;
import tn.fstsbz.restou.grpc.SuivreMenusRequest;
import tn.fstsbz.restou.serveur.core.RestoUCoreService;
import tn.fstsbz.restou.serveur.grpc.GrpcEtudiantServiceImpl;
import tn.fstsbz.restou.serveur.rmi.RmiGestionServiceImpl;
import tn.fstsbz.restou.serveur.tcp.TcpTourniquetServer;
import tn.fstsbz.restou.serveur.udp.UdpHeartbeatServer;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.io.PrintWriter;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.rmi.registry.LocateRegistry;
import java.rmi.registry.Registry;
import java.rmi.server.UnicastRemoteObject;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Test d'integration bout-en-bout couvrant les 6 etapes du scenario de demonstration V1 :
 * UDP heartbeat + offline, RMI gestion + rappels, gRPC unaires + stream + deadline + codes d'erreur,
 * at-most-once, TCP tourniquet et persistance CSV.
 */
class EndToEndV1Test {

    private static int findFreePort() throws Exception {
        try (ServerSocket ss = new ServerSocket(0)) {
            return ss.getLocalPort();
        }
    }

    @Test
    void fullSixStepV1Scenario(@TempDir Path tempDir) throws Exception {
        int rmiPort = findFreePort();
        AppConfig cfg = AppConfig.builder()
                .binomeN(1) // V1 : Lmax=2, S=2.000 DT
                .simulatedDelayMs(80)
                .udpReceiveTimeoutMs(100)
                .udpOfflineTimeoutMs(400)
                .cartesFile(tempDir.resolve("cartes-e2e.csv").toString())
                .build();

        RestoUCoreService core = new RestoUCoreService(cfg);
        TcpTourniquetServer tcpServer = new TcpTourniquetServer(0, core);
        UdpHeartbeatServer udpServer = new UdpHeartbeatServer(0, 100, 400, core);
        RmiGestionServiceImpl rmiService = new RmiGestionServiceImpl(core);
        GrpcEtudiantServiceImpl grpcServer = new GrpcEtudiantServiceImpl(0, core);

        tcpServer.start();
        udpServer.start();
        rmiService.startRegistry(rmiPort);
        grpcServer.start();

        ManagedChannel channel = ManagedChannelBuilder
                .forAddress("localhost", grpcServer.getPort())
                .usePlaintext()
                .build();

        List<String> rmiAlerts = new CopyOnWriteArrayList<>();
        CountDownLatch lowBalanceLatch = new CountDownLatch(1);
        CountDownLatch offlineLatch = new CountDownLatch(1);

        GestionnaireCallback callbackImpl = new GestionnaireCallback() {
            @Override
            public void onAlerte(String typeAlerte, String message, String horodatage) {
                rmiAlerts.add(typeAlerte + ":" + message);
                if ("SOLDE_FAIBLE".equals(typeAlerte)) {
                    lowBalanceLatch.countDown();
                } else if ("TOURNIQUET_HORS_LIGNE".equals(typeAlerte)) {
                    offlineLatch.countDown();
                }
            }
        };
        GestionnaireCallback callbackStub = (GestionnaireCallback) UnicastRemoteObject.exportObject(callbackImpl, 0);

        try {
            // 1) Heartbeats UDP pour T1 et T2
            try (DatagramSocket udpClient = new DatagramSocket()) {
                InetAddress addr = InetAddress.getByName("localhost");
                for (String tid : List.of("T1", "T2")) {
                    byte[] data = ("HEARTBEAT;" + tid).getBytes(StandardCharsets.UTF_8);
                    udpClient.send(new DatagramPacket(data, data.length, addr, udpServer.getPort()));
                }
            }
            Thread.sleep(120);
            assertTrue(udpServer.isOnline("T1"));
            assertTrue(udpServer.isOnline("T2"));

            // 2) Client gRPC s'abonne au flux SuivreMenus + Client RMI cree cartes et publie menu
            EtudiantServiceGrpc.EtudiantServiceStub asyncStub = EtudiantServiceGrpc.newStub(channel);
            EtudiantServiceGrpc.EtudiantServiceBlockingStub blockingStub = EtudiantServiceGrpc.newBlockingStub(channel);

            List<MenuNotification> receivedMenus = new CopyOnWriteArrayList<>();
            CountDownLatch menuLatch = new CountDownLatch(1);
            asyncStub.suivreMenus(SuivreMenusRequest.newBuilder().setIdEtudiant("C001").build(),
                    new StreamObserver<>() {
                        @Override
                        public void onNext(MenuNotification value) {
                            receivedMenus.add(value);
                            menuLatch.countDown();
                        }

                        @Override
                        public void onError(Throwable t) {}

                        @Override
                        public void onCompleted() {}
                    });

            Registry registry = LocateRegistry.getRegistry("localhost", rmiPort);
            RestoUGestionService gestion = (RestoUGestionService) registry.lookup(RmiGestionServiceImpl.BINDING_NAME);
            gestion.sabonnerAlertes(callbackStub);

            gestion.creerCarte("C001", "Yosra", 2.200);
            gestion.creerCarte("C002", "Emna Ben Bouali", 3.000);
            gestion.rechargerCarte("C002", 1.000);
            gestion.publierMenu("Salade", "Couscous", "Fruit");

            assertTrue(rmiAlerts.stream().anyMatch(alert -> alert.startsWith("CARTE_CREEE:")));
            assertTrue(rmiAlerts.stream().anyMatch(alert -> alert.startsWith("MENU_PUBLIE:")));
            assertTrue(menuLatch.await(3, TimeUnit.SECONDS), "L'etudiant doit recevoir le menu via stream gRPC");
            assertEquals("Couscous", receivedMenus.get(0).getPlatPrincipal());
            core.publierMenu("", "", "");
            assertTrue(rmiAlerts.stream().anyMatch(alert ->
                    alert.equals("MENU_PUBLIE:Menu du jour effacé.")));

            // 3) Achat jusqu'a Lmax=2, puis refus FAILED_PRECONDITION
            String req1 = UUID.randomUUID().toString();
            AcheterTicketResponse a1 = blockingStub
                    .withDeadlineAfter(2, TimeUnit.SECONDS)
                    .acheterTicket(AcheterTicketRequest.newBuilder().setIdCarte("C001").setRequestId(req1).build());
            assertEquals(2.000, a1.getSoldeApresDt(), 0.0001);

            String req2 = UUID.randomUUID().toString();
            AcheterTicketResponse a2 = blockingStub
                    .withDeadlineAfter(2, TimeUnit.SECONDS)
                    .acheterTicket(AcheterTicketRequest.newBuilder().setIdCarte("C001").setRequestId(req2).build());
            assertEquals(1.800, a2.getSoldeApresDt(), 0.0001);
            assertTrue(a2.getAlerteSoldeFaible());
            assertTrue(lowBalanceLatch.await(2, TimeUnit.SECONDS), "Alerte RMI solde faible attendue");

            StatusRuntimeException quotaEx = assertThrows(StatusRuntimeException.class, () ->
                    blockingStub.withDeadlineAfter(2, TimeUnit.SECONDS)
                            .acheterTicket(AcheterTicketRequest.newBuilder()
                                    .setIdCarte("C001")
                                    .setRequestId(UUID.randomUUID().toString())
                                    .build()));
            assertEquals(Status.Code.FAILED_PRECONDITION, quotaEx.getStatus().getCode());

            // 4) Rejeu meme requestId -> un seul debit + dejaTraite=true
            AcheterTicketResponse replay = blockingStub
                    .withDeadlineAfter(2, TimeUnit.SECONDS)
                    .acheterTicket(AcheterTicketRequest.newBuilder().setIdCarte("C001").setRequestId(req2).build());
            assertTrue(replay.getDejaTraite());
            assertEquals(a2.getIdVente(), replay.getIdVente());
            assertEquals(1.800, replay.getSoldeApresDt(), 0.0001);

            // Verification codes gRPC NOT_FOUND, INVALID_ARGUMENT, DEADLINE_EXCEEDED
            StatusRuntimeException notFound = assertThrows(StatusRuntimeException.class, () ->
                    blockingStub.withDeadlineAfter(2, TimeUnit.SECONDS)
                            .consulterSolde(ConsulterSoldeRequest.newBuilder().setIdCarte("INCONNU").build()));
            assertEquals(Status.Code.NOT_FOUND, notFound.getStatus().getCode());

            StatusRuntimeException invalidUuid = assertThrows(StatusRuntimeException.class, () ->
                    blockingStub.withDeadlineAfter(2, TimeUnit.SECONDS)
                            .acheterTicket(AcheterTicketRequest.newBuilder().setIdCarte("C001").setRequestId("bad-uuid").build()));
            assertEquals(Status.Code.INVALID_ARGUMENT, invalidUuid.getStatus().getCode());

            StatusRuntimeException deadlineEx = assertThrows(StatusRuntimeException.class, () ->
                    blockingStub.withDeadlineAfter(15, TimeUnit.MILLISECONDS)
                            .consulterSolde(ConsulterSoldeRequest.newBuilder().setIdCarte("C001").build()));
            assertEquals(Status.Code.DEADLINE_EXCEEDED, deadlineEx.getStatus().getCode());

            // 5) Passage TCP au tourniquet : OK x2, puis ERR, puis commande invalide
            try (Socket tcp = new Socket("localhost", tcpServer.getPort());
                 BufferedReader in = new BufferedReader(new InputStreamReader(tcp.getInputStream(), StandardCharsets.UTF_8));
                 PrintWriter out = new PrintWriter(new OutputStreamWriter(tcp.getOutputStream(), StandardCharsets.UTF_8), true)) {

                out.println("PASSAGE C001");
                assertEquals("OK C001 TICKETS_RESTANTS=1", in.readLine());

                out.println("PASSAGE C001");
                assertEquals("OK C001 TICKETS_RESTANTS=0", in.readLine());

                out.println("PASSAGE C001");
                assertEquals("ERR AUCUN_TICKET_DISPONIBLE", in.readLine());

                out.println("PING");
                assertEquals("ERR COMMANDE_INVALIDE", in.readLine());
            }

            // 6) Verification detection tourniquet hors ligne UDP (sans blocage)
            assertTrue(offlineLatch.await(3, TimeUnit.SECONDS), "Alerte tourniquet hors ligne attendue");
            assertFalse(udpServer.isOnline("T1"));
            assertTrue(rmiAlerts.stream().anyMatch(a -> a.startsWith("TOURNIQUET_HORS_LIGNE:")));
        } finally {
            try {
                UnicastRemoteObject.unexportObject(callbackImpl, true);
            } catch (Exception ignored) {
            }
            channel.shutdownNow();
            grpcServer.stop();
            rmiService.stop();
            udpServer.stop();
            tcpServer.stop();
        }
    }
}
