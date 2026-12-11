package tn.fstsbz.restou.serveur;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import tn.fstsbz.restou.commun.config.AppConfig;
import tn.fstsbz.restou.serveur.core.RestoUCoreService;
import tn.fstsbz.restou.serveur.grpc.GrpcEtudiantServiceImpl;
import tn.fstsbz.restou.serveur.rmi.RmiGestionServiceImpl;
import tn.fstsbz.restou.serveur.tcp.TcpTourniquetServer;
import tn.fstsbz.restou.serveur.udp.UdpHeartbeatServer;
import tn.fstsbz.restou.serveur.web.WebDashboardServer;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.ServerSocket;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.DayOfWeek;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Verifie le serveur HTTP embarque, ses endpoints REST (gRPC/RMI/TCP) et le test de charge D4 (500 clients).
 */
class WebAndLoadTest {

    private static int findFreePort() throws Exception {
        try (ServerSocket ss = new ServerSocket(0)) {
            return ss.getLocalPort();
        }
    }

    @Test
    void webDashboardAnd500ClientLoadTestWorkEndToEnd(@TempDir Path tempDir) throws Exception {
        int rmiPort = findFreePort();
        AppConfig cfg = AppConfig.builder()
                .binomeN(1)
                .simulatedDelayMs(5)
                .udpReceiveTimeoutMs(100)
                .udpOfflineTimeoutMs(2000)
                .cartesFile(tempDir.resolve("cartes-web.csv").toString())
                .webPort(0)
                .build();

        RestoUCoreService core = new RestoUCoreService(cfg);
        TcpTourniquetServer tcpServer = new TcpTourniquetServer(0, core);
        UdpHeartbeatServer udpServer = new UdpHeartbeatServer(0, 100, 2000, core);
        RmiGestionServiceImpl rmiService = new RmiGestionServiceImpl(core);
        GrpcEtudiantServiceImpl grpcServer = new GrpcEtudiantServiceImpl(0, core);

        tcpServer.start();
        udpServer.start();
        rmiService.startRegistry(rmiPort);
        grpcServer.start();

        WebDashboardServer webServer = new WebDashboardServer(
                0, tcpServer.getPort(), rmiPort, grpcServer.getPort(), core, udpServer);
        webServer.start();

        HttpClient http = HttpClient.newHttpClient();
        String base = "http://localhost:" + webServer.getPort();

        try {
            HttpResponse<String> html = http.send(
                    HttpRequest.newBuilder(URI.create(base + "/")).GET().build(),
                    HttpResponse.BodyHandlers.ofString());
            assertEquals(200, html.statusCode());
            assertTrue(html.body().contains("RestoU Connect"));

            for (String asset : List.of("/css/app.css", "/js/chart.umd.min.js", "/js/qrcode.min.js")) {
                HttpResponse<String> assetResponse = http.send(
                        HttpRequest.newBuilder(URI.create(base + asset)).GET().build(),
                        HttpResponse.BodyHandlers.ofString());
                assertEquals(200, assetResponse.statusCode(), asset);
                assertFalse(assetResponse.body().isBlank(), asset);
            }

            HttpResponse<String> createCard = http.send(
                    HttpRequest.newBuilder(URI.create(base + "/api/gestionnaire/carte"))
                            .header("Content-Type", "application/json")
                            .POST(HttpRequest.BodyPublishers.ofString(
                                    "{\"idCarte\":\"W001\",\"nomEtudiant\":\"Web User\",\"soldeInitialDt\":2.200}"))
                            .build(),
                    HttpResponse.BodyHandlers.ofString());
            assertEquals(200, createCard.statusCode());

            HttpResponse<String> buy = http.send(
                    HttpRequest.newBuilder(URI.create(base + "/api/etudiant/acheter"))
                            .header("Content-Type", "application/json")
                            .POST(HttpRequest.BodyPublishers.ofString("{\"idCarte\":\"W001\"}"))
                            .build(),
                    HttpResponse.BodyHandlers.ofString());
            assertEquals(200, buy.statusCode());
            assertTrue(buy.body().contains("\"soldeApresDt\":2.000"));

            HttpResponse<String> analytics = http.send(
                    HttpRequest.newBuilder(URI.create(base + "/api/analytics")).GET().build(),
                    HttpResponse.BodyHandlers.ofString());
            assertEquals(200, analytics.statusCode());
            assertTrue(analytics.body().contains("\"ticketsSoldToday\":1"));
            assertTrue(analytics.body().contains("\"salesByDay\""));

            HttpResponse<String> metrics = http.send(
                    HttpRequest.newBuilder(URI.create(base + "/api/metrics")).GET().build(),
                    HttpResponse.BodyHandlers.ofString());
            assertEquals(200, metrics.statusCode());
            assertTrue(metrics.body().contains("\"availabilityPercent\""));

            HttpResponse<InputStream> sseResponse = http.send(
                    HttpRequest.newBuilder(URI.create(base + "/api/events")).GET().build(),
                    HttpResponse.BodyHandlers.ofInputStream());
            assertEquals(200, sseResponse.statusCode());
            try (BufferedReader events = new BufferedReader(
                    new InputStreamReader(sseResponse.body(), StandardCharsets.UTF_8))) {
                assertEquals(": connected", events.readLine());
                CompletableFuture<String> namedEvent = CompletableFuture.supplyAsync(() -> {
                    try {
                        String line;
                        while ((line = events.readLine()) != null) {
                            if ("event: menu-week-updated".equals(line)) return line;
                        }
                        throw new IllegalStateException("Flux SSE fermé sans événement de menu hebdomadaire.");
                    } catch (IOException e) {
                        throw new CompletionException(e);
                    }
                });

                HttpResponse<String> weeklyMenuSave = http.send(
                        HttpRequest.newBuilder(URI.create(base + "/api/menu/week/MONDAY"))
                                .header("Content-Type", "application/json")
                                .PUT(HttpRequest.BodyPublishers.ofString(
                                        "{\"title\":\"Pâtes au fromage\",\"description\":\"Salade, yaourt, pain\"}"))
                                .build(),
                        HttpResponse.BodyHandlers.ofString());
                assertEquals(200, weeklyMenuSave.statusCode(), weeklyMenuSave.body());
                assertEquals("event: menu-week-updated", namedEvent.get(5, TimeUnit.SECONDS));
            }

            HttpResponse<String> weeklyMenu = http.send(
                    HttpRequest.newBuilder(URI.create(base + "/api/menu/week")).GET().build(),
                    HttpResponse.BodyHandlers.ofString());
            assertEquals(200, weeklyMenu.statusCode());
            assertTrue(weeklyMenu.body().contains("\"day\":\"MONDAY\""));
            assertTrue(weeklyMenu.body().contains("\"title\":\"Pâtes au fromage\""));
            assertTrue(weeklyMenu.body().contains("\"day\":\"SATURDAY\""));

            HttpResponse<String> invalidMenuDay = http.send(
                    HttpRequest.newBuilder(URI.create(base + "/api/menu/week/SUNDAY"))
                            .header("Content-Type", "application/json")
                            .PUT(HttpRequest.BodyPublishers.ofString("{\"title\":\"Plat interdit\"}"))
                            .build(),
                    HttpResponse.BodyHandlers.ofString());
            assertEquals(400, invalidMenuDay.statusCode());

            HttpResponse<String> invalidImageType = http.send(
                    HttpRequest.newBuilder(URI.create(base + "/api/menu/week/THURSDAY/image"))
                            .header("Content-Type", "application/json")
                            .POST(HttpRequest.BodyPublishers.ofString(
                                    "{\"contentType\":\"image/svg+xml\",\"data\":\"YWJj\"}"))
                            .build(),
                    HttpResponse.BodyHandlers.ofString());
            assertEquals(400, invalidImageType.statusCode());

            String onePixelPng = "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mP8/x8AAwMCAO+aDJwAAAAASUVORK5CYII=";
            HttpResponse<String> uploadedImage = http.send(
                    HttpRequest.newBuilder(URI.create(base + "/api/menu/week/TUESDAY/image"))
                            .header("Content-Type", "application/json")
                            .POST(HttpRequest.BodyPublishers.ofString(
                                    "{\"contentType\":\"image/png\",\"data\":\"" + onePixelPng + "\"}"))
                            .build(),
                    HttpResponse.BodyHandlers.ofString());
            assertEquals(200, uploadedImage.statusCode(), uploadedImage.body());
            String imageFile = uploadedImage.body().replaceAll(".*\"imageFile\":\"([^\"]+)\".*", "$1");
            HttpResponse<byte[]> servedImage = http.send(
                    HttpRequest.newBuilder(URI.create(base + "/menu-images/" + imageFile)).GET().build(),
                    HttpResponse.BodyHandlers.ofByteArray());
            assertEquals(200, servedImage.statusCode());
            assertEquals("image/png", servedImage.headers().firstValue("Content-Type").orElse(""));
            assertTrue(servedImage.body().length > 8);
            HttpResponse<String> traversalImage = http.send(
                    HttpRequest.newBuilder(URI.create(
                            base + "/menu-images/%2e%2e%2f%2e%2e%2fconfig.properties")).GET().build(),
                    HttpResponse.BodyHandlers.ofString());
            assertEquals(400, traversalImage.statusCode());

            RestoUCoreService restartedCore = new RestoUCoreService(cfg);
            assertEquals("Pâtes au fromage", restartedCore.getWeeklyMenuEntry(DayOfWeek.MONDAY).title());
            assertEquals(imageFile, restartedCore.getWeeklyMenuEntry(DayOfWeek.TUESDAY).imageFile());
            assertTrue(java.nio.file.Files.isRegularFile(
                    restartedCore.getMenuImagesDirectory().resolve(imageFile)));

            HttpResponse<String> pass = http.send(
                    HttpRequest.newBuilder(URI.create(base + "/api/tourniquet/passage"))
                            .header("Content-Type", "application/json")
                            .POST(HttpRequest.BodyPublishers.ofString("{\"idCarte\":\"W001\"}"))
                            .build(),
                    HttpResponse.BodyHandlers.ofString());
            assertEquals(200, pass.statusCode());
            assertTrue(pass.body().contains("OK W001 TICKETS_RESTANTS=0"));

            HttpResponse<String> startLoad = http.send(
                    HttpRequest.newBuilder(URI.create(base + "/api/loadtest/start"))
                            .header("Content-Type", "application/json")
                            .POST(HttpRequest.BodyPublishers.ofString("{}"))
                            .build(),
                    HttpResponse.BodyHandlers.ofString());
            assertEquals(202, startLoad.statusCode());
            long deadline = System.currentTimeMillis() + 30_000;
            String loadStatus = "";
            do {
                HttpResponse<String> status = http.send(
                        HttpRequest.newBuilder(URI.create(base + "/api/loadtest/status")).GET().build(),
                        HttpResponse.BodyHandlers.ofString());
                loadStatus = status.body();
                if (!loadStatus.contains("\"running\":true")) break;
                Thread.sleep(100);
            } while (System.currentTimeMillis() < deadline);
            assertTrue(loadStatus.contains("\"totalRequests\":500"));
            assertTrue(loadStatus.contains("\"errors\":0"));
            assertTrue(loadStatus.contains("\"consistencyOk\":true"));
        } finally {
            webServer.stop();
            grpcServer.stop();
            rmiService.stop();
            udpServer.stop();
            tcpServer.stop();
        }
    }
}
