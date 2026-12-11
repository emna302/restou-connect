package tn.fstsbz.restou.serveur;

import tn.fstsbz.restou.commun.config.AppConfig;
import tn.fstsbz.restou.commun.util.LogUtil;
import tn.fstsbz.restou.serveur.core.RestoUCoreService;
import tn.fstsbz.restou.serveur.grpc.GrpcEtudiantServiceImpl;
import tn.fstsbz.restou.serveur.rmi.RmiGestionServiceImpl;
import tn.fstsbz.restou.serveur.tcp.TcpTourniquetServer;
import tn.fstsbz.restou.serveur.udp.UdpHeartbeatServer;
import tn.fstsbz.restou.serveur.web.WebDashboardServer;

import java.util.concurrent.CountDownLatch;

/**
 * Point d'entree du serveur central RestoU Connect (Variante V1).
 * Demarre simultanement les 4 couches reseau : TCP (tourniquets), UDP (heartbeats),
 * RMI (gestionnaire) et gRPC (etudiants).
 */
public class ServeurMain {

    private static final String TAG = "SERVEUR";

    public static void main(String[] args) throws Exception {
        AppConfig config = AppConfig.load();

        LogUtil.info(TAG, "============================================================");
        LogUtil.info(TAG, "  RestoU Connect - Serveur Central (FST Sidi Bouzid)");
        LogUtil.info(TAG, "  " + config);
        LogUtil.info(TAG, "============================================================");

        RestoUCoreService core = new RestoUCoreService(config);
        TcpTourniquetServer tcpServer = new TcpTourniquetServer(config.getTcpPort(), core);
        UdpHeartbeatServer udpServer = new UdpHeartbeatServer(
                config.getUdpPort(),
                config.getUdpReceiveTimeoutMs(),
                config.getUdpOfflineTimeoutMs(),
                core);
        RmiGestionServiceImpl rmiService = new RmiGestionServiceImpl(core);
        GrpcEtudiantServiceImpl grpcServer = new GrpcEtudiantServiceImpl(config.getGrpcPort(), core);
        WebDashboardServer webServer = new WebDashboardServer(
                config.getWebPort(),
                config.getTcpPort(),
                config.getRmiPort(),
                config.getGrpcPort(),
                core,
                udpServer);

        tcpServer.start();
        udpServer.start();
        rmiService.startRegistry(config.getRmiPort());
        grpcServer.start();
        webServer.start();

        CountDownLatch shutdownLatch = new CountDownLatch(1);
        Runtime.getRuntime().addShutdownHook(new Thread(() -> {
            LogUtil.info(TAG, "Arret propre du serveur en cours...");
            webServer.stop();
            grpcServer.stop();
            rmiService.stop();
            udpServer.stop();
            tcpServer.stop();
            shutdownLatch.countDown();
        }, "serveur-shutdown"));

        LogUtil.info(TAG, "Serveur pret. En attente des clients (Ctrl+C pour arreter).");
        shutdownLatch.await();
    }
}
