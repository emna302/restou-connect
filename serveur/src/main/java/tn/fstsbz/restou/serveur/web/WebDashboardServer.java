package tn.fstsbz.restou.serveur.web;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import io.grpc.ManagedChannel;
import io.grpc.ManagedChannelBuilder;
import io.grpc.StatusRuntimeException;
import tn.fstsbz.restou.commun.config.AppConfig;
import tn.fstsbz.restou.commun.dto.CarteDTO;
import tn.fstsbz.restou.commun.dto.MenuDTO;
import tn.fstsbz.restou.commun.dto.VenteDTO;
import tn.fstsbz.restou.commun.dto.WeeklyMenuEntry;
import tn.fstsbz.restou.commun.exception.CarteIntrouvableException;
import tn.fstsbz.restou.commun.exception.MontantInvalideException;
import tn.fstsbz.restou.commun.rmi.GestionnaireCallback;
import tn.fstsbz.restou.commun.rmi.RestoUGestionService;
import tn.fstsbz.restou.commun.util.LogUtil;
import tn.fstsbz.restou.commun.util.MontantUtil;
import tn.fstsbz.restou.grpc.AcheterTicketRequest;
import tn.fstsbz.restou.grpc.AcheterTicketResponse;
import tn.fstsbz.restou.grpc.ConsulterSoldeRequest;
import tn.fstsbz.restou.grpc.EtudiantServiceGrpc;
import tn.fstsbz.restou.grpc.SoldeResponse;
import tn.fstsbz.restou.serveur.core.RestoUCoreService;
import tn.fstsbz.restou.serveur.core.ServerEvent;
import tn.fstsbz.restou.serveur.load.LoadTestRunner;
import tn.fstsbz.restou.serveur.rmi.RmiGestionServiceImpl;
import tn.fstsbz.restou.serveur.udp.UdpHeartbeatServer;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.io.OutputStreamWriter;
import java.io.PrintWriter;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.NetworkInterface;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.DayOfWeek;
import java.rmi.RemoteException;
import java.rmi.registry.LocateRegistry;
import java.rmi.registry.Registry;
import java.rmi.server.UnicastRemoteObject;
import java.lang.management.ManagementFactory;
import java.util.ArrayList;
import java.util.Enumeration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.ConcurrentLinkedDeque;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

/**
 * Serveur HTTP embarque (com.sun.net.httpserver) exposant le tableau de bord web
 * sur 0.0.0.0:<webPort> (PC + telephone sur le reseau local).
 * Chaque onglet pilote les vrais protocoles du systeme (gRPC, RMI, TCP, UDP).
 */
public class WebDashboardServer {

    private static final String TAG = "WEB-UI";

    private final int configuredPort;
    private final int tcpPort;
    private final int rmiPort;
    private final int grpcPort;
    private final RestoUCoreService core;
    private final UdpHeartbeatServer udpServer;

    private final ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor();
    private final ConcurrentLinkedDeque<String> managerAlerts = new ConcurrentLinkedDeque<>();

    private HttpServer httpServer;
    private ManagedChannel grpcChannel;
    private EtudiantServiceGrpc.EtudiantServiceBlockingStub grpcStub;
    private volatile RestoUGestionService rmiStub;
    private GestionnaireCallback webRmiCallback;
    private volatile boolean managerSubscribed;
    private volatile boolean loadTestRunning;
    private volatile int loadTestProgress;
    private volatile String loadTestResultJson;
    private volatile String loadTestError;

    public WebDashboardServer(int webPort, int tcpPort, int rmiPort, int grpcPort,
                              RestoUCoreService core, UdpHeartbeatServer udpServer) {
        this.configuredPort = webPort;
        this.tcpPort = tcpPort;
        this.rmiPort = rmiPort;
        this.grpcPort = grpcPort;
        this.core = core;
        this.udpServer = udpServer;
    }

    public void start() throws IOException {
        this.grpcChannel = ManagedChannelBuilder
                .forAddress("localhost", grpcPort)
                .usePlaintext()
                .build();
        this.grpcStub = EtudiantServiceGrpc.newBlockingStub(grpcChannel);

        initRmiCallback();

        this.httpServer = HttpServer.create(new InetSocketAddress("0.0.0.0", configuredPort), 0);
        this.httpServer.setExecutor(executor);

        httpServer.createContext("/", ex -> serveStatic(ex, "/web/index.html", "text/html; charset=UTF-8"));
        httpServer.createContext("/css/", ex -> serveWebAsset(ex, "/css/"));
        httpServer.createContext("/js/", ex -> serveWebAsset(ex, "/js/"));
        httpServer.createContext("/assets/", ex -> serveWebAsset(ex, "/assets/"));
        httpServer.createContext("/menu-images/", this::handleServeMenuImage);
        httpServer.createContext("/api/state", this::handleState);
        httpServer.createContext("/api/menu/week", this::handleWeeklyMenu);
        httpServer.createContext("/api/analytics", this::handleAnalytics);
        httpServer.createContext("/api/metrics", this::handleMetrics);
        httpServer.createContext("/api/events", this::handleSseEvents);
        httpServer.createContext("/api/etudiant/solde", this::handleEtudiantSolde);
        httpServer.createContext("/api/etudiant/acheter", this::handleEtudiantAcheter);
        httpServer.createContext("/api/gestionnaire/carte", this::handleCreerCarte);
        httpServer.createContext("/api/gestionnaire/recharger", this::handleRechargerCarte);
        httpServer.createContext("/api/gestionnaire/menu", this::handlePublierMenu);
        httpServer.createContext("/api/gestionnaire/alertes", this::handleToggleAlertes);
        httpServer.createContext("/api/tourniquet/passage", this::handleTourniquetPassage);
        httpServer.createContext("/api/loadtest", this::handleLoadTest);
        httpServer.createContext("/api/loadtest/start", this::handleStartLoadTest);
        httpServer.createContext("/api/loadtest/status", this::handleLoadTestStatus);

        httpServer.start();
        int actualPort = getPort();
        LogUtil.info(TAG, "Tableau de bord web disponible sur http://localhost:" + actualPort);
        for (String url : getLanUrls(actualPort)) {
            LogUtil.info(TAG, "Acces mobile/reseau local : " + url);
        }
    }

    private void initRmiCallback() {
        try {
            this.webRmiCallback = new GestionnaireCallback() {
                @Override
                public void onAlerte(String typeAlerte, String message, String horodatage) {
                    managerAlerts.addFirst(String.format("[%s] [%s] %s", horodatage, typeAlerte, message));
                    while (managerAlerts.size() > 30) {
                        managerAlerts.pollLast();
                    }
                }
            };
            UnicastRemoteObject.exportObject(this.webRmiCallback, 0);
            getRmiService().sabonnerAlertes(this.webRmiCallback);
            this.managerSubscribed = true;
        } catch (Exception e) {
            LogUtil.warn(TAG, "Impossible d'initialiser le callback RMI web : " + e.getMessage());
        }
    }

    private synchronized RestoUGestionService getRmiService() throws Exception {
        if (rmiStub == null) {
            Registry registry = LocateRegistry.getRegistry("localhost", rmiPort);
            rmiStub = (RestoUGestionService) registry.lookup(RmiGestionServiceImpl.BINDING_NAME);
        }
        return rmiStub;
    }

    public int getPort() {
        return httpServer != null ? httpServer.getAddress().getPort() : configuredPort;
    }

    public void stop() {
        if (httpServer != null) {
            httpServer.stop(0);
        }
        if (webRmiCallback != null) {
            try {
                if (managerSubscribed && rmiStub != null) {
                    rmiStub.seDesabonnerAlertes(webRmiCallback);
                }
                UnicastRemoteObject.unexportObject(webRmiCallback, true);
            } catch (RemoteException ignored) {
            }
        }
        if (grpcChannel != null) {
            grpcChannel.shutdownNow();
        }
        executor.close();
        LogUtil.info(TAG, "Serveur Web arrete.");
    }

    private void serveStatic(HttpExchange ex, String resourcePath, String contentType) throws IOException {
        if (!"GET".equalsIgnoreCase(ex.getRequestMethod())) {
            sendJson(ex, 405, "{\"error\":\"Methode non autorisee\"}");
            return;
        }
        try (InputStream in = WebDashboardServer.class.getResourceAsStream(resourcePath)) {
            if (in == null) {
                sendJson(ex, 404, "{\"error\":\"Ressource introuvable\"}");
                return;
            }
            byte[] bytes = in.readAllBytes();
            ex.getResponseHeaders().set("Content-Type", contentType);
            ex.getResponseHeaders().set("Cache-Control", "no-store");
            ex.sendResponseHeaders(200, bytes.length);
            try (OutputStream out = ex.getResponseBody()) {
                out.write(bytes);
            }
        }
    }

    private void serveWebAsset(HttpExchange ex, String prefix) throws IOException {
        String path = ex.getRequestURI().getPath();
        String relative = path.substring(prefix.length());
        if (relative.isBlank() || relative.contains("..") || relative.contains("\\")) {
            sendJson(ex, 400, "{\"error\":\"Chemin de ressource invalide\"}");
            return;
        }
        String contentType = switch (relative.substring(relative.lastIndexOf('.') + 1).toLowerCase()) {
            case "css" -> "text/css; charset=UTF-8";
            case "js" -> "application/javascript; charset=UTF-8";
            case "woff2" -> "font/woff2";
            case "ttf" -> "font/ttf";
            case "svg" -> "image/svg+xml";
            case "png" -> "image/png";
            case "txt", "md" -> "text/plain; charset=UTF-8";
            default -> "application/octet-stream";
        };
        serveStatic(ex, "/web" + prefix + relative, contentType);
    }

    private void handleState(HttpExchange ex) throws IOException {
        if (!"GET".equalsIgnoreCase(ex.getRequestMethod())) {
            sendJson(ex, 405, "{\"error\":\"GET requis\"}");
            return;
        }
        AppConfig cfg = core.getConfig();
        List<CarteDTO> cartes = core.listerCartes();
        List<VenteDTO> ventes = core.consulterVentesDepuis(LocalDate.now().minusDays(6));
        MenuDTO menu = core.getMenuDuJour();
        List<UdpHeartbeatServer.TurnstileStatus> turnstiles = udpServer.getTurnstileStatuses();
        List<ServerEvent> events = core.getRecentEvents();
        List<String> lanUrls = getLanUrls(getPort());

        StringBuilder sb = new StringBuilder(2048);
        sb.append('{');
        sb.append("\"config\":{")
                .append("\"binomeN\":").append(cfg.getBinomeN()).append(',')
                .append("\"variant\":").append(JsonUtil.str(cfg.getVariant())).append(',')
                .append("\"lmax\":").append(cfg.getLmax()).append(',')
                .append("\"seuilAlerteDt\":").append(JsonUtil.num(cfg.getSeuilAlerteDt())).append(',')
                .append("\"prixTicketDt\":").append(JsonUtil.num(MontantUtil.millimesToDt(cfg.getPrixTicketMillimes()))).append(',')
                .append("\"tcpPort\":").append(tcpPort).append(',')
                .append("\"udpPort\":").append(udpServer.getPort()).append(',')
                .append("\"rmiPort\":").append(rmiPort).append(',')
                .append("\"grpcPort\":").append(grpcPort).append(',')
                .append("\"webPort\":").append(getPort()).append(',')
                .append("\"simulatedDelayMs\":").append(cfg.getSimulatedDelayMs())
                .append("},");
        sb.append("\"lanUrls\":").append(JsonUtil.toJsonStringList(lanUrls)).append(',');
        sb.append("\"managerSubscribed\":").append(managerSubscribed).append(',');
        sb.append("\"managerAlerts\":").append(JsonUtil.toJsonStringList(new ArrayList<>(managerAlerts))).append(',');

        sb.append("\"menu\":");
        if (menu == null) {
            sb.append("null,");
        } else {
            sb.append('{')
                    .append("\"dateJour\":").append(JsonUtil.str(menu.getDateJour())).append(',')
                    .append("\"entree\":").append(JsonUtil.str(menu.getEntree())).append(',')
                    .append("\"platPrincipal\":").append(JsonUtil.str(menu.getPlatPrincipal())).append(',')
                    .append("\"dessert\":").append(JsonUtil.str(menu.getDessert())).append(',')
                    .append("\"horodatagePublication\":").append(JsonUtil.str(menu.getHorodatagePublication()))
                    .append("},");
        }

        sb.append("\"cartes\":[");
        for (int i = 0; i < cartes.size(); i++) {
            if (i > 0) sb.append(',');
            CarteDTO c = cartes.get(i);
            sb.append(carteToJson(c));
        }
        sb.append("],");

        sb.append("\"ventes\":[");
        for (int i = 0; i < ventes.size(); i++) {
            if (i > 0) sb.append(',');
            VenteDTO v = ventes.get(i);
            sb.append('{')
                    .append("\"idVente\":").append(JsonUtil.str(v.getIdVente())).append(',')
                    .append("\"idCarte\":").append(JsonUtil.str(v.getIdCarte())).append(',')
                    .append("\"requestId\":").append(JsonUtil.str(v.getRequestId())).append(',')
                    .append("\"montantDt\":").append(JsonUtil.num(MontantUtil.millimesToDt(v.getMontantMillimes()))).append(',')
                    .append("\"soldeApresDt\":").append(JsonUtil.num(MontantUtil.millimesToDt(v.getSoldeApresMillimes()))).append(',')
                    .append("\"horodatage\":").append(JsonUtil.str(v.getHorodatage()))
                    .append('}');
        }
        sb.append("],");

        sb.append("\"turnstiles\":[");
        for (int i = 0; i < turnstiles.size(); i++) {
            if (i > 0) sb.append(',');
            UdpHeartbeatServer.TurnstileStatus t = turnstiles.get(i);
            sb.append('{')
                    .append("\"id\":").append(JsonUtil.str(t.id())).append(',')
                    .append("\"online\":").append(t.online()).append(',')
                    .append("\"ageMs\":").append(t.ageMs())
                    .append('}');
        }
        sb.append("],");

        sb.append("\"events\":[");
        for (int i = 0; i < events.size(); i++) {
            if (i > 0) sb.append(',');
            sb.append(eventToJson(events.get(i)));
        }
        sb.append("]}");

        sendJson(ex, 200, sb.toString());
    }

    private void handleWeeklyMenu(HttpExchange ex) throws IOException {
        String path = ex.getRequestURI().getPath();
        String suffix = path.substring("/api/menu/week".length());
        String method = ex.getRequestMethod().toUpperCase(java.util.Locale.ROOT);
        if ("GET".equals(method) && suffix.isEmpty()) {
            LogUtil.info(TAG, "Consultation du menu de la semaine");
            sendJson(ex, 200, weeklyMenuToJson());
            return;
        }

        String[] parts = suffix.startsWith("/") ? suffix.substring(1).split("/", -1) : new String[0];
        if (parts.length == 1 && "PUT".equals(method)) {
            handleSaveWeeklyMenu(ex, parts[0]);
        } else if (parts.length == 2 && "image".equals(parts[1]) && "POST".equals(method)) {
            handleSaveWeeklyMenuImage(ex, parts[0]);
        } else if (parts.length == 1 && "DELETE".equals(method)) {
            handleDeleteWeeklyMenu(ex, parts[0]);
        } else {
            sendJson(ex, 405, "{\"error\":\"Méthode ou adresse du menu invalide.\"}");
        }
    }

    private void handleSaveWeeklyMenu(HttpExchange ex, String rawDay) throws IOException {
        try {
            DayOfWeek day = parseMenuDay(rawDay);
            Map<String, String> body = JsonUtil.parseFlatObject(readBodyLimited(ex, 16 * 1024));
            WeeklyMenuEntry saved = core.saveWeeklyMenuEntry(day, body.get("title"), body.get("description"));
            addManagerAlert("Menu du " + frenchDay(day) + " mis à jour");
            LogUtil.info(TAG, "Menu du " + frenchDay(day) + " enregistré");
            sendJson(ex, 200, weeklyMenuEntryToJson(saved, day == LocalDate.now().getDayOfWeek()));
        } catch (PayloadTooLargeException e) {
            LogUtil.warn(TAG, "Mise à jour menu refusée : requête trop volumineuse");
            sendJson(ex, 413, "{\"error\":\"La requête du menu est trop volumineuse.\"}");
        } catch (IllegalArgumentException e) {
            LogUtil.warn(TAG, "Mise à jour menu refusée : " + e.getMessage());
            sendJson(ex, 400, "{\"error\":" + JsonUtil.str(e.getMessage()) + "}");
        } catch (IllegalStateException e) {
            LogUtil.warn(TAG, "Échec de sauvegarde du menu : " + e.getMessage());
            sendJson(ex, 500, "{\"error\":" + JsonUtil.str(e.getMessage()) + "}");
        }
    }

    private void handleSaveWeeklyMenuImage(HttpExchange ex, String rawDay) throws IOException {
        Path temporary = null;
        Path image = null;
        boolean imageSaved = false;
        try {
            DayOfWeek day = parseMenuDay(rawDay);
            Map<String, String> body = JsonUtil.parseFlatObject(readBodyLimited(ex, 3 * 1024 * 1024));
            MenuImageUtil.ValidatedImage validated =
                    MenuImageUtil.decodeAndValidate(body.get("data"), body.get("contentType"));
            Path directory = core.getMenuImagesDirectory();
            Files.createDirectories(directory);
            String imageName = UUID.randomUUID().toString().replace("-", "") + "." + validated.extension();
            image = MenuImageUtil.resolveImage(directory, imageName);
            temporary = image.resolveSibling(image.getFileName() + ".tmp");
            Files.write(temporary, validated.bytes());
            Files.move(temporary, image, StandardCopyOption.REPLACE_EXISTING);

            WeeklyMenuEntry saved = core.saveWeeklyMenuImage(day, imageName);
            imageSaved = true;
            addManagerAlert("Photo du menu du " + frenchDay(day) + " mise à jour");
            LogUtil.info(TAG, "Image du menu du " + frenchDay(day) + " enregistrée (" + imageName + ")");
            sendJson(ex, 200, weeklyMenuEntryToJson(saved, day == LocalDate.now().getDayOfWeek()));
        } catch (IllegalArgumentException e) {
            if (!imageSaved) removeTemporaryImage(temporary, image);
            LogUtil.warn(TAG, "Image de menu refusée : " + e.getMessage());
            sendJson(ex, 400, "{\"error\":" + JsonUtil.str(e.getMessage()) + "}");
        } catch (PayloadTooLargeException e) {
            if (!imageSaved) removeTemporaryImage(temporary, image);
            LogUtil.warn(TAG, "Image de menu refusée : requête trop volumineuse");
            sendJson(ex, 413, "{\"error\":\"L'image ne peut pas dépasser 2 Mo.\"}");
        } catch (IllegalStateException e) {
            if (!imageSaved) removeTemporaryImage(temporary, image);
            LogUtil.warn(TAG, "Échec de sauvegarde de l'image du menu : " + e.getMessage());
            sendJson(ex, 500, "{\"error\":" + JsonUtil.str(e.getMessage()) + "}");
        } catch (IOException e) {
            if (!imageSaved) removeTemporaryImage(temporary, image);
            throw e;
        }
    }

    private void handleDeleteWeeklyMenu(HttpExchange ex, String rawDay) throws IOException {
        try {
            DayOfWeek day = parseMenuDay(rawDay);
            core.clearWeeklyMenuEntry(day);
            String message = "Menu du " + frenchDay(day) + " effacé";
            addManagerAlert(message);
            LogUtil.info(TAG, message);
            sendJson(ex, 200, "{\"deleted\":true}");
        } catch (IllegalArgumentException e) {
            LogUtil.warn(TAG, "Suppression menu refusée : " + e.getMessage());
            sendJson(ex, 400, "{\"error\":" + JsonUtil.str(e.getMessage()) + "}");
        } catch (IllegalStateException e) {
            LogUtil.warn(TAG, "Échec de suppression du menu : " + e.getMessage());
            sendJson(ex, 500, "{\"error\":" + JsonUtil.str(e.getMessage()) + "}");
        }
    }

    private String weeklyMenuToJson() {
        DayOfWeek today = LocalDate.now().getDayOfWeek();
        StringBuilder json = new StringBuilder("{\"days\":[");
        for (int i = 1; i <= 6; i++) {
            if (i > 1) json.append(',');
            DayOfWeek day = DayOfWeek.of(i);
            WeeklyMenuEntry entry = core.getWeeklyMenuEntry(day);
            if (entry == null) {
                json.append("{\"day\":").append(JsonUtil.str(day.name()))
                        .append(",\"title\":\"\",\"description\":\"\",\"imageFile\":\"\",\"updatedAt\":\"\",\"today\":")
                        .append(day == today).append('}');
            } else {
                json.append(weeklyMenuEntryToJson(entry, day == today));
            }
        }
        return json.append("]}").toString();
    }

    private static String weeklyMenuEntryToJson(WeeklyMenuEntry entry, boolean today) {
        return "{\"day\":" + JsonUtil.str(entry.day().name())
                + ",\"title\":" + JsonUtil.str(entry.title())
                + ",\"description\":" + JsonUtil.str(entry.description())
                + ",\"imageFile\":" + JsonUtil.str(entry.imageFile())
                + ",\"updatedAt\":" + JsonUtil.str(entry.updatedAt())
                + ",\"today\":" + today + "}";
    }

    private void handleServeMenuImage(HttpExchange ex) throws IOException {
        if (!"GET".equalsIgnoreCase(ex.getRequestMethod())) {
            sendJson(ex, 405, "{\"error\":\"GET requis\"}");
            return;
        }
        String path = ex.getRequestURI().getPath();
        String fileName = path.substring("/menu-images/".length());
        try {
            Path image = MenuImageUtil.resolveImage(core.getMenuImagesDirectory(), fileName);
            if (!Files.isRegularFile(image) || Files.size(image) > MenuImageUtil.MAX_IMAGE_BYTES) {
                sendJson(ex, 404, "{\"error\":\"Image introuvable.\"}");
                return;
            }
            String extension = fileName.substring(fileName.lastIndexOf('.') + 1);
            String contentType = switch (extension) {
                case "jpg" -> "image/jpeg";
                case "png" -> "image/png";
                case "webp" -> "image/webp";
                default -> throw new IllegalArgumentException("Format image invalide.");
            };
            byte[] bytes = Files.readAllBytes(image);
            ex.getResponseHeaders().set("Content-Type", contentType);
            ex.getResponseHeaders().set("Cache-Control", "public, max-age=86400");
            ex.getResponseHeaders().set("X-Content-Type-Options", "nosniff");
            ex.sendResponseHeaders(200, bytes.length);
            try (OutputStream out = ex.getResponseBody()) {
                out.write(bytes);
            }
        } catch (IllegalArgumentException e) {
            sendJson(ex, 400, "{\"error\":\"Chemin d'image invalide.\"}");
        }
    }

    private static DayOfWeek parseMenuDay(String rawDay) {
        try {
            return DayOfWeek.valueOf(rawDay.toUpperCase(java.util.Locale.ROOT));
        } catch (IllegalArgumentException | NullPointerException e) {
            throw new IllegalArgumentException("Jour invalide : choisissez un jour du lundi au samedi.", e);
        }
    }

    private static String frenchDay(DayOfWeek day) {
        return switch (day) {
            case MONDAY -> "lundi";
            case TUESDAY -> "mardi";
            case WEDNESDAY -> "mercredi";
            case THURSDAY -> "jeudi";
            case FRIDAY -> "vendredi";
            case SATURDAY -> "samedi";
            case SUNDAY -> throw new IllegalArgumentException("Le menu est disponible du lundi au samedi.");
        };
    }

    private void addManagerAlert(String message) {
        managerAlerts.addFirst(message);
        while (managerAlerts.size() > 30) {
            managerAlerts.pollLast();
        }
    }

    private static void removeTemporaryImage(Path temporary, Path image) {
        try {
            if (temporary != null) Files.deleteIfExists(temporary);
            if (image != null) Files.deleteIfExists(image);
        } catch (IOException e) {
            LogUtil.warn(TAG, "Nettoyage image temporaire impossible : " + e.getMessage());
        }
    }

    private void handleAnalytics(HttpExchange ex) throws IOException {
        if (!"GET".equalsIgnoreCase(ex.getRequestMethod())) {
            sendJson(ex, 405, "{\"error\":\"GET requis\"}");
            return;
        }
        LocalDate today = LocalDate.now();
        LocalDate firstDay = today.minusDays(6);
        List<VenteDTO> sales = core.consulterVentesDepuis(firstDay);
        Map<LocalDate, long[]> totalsByDay = new LinkedHashMap<>();
        for (int i = 0; i < 7; i++) {
            totalsByDay.put(firstDay.plusDays(i), new long[2]);
        }
        for (VenteDTO sale : sales) {
            LocalDate date = LocalDate.parse(sale.getHorodatage().substring(0, 10));
            long[] totals = totalsByDay.get(date);
            if (totals != null) {
                totals[0]++;
                totals[1] += sale.getMontantMillimes();
            }
        }

        List<ServerEvent> events = core.getRecentEvents();
        List<ServerEvent> passages = new ArrayList<>();
        for (int i = events.size() - 1; i >= 0; i--) {
            ServerEvent event = events.get(i);
            if ("TCP".equals(event.category())) {
                passages.add(event);
                if (passages.size() == 10) break;
            }
        }

        StringBuilder json = new StringBuilder(1600);
        json.append('{')
                .append("\"activeCards\":").append(core.listerCartes().size()).append(',')
                .append("\"ticketsSoldToday\":").append(core.consulterVentesDuJour().size()).append(',')
                .append("\"totalBalanceDt\":").append(JsonUtil.num(core.listerCartes().stream()
                        .mapToDouble(CarteDTO::getSoldeDt).sum())).append(',')
                .append("\"activeStudents\":").append(core.getActiveStudentCount()).append(',')
                .append("\"salesByDay\":[");
        boolean first = true;
        for (Map.Entry<LocalDate, long[]> entry : totalsByDay.entrySet()) {
            if (!first) json.append(',');
            first = false;
            json.append("{\"date\":").append(JsonUtil.str(entry.getKey().toString()))
                    .append(",\"count\":").append(entry.getValue()[0])
                    .append(",\"totalDt\":").append(JsonUtil.num(MontantUtil.millimesToDt(entry.getValue()[1])))
                    .append('}');
        }
        json.append("],\"lastPassages\":[");
        for (int i = 0; i < passages.size(); i++) {
            if (i > 0) json.append(',');
            json.append(eventToJson(passages.get(i)));
        }
        json.append("]}");
        sendJson(ex, 200, json.toString());
    }

    private void handleMetrics(HttpExchange ex) throws IOException {
        if (!"GET".equalsIgnoreCase(ex.getRequestMethod())) {
            sendJson(ex, 405, "{\"error\":\"GET requis\"}");
            return;
        }
        Runtime runtime = Runtime.getRuntime();
        long usedMemory = runtime.totalMemory() - runtime.freeMemory();
        long maxMemory = runtime.maxMemory();
        double cpuLoad = -1;
        if (ManagementFactory.getOperatingSystemMXBean() instanceof com.sun.management.OperatingSystemMXBean osBean) {
            cpuLoad = osBean.getCpuLoad();
        }

        int upInterfaces = 0;
        int allInterfaces = 0;
        Enumeration<NetworkInterface> interfaces = NetworkInterface.getNetworkInterfaces();
        while (interfaces != null && interfaces.hasMoreElements()) {
            NetworkInterface networkInterface = interfaces.nextElement();
            if (networkInterface.isLoopback() || networkInterface.isVirtual()) continue;
            allInterfaces++;
            if (networkInterface.isUp()) upInterfaces++;
        }

        boolean grpcOnline = false;
        try {
            grpcStub.withDeadlineAfter(1500, TimeUnit.MILLISECONDS)
                    .consulterSolde(ConsulterSoldeRequest.newBuilder()
                            .setIdCarte("DASHBOARD_HEALTH_PROBE")
                            .build());
            grpcOnline = true;
        } catch (StatusRuntimeException e) {
            grpcOnline = e.getStatus().getCode() == io.grpc.Status.Code.NOT_FOUND;
        }
        boolean tcpOnline = isTcpAvailable();
        boolean rmiOnline;
        try {
            getRmiService().listerCartes();
            rmiOnline = true;
        } catch (Exception e) {
            rmiOnline = false;
        }
        int available = 1 + (grpcOnline ? 1 : 0) + (rmiOnline ? 1 : 0) + (tcpOnline ? 1 : 0)
                + (udpServer.isRunning() ? 1 : 0);
        int total = 5;

        String json = String.format(
                "{\"cpuPercent\":%s,\"memoryUsedBytes\":%d,\"memoryMaxBytes\":%d,"
                        + "\"networkInterfacesUp\":%d,\"networkInterfacesTotal\":%d,"
                        + "\"availabilityPercent\":%d,\"services\":{\"web\":true,\"grpc\":%s,"
                        + "\"rmi\":%s,\"tcp\":%s,\"udp\":%s}}",
                cpuLoad < 0 ? "null" : JsonUtil.num(cpuLoad * 100),
                usedMemory, maxMemory, upInterfaces, allInterfaces, available * 100 / total,
                grpcOnline, rmiOnline, tcpOnline, udpServer.isRunning());
        sendJson(ex, 200, json);
    }

    private boolean isTcpAvailable() {
        try (Socket socket = new Socket()) {
            socket.connect(new InetSocketAddress("localhost", tcpPort), 300);
            return true;
        } catch (IOException e) {
            return false;
        }
    }

    private void handleSseEvents(HttpExchange ex) throws IOException {
        if (!"GET".equalsIgnoreCase(ex.getRequestMethod())) {
            sendJson(ex, 405, "{\"error\":\"GET requis\"}");
            return;
        }
        ex.getResponseHeaders().set("Content-Type", "text/event-stream; charset=UTF-8");
        ex.getResponseHeaders().set("Cache-Control", "no-cache");
        ex.getResponseHeaders().set("Connection", "keep-alive");
        ex.sendResponseHeaders(200, 0);

        BlockingQueue<ServerEvent> queue = new LinkedBlockingQueue<>(200);
        Consumer<ServerEvent> listener = queue::offer;
        core.subscribeEvents(listener);

        try (OutputStream out = ex.getResponseBody()) {
            out.write(": connected\n\n".getBytes(StandardCharsets.UTF_8));
            out.flush();
            while (true) {
                ServerEvent evt = queue.poll(15, TimeUnit.SECONDS);
                if (evt == null) {
                    out.write(": ping\n\n".getBytes(StandardCharsets.UTF_8));
                } else {
                    String serialized = eventToJson(evt);
                    String payload = "data: " + serialized + "\n\n";
                    if ("MENU_WEEK_UPDATED".equals(evt.category())) {
                        payload += "event: menu-week-updated\ndata: " + serialized + "\n\n";
                    }
                    out.write(payload.getBytes(StandardCharsets.UTF_8));
                }
                out.flush();
            }
        } catch (IOException | InterruptedException e) {
            if (e instanceof InterruptedException) {
                Thread.currentThread().interrupt();
            }
        } finally {
            core.unsubscribeEvents(listener);
        }
    }

    private void handleEtudiantSolde(HttpExchange ex) throws IOException {
        if (!"POST".equalsIgnoreCase(ex.getRequestMethod())) {
            sendJson(ex, 405, "{\"error\":\"POST requis\"}");
            return;
        }
        Map<String, String> body = JsonUtil.parseFlatObject(readBody(ex));
        String idCarte = body.getOrDefault("idCarte", "");
        long deadlineMs = parseLongOrDefault(body.get("deadlineMs"), core.getConfig().getGrpcDeadlineMs());

        try {
            SoldeResponse resp = grpcStub
                    .withDeadlineAfter(deadlineMs, TimeUnit.MILLISECONDS)
                    .consulterSolde(ConsulterSoldeRequest.newBuilder().setIdCarte(idCarte).build());

            String json = String.format(
                    "{\"idCarte\":%s,\"nomEtudiant\":%s,\"soldeDt\":%s,\"ticketsAchetesJour\":%d,"
                            + "\"ticketsDisponibles\":%d,\"lmax\":%d,\"alerteSoldeFaible\":%s,\"seuilAlerteDt\":%s}",
                    JsonUtil.str(resp.getIdCarte()), JsonUtil.str(resp.getNomEtudiant()),
                    JsonUtil.num(resp.getSoldeDt()), resp.getTicketsAchetesJour(),
                    resp.getTicketsDisponibles(), resp.getLmax(),
                    resp.getAlerteSoldeFaible(), JsonUtil.num(resp.getSeuilAlerteDt()));
            sendJson(ex, 200, json);
        } catch (StatusRuntimeException e) {
            sendJson(ex, mapGrpcHttpStatus(e),
                    String.format("{\"error\":%s,\"grpcCode\":%s}",
                            JsonUtil.str(e.getStatus().getDescription()),
                            JsonUtil.str(e.getStatus().getCode().name())));
        }
    }

    private void handleEtudiantAcheter(HttpExchange ex) throws IOException {
        if (!"POST".equalsIgnoreCase(ex.getRequestMethod())) {
            sendJson(ex, 405, "{\"error\":\"POST requis\"}");
            return;
        }
        Map<String, String> body = JsonUtil.parseFlatObject(readBody(ex));
        String idCarte = body.getOrDefault("idCarte", "");
        String reqId = body.getOrDefault("requestId", "").trim();
        if (reqId.isEmpty()) {
            reqId = UUID.randomUUID().toString();
        }
        long deadlineMs = parseLongOrDefault(body.get("deadlineMs"), core.getConfig().getGrpcDeadlineMs());

        try {
            AcheterTicketResponse resp = grpcStub
                    .withDeadlineAfter(deadlineMs, TimeUnit.MILLISECONDS)
                    .acheterTicket(AcheterTicketRequest.newBuilder()
                            .setIdCarte(idCarte)
                            .setRequestId(reqId)
                            .build());

            String json = String.format(
                    "{\"idCarte\":%s,\"requestId\":%s,\"idVente\":%s,\"soldeApresDt\":%s,"
                            + "\"ticketsAchetesJour\":%d,\"ticketsDisponibles\":%d,\"lmax\":%d,"
                            + "\"alerteSoldeFaible\":%s,\"dejaTraite\":%s,\"message\":%s}",
                    JsonUtil.str(resp.getIdCarte()), JsonUtil.str(resp.getRequestId()),
                    JsonUtil.str(resp.getIdVente()), JsonUtil.num(resp.getSoldeApresDt()),
                    resp.getTicketsAchetesJour(), resp.getTicketsDisponibles(), resp.getLmax(),
                    resp.getAlerteSoldeFaible(), resp.getDejaTraite(), JsonUtil.str(resp.getMessage()));
            sendJson(ex, 200, json);
        } catch (StatusRuntimeException e) {
            sendJson(ex, mapGrpcHttpStatus(e),
                    String.format("{\"error\":%s,\"grpcCode\":%s,\"requestId\":%s}",
                            JsonUtil.str(e.getStatus().getDescription()),
                            JsonUtil.str(e.getStatus().getCode().name()),
                            JsonUtil.str(reqId)));
        }
    }

    private void handleCreerCarte(HttpExchange ex) throws IOException {
        if (!"POST".equalsIgnoreCase(ex.getRequestMethod())) {
            sendJson(ex, 405, "{\"error\":\"POST requis\"}");
            return;
        }
        Map<String, String> body = JsonUtil.parseFlatObject(readBody(ex));
        try {
            double solde = Double.parseDouble(body.getOrDefault("soldeInitialDt", "0").replace(',', '.'));
            CarteDTO c = getRmiService().creerCarte(body.get("idCarte"), body.get("nomEtudiant"), solde);
            sendJson(ex, 200, carteToJson(c));
        } catch (MontantInvalideException | NumberFormatException e) {
            sendJson(ex, 400, "{\"error\":" + JsonUtil.str(e.getMessage()) + "}");
        } catch (Exception e) {
            sendJson(ex, 500, "{\"error\":" + JsonUtil.str(e.getMessage()) + "}");
        }
    }

    private void handleRechargerCarte(HttpExchange ex) throws IOException {
        if (!"POST".equalsIgnoreCase(ex.getRequestMethod())) {
            sendJson(ex, 405, "{\"error\":\"POST requis\"}");
            return;
        }
        Map<String, String> body = JsonUtil.parseFlatObject(readBody(ex));
        try {
            double montant = Double.parseDouble(body.getOrDefault("montantDt", "0").replace(',', '.'));
            CarteDTO c = getRmiService().rechargerCarte(body.get("idCarte"), montant);
            sendJson(ex, 200, carteToJson(c));
        } catch (CarteIntrouvableException e) {
            sendJson(ex, 404, "{\"error\":" + JsonUtil.str(e.getMessage()) + "}");
        } catch (MontantInvalideException | NumberFormatException e) {
            sendJson(ex, 400, "{\"error\":" + JsonUtil.str(e.getMessage()) + "}");
        } catch (Exception e) {
            sendJson(ex, 500, "{\"error\":" + JsonUtil.str(e.getMessage()) + "}");
        }
    }

    private void handlePublierMenu(HttpExchange ex) throws IOException {
        if (!"POST".equalsIgnoreCase(ex.getRequestMethod())) {
            sendJson(ex, 405, "{\"error\":\"POST requis\"}");
            return;
        }
        Map<String, String> body = JsonUtil.parseFlatObject(readBody(ex));
        try {
            MenuDTO m = getRmiService().publierMenu(
                    body.get("entree"), body.get("platPrincipal"), body.get("dessert"));
            String json = String.format(
                    "{\"dateJour\":%s,\"entree\":%s,\"platPrincipal\":%s,\"dessert\":%s,\"horodatagePublication\":%s}",
                    JsonUtil.str(m.getDateJour()), JsonUtil.str(m.getEntree()),
                    JsonUtil.str(m.getPlatPrincipal()), JsonUtil.str(m.getDessert()),
                    JsonUtil.str(m.getHorodatagePublication()));
            sendJson(ex, 200, json);
        } catch (Exception e) {
            sendJson(ex, 500, "{\"error\":" + JsonUtil.str(e.getMessage()) + "}");
        }
    }

    private void handleToggleAlertes(HttpExchange ex) throws IOException {
        if (!"POST".equalsIgnoreCase(ex.getRequestMethod())) {
            sendJson(ex, 405, "{\"error\":\"POST requis\"}");
            return;
        }
        Map<String, String> body = JsonUtil.parseFlatObject(readBody(ex));
        boolean subscribe = !"false".equalsIgnoreCase(body.getOrDefault("subscribe", "true"));
        try {
            if (subscribe && !managerSubscribed) {
                getRmiService().sabonnerAlertes(webRmiCallback);
                managerSubscribed = true;
            } else if (!subscribe && managerSubscribed) {
                getRmiService().seDesabonnerAlertes(webRmiCallback);
                managerSubscribed = false;
            }
            sendJson(ex, 200, "{\"managerSubscribed\":" + managerSubscribed + "}");
        } catch (Exception e) {
            sendJson(ex, 500, "{\"error\":" + JsonUtil.str(e.getMessage()) + "}");
        }
    }

    private void handleTourniquetPassage(HttpExchange ex) throws IOException {
        if (!"POST".equalsIgnoreCase(ex.getRequestMethod())) {
            sendJson(ex, 405, "{\"error\":\"POST requis\"}");
            return;
        }
        Map<String, String> body = JsonUtil.parseFlatObject(readBody(ex));
        String command = body.getOrDefault("command", "").trim();
        if (command.isEmpty()) {
            String idCarte = body.getOrDefault("idCarte", "").trim();
            command = idCarte.isEmpty() ? "PING" : ("PASSAGE " + idCarte);
        }

        try (Socket socket = new Socket("localhost", tcpPort);
             BufferedReader in = new BufferedReader(
                     new InputStreamReader(socket.getInputStream(), StandardCharsets.UTF_8));
             PrintWriter out = new PrintWriter(
                     new OutputStreamWriter(socket.getOutputStream(), StandardCharsets.UTF_8), true)) {
            socket.setSoTimeout(3000);
            out.println(command);
            String response = in.readLine();
            String json = String.format("{\"sent\":%s,\"response\":%s,\"ok\":%s}",
                    JsonUtil.str(command), JsonUtil.str(response),
                    response != null && response.startsWith("OK "));
            sendJson(ex, 200, json);
        } catch (IOException e) {
            sendJson(ex, 500, "{\"error\":" + JsonUtil.str("Erreur TCP : " + e.getMessage()) + "}");
        }
    }

    private void handleLoadTest(HttpExchange ex) throws IOException {
        if (!"POST".equalsIgnoreCase(ex.getRequestMethod())) {
            sendJson(ex, 405, "{\"error\":\"POST requis\"}");
            return;
        }
        try {
            LoadTestRunner.LoadTestResult res = LoadTestRunner.run500Clients(core, grpcPort);
            sendJson(ex, 200, loadTestResultToJson(res));
        } catch (Exception e) {
            sendJson(ex, 500, "{\"error\":" + JsonUtil.str(e.getMessage()) + "}");
        }
    }

    private void handleStartLoadTest(HttpExchange ex) throws IOException {
        if (!"POST".equalsIgnoreCase(ex.getRequestMethod())) {
            sendJson(ex, 405, "{\"error\":\"POST requis\"}");
            return;
        }
        synchronized (this) {
            if (loadTestRunning) {
                sendJson(ex, 409, "{\"error\":\"Un test de charge est déjà en cours\"}");
                return;
            }
            loadTestRunning = true;
            loadTestProgress = 0;
            loadTestResultJson = null;
            loadTestError = null;
        }
        executor.submit(() -> {
            try {
                LoadTestRunner.LoadTestResult result =
                        LoadTestRunner.run500Clients(core, grpcPort, progress -> loadTestProgress = progress);
                loadTestResultJson = loadTestResultToJson(result);
            } catch (Exception e) {
                loadTestError = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
                core.recordEvent("LOADTEST-D4", "ERROR", "Échec du test de charge : " + loadTestError);
            } finally {
                loadTestRunning = false;
            }
        });
        sendJson(ex, 202, "{\"running\":true,\"progress\":0}");
    }

    private void handleLoadTestStatus(HttpExchange ex) throws IOException {
        if (!"GET".equalsIgnoreCase(ex.getRequestMethod())) {
            sendJson(ex, 405, "{\"error\":\"GET requis\"}");
            return;
        }
        String result = loadTestResultJson == null ? "null" : loadTestResultJson;
        String json = String.format("{\"running\":%s,\"progress\":%d,\"result\":%s,\"error\":%s}",
                loadTestRunning, loadTestProgress, result,
                loadTestError == null ? "null" : JsonUtil.str(loadTestError));
        sendJson(ex, 200, json);
    }

    private static String loadTestResultToJson(LoadTestRunner.LoadTestResult res) {
        return String.format(
                "{\"totalRequests\":%d,\"cardsUsed\":%d,\"lmax\":%d,\"succeeded\":%d,"
                        + "\"rejected\":%d,\"deduplicatedReplays\":%d,\"errors\":%d,"
                        + "\"durationMs\":%d,\"throughputReqPerSec\":%s,\"avgLatencyMs\":%s,"
                        + "\"p95LatencyMs\":%s,\"consistencyOk\":%s,\"consistencyDetails\":%s}",
                res.totalRequests(), res.cardsUsed(), res.lmax(), res.succeeded(),
                res.rejected(), res.deduplicatedReplays(), res.errors(),
                res.durationMs(), JsonUtil.numRaw(res.throughputReqPerSec()),
                JsonUtil.numRaw(res.avgLatencyMs()), JsonUtil.numRaw(res.p95LatencyMs()),
                res.consistencyOk(), JsonUtil.str(res.consistencyDetails()));
    }

    private static String carteToJson(CarteDTO c) {
        return String.format(
                "{\"idCarte\":%s,\"nomEtudiant\":%s,\"soldeDt\":%s,\"ticketsAchetesJour\":%d,"
                        + "\"ticketsDisponibles\":%d,\"dateJour\":%s}",
                JsonUtil.str(c.getIdCarte()), JsonUtil.str(c.getNomEtudiant()),
                JsonUtil.num(c.getSoldeDt()), c.getTicketsAchetesJour(),
                c.getTicketsDisponibles(), JsonUtil.str(c.getDateJour()));
    }

    private static String eventToJson(ServerEvent evt) {
        return String.format(
                "{\"id\":%d,\"timestamp\":%s,\"category\":%s,\"level\":%s,\"message\":%s}",
                evt.id(), JsonUtil.str(evt.timestamp()), JsonUtil.str(evt.category()),
                JsonUtil.str(evt.level()), JsonUtil.str(evt.message()));
    }

    private static int mapGrpcHttpStatus(StatusRuntimeException e) {
        return switch (e.getStatus().getCode()) {
            case NOT_FOUND -> 404;
            case INVALID_ARGUMENT -> 400;
            case FAILED_PRECONDITION -> 409;
            case DEADLINE_EXCEEDED -> 504;
            default -> 500;
        };
    }

    private static long parseLongOrDefault(String raw, long fallback) {
        if (raw == null || raw.isBlank()) return fallback;
        try {
            return Long.parseLong(raw.trim());
        } catch (NumberFormatException e) {
            return fallback;
        }
    }

    private static String readBody(HttpExchange ex) throws IOException {
        try (InputStream in = ex.getRequestBody()) {
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    private static String readBodyLimited(HttpExchange ex, int maximumBytes) throws IOException {
        try (InputStream in = ex.getRequestBody()) {
            byte[] body = in.readNBytes(maximumBytes + 1);
            if (body.length > maximumBytes) {
                throw new PayloadTooLargeException();
            }
            return new String(body, StandardCharsets.UTF_8);
        }
    }

    private static final class PayloadTooLargeException extends IOException {
    }

    private static void sendJson(HttpExchange ex, int status, String json) throws IOException {
        byte[] bytes = json.getBytes(StandardCharsets.UTF_8);
        ex.getResponseHeaders().set("Content-Type", "application/json; charset=UTF-8");
        ex.getResponseHeaders().set("Cache-Control", "no-store");
        ex.sendResponseHeaders(status, bytes.length);
        try (OutputStream out = ex.getResponseBody()) {
            out.write(bytes);
        }
    }

    private static List<String> getLanUrls(int port) {
        List<String> urls = new ArrayList<>();
        try {
            Enumeration<NetworkInterface> ifaces = NetworkInterface.getNetworkInterfaces();
            while (ifaces.hasMoreElements()) {
                NetworkInterface nif = ifaces.nextElement();
                if (!nif.isUp() || nif.isLoopback() || nif.isVirtual()) continue;
                Enumeration<InetAddress> addrs = nif.getInetAddresses();
                while (addrs.hasMoreElements()) {
                    InetAddress addr = addrs.nextElement();
                    if (addr instanceof Inet4Address && !addr.isLoopbackAddress()) {
                        urls.add("http://" + addr.getHostAddress() + ":" + port);
                    }
                }
            }
        } catch (Exception ignored) {
        }
        return urls;
    }
}
