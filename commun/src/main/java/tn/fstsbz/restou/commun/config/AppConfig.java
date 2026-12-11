package tn.fstsbz.restou.commun.config;

import tn.fstsbz.restou.commun.util.MontantUtil;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Properties;

/**
 * Charge la configuration depuis config.properties (ressource classpath ou fichier local)
 * avec surcharge possible par proprietes systeme (-Drestou.*) ou variables d'environnement.
 * Calcule automatiquement Lmax, S et les ports P..P+3 a partir du numero de binome n.
 */
public final class AppConfig {

    private final int binomeN;
    private final String variant;
    private final int lmax;
    private final long seuilAlerteMillimes;
    private final long prixTicketMillimes;
    private final int basePort;
    private final int tcpPort;
    private final int udpPort;
    private final int rmiPort;
    private final int grpcPort;
    private final String serverHost;
    private final long simulatedDelayMs;
    private final long grpcDeadlineMs;
    private final long udpHeartbeatIntervalMs;
    private final long udpOfflineTimeoutMs;
    private final int udpReceiveTimeoutMs;
    private final Path cartesFile;
    private final int webPort;

    private AppConfig(Builder b) {
        this.binomeN = b.binomeN;
        this.variant = (b.binomeN % 2 != 0) ? "V1" : "V2";
        this.lmax = 1 + (b.binomeN % 3);
        this.seuilAlerteMillimes = (1 + (b.binomeN % 4)) * MontantUtil.MILLIMES_PAR_DT;
        this.prixTicketMillimes = MontantUtil.PRIX_TICKET_MILLIMES;
        this.basePort = (b.basePortOverride > 0) ? b.basePortOverride : (20000 + 10 * b.binomeN);
        this.tcpPort = this.basePort;
        this.udpPort = this.basePort + 1;
        this.rmiPort = this.basePort + 2;
        this.grpcPort = this.basePort + 3;
        this.serverHost = b.serverHost;
        this.simulatedDelayMs = b.simulatedDelayMs;
        this.grpcDeadlineMs = b.grpcDeadlineMs;
        this.udpHeartbeatIntervalMs = b.udpHeartbeatIntervalMs;
        this.udpOfflineTimeoutMs = b.udpOfflineTimeoutMs;
        this.udpReceiveTimeoutMs = b.udpReceiveTimeoutMs;
        this.cartesFile = Path.of(b.cartesFile);
        this.webPort = b.webPort;
    }

    /** Charge la configuration par defaut (classpath + ./config.properties + -D/env). */
    public static AppConfig load() {
        Properties props = new Properties();
        try (InputStream in = AppConfig.class.getClassLoader().getResourceAsStream("config.properties")) {
            if (in != null) {
                props.load(in);
            }
        } catch (IOException e) {
            throw new IllegalStateException("Impossible de lire config.properties depuis le classpath", e);
        }

        // Surcharge optionnelle par un fichier config.properties dans le repertoire courant
        Path localFile = Path.of("config.properties");
        if (Files.isRegularFile(localFile)) {
            try (InputStream in = Files.newInputStream(localFile)) {
                props.load(in);
            } catch (IOException e) {
                throw new IllegalStateException("Impossible de lire ./config.properties", e);
            }
        }

        int n = parseIntSetting("restou.n", "RESTOU_N", props.getProperty("binome.n", "1"));
        String host = resolveSetting("restou.host", "RESTOU_HOST", props.getProperty("server.host", "localhost"));
        long delayMs = parseLongSetting("restou.delayMs", "RESTOU_DELAY_MS",
                props.getProperty("server.simulatedDelayMs", "300"));
        long deadlineMs = parseLongSetting("restou.deadlineMs", "RESTOU_DEADLINE_MS",
                props.getProperty("grpc.deadlineMs", "3000"));
        long hbMs = parseLongSetting("restou.udpHeartbeatMs", "RESTOU_UDP_HEARTBEAT_MS",
                props.getProperty("udp.heartbeatIntervalMs", "2000"));
        long offlineMs = parseLongSetting("restou.udpOfflineMs", "RESTOU_UDP_OFFLINE_MS",
                props.getProperty("udp.offlineTimeoutMs", "6000"));
        int udpRecvMs = parseIntSetting("restou.udpReceiveMs", "RESTOU_UDP_RECEIVE_MS",
                props.getProperty("udp.receiveTimeoutMs", "1000"));
        String file = resolveSetting("restou.cartesFile", "RESTOU_CARTES_FILE",
                props.getProperty("persistence.cartesFile", "data/restou-cartes.csv"));
        int webPort = parseIntSetting("restou.webPort", "RESTOU_WEB_PORT",
                props.getProperty("web.port", "8080"));

        return new Builder()
                .binomeN(n)
                .serverHost(host)
                .simulatedDelayMs(delayMs)
                .grpcDeadlineMs(deadlineMs)
                .udpHeartbeatIntervalMs(hbMs)
                .udpOfflineTimeoutMs(offlineMs)
                .udpReceiveTimeoutMs(udpRecvMs)
                .cartesFile(file)
                .webPort(webPort)
                .build();
    }

    /** Cree un builder pre-rempli pour les tests unitaires/integration. */
    public static Builder builder() {
        return new Builder();
    }

    private static String resolveSetting(String sysProp, String envVar, String fallback) {
        String prop = System.getProperty(sysProp);
        if (prop != null && !prop.isBlank()) {
            return prop.trim();
        }
        String env = System.getenv(envVar);
        if (env != null && !env.isBlank()) {
            return env.trim();
        }
        return fallback.trim();
    }

    private static int parseIntSetting(String sysProp, String envVar, String fallback) {
        return Integer.parseInt(resolveSetting(sysProp, envVar, fallback));
    }

    private static long parseLongSetting(String sysProp, String envVar, String fallback) {
        return Long.parseLong(resolveSetting(sysProp, envVar, fallback));
    }

    public int getBinomeN() { return binomeN; }
    public String getVariant() { return variant; }
    public int getLmax() { return lmax; }
    public long getSeuilAlerteMillimes() { return seuilAlerteMillimes; }
    public double getSeuilAlerteDt() { return MontantUtil.millimesToDt(seuilAlerteMillimes); }
    public long getPrixTicketMillimes() { return prixTicketMillimes; }
    public int getBasePort() { return basePort; }
    public int getTcpPort() { return tcpPort; }
    public int getUdpPort() { return udpPort; }
    public int getRmiPort() { return rmiPort; }
    public int getGrpcPort() { return grpcPort; }
    public String getServerHost() { return serverHost; }
    public long getSimulatedDelayMs() { return simulatedDelayMs; }
    public long getGrpcDeadlineMs() { return grpcDeadlineMs; }
    public long getUdpHeartbeatIntervalMs() { return udpHeartbeatIntervalMs; }
    public long getUdpOfflineTimeoutMs() { return udpOfflineTimeoutMs; }
    public int getUdpReceiveTimeoutMs() { return udpReceiveTimeoutMs; }
    public Path getCartesFile() { return cartesFile; }
    public int getWebPort() { return webPort; }

    @Override
    public String toString() {
        return String.format(
                "Binome G%02d (%s) | Lmax=%d | S=%s | Ports TCP=%d, UDP=%d, RMI=%d, gRPC=%d, Web=%d | delai=%dms",
                binomeN, variant, lmax, MontantUtil.formatDt(seuilAlerteMillimes),
                tcpPort, udpPort, rmiPort, grpcPort, webPort, simulatedDelayMs);
    }

    public static final class Builder {
        private int binomeN = 1;
        private int basePortOverride = -1;
        private String serverHost = "localhost";
        private long simulatedDelayMs = 300;
        private long grpcDeadlineMs = 3000;
        private long udpHeartbeatIntervalMs = 2000;
        private long udpOfflineTimeoutMs = 6000;
        private int udpReceiveTimeoutMs = 1000;
        private String cartesFile = "data/restou-cartes.csv";
        private int webPort = 8080;

        public Builder binomeN(int binomeN) { this.binomeN = binomeN; return this; }
        public Builder basePortOverride(int basePort) { this.basePortOverride = basePort; return this; }
        public Builder serverHost(String serverHost) { this.serverHost = serverHost; return this; }
        public Builder simulatedDelayMs(long ms) { this.simulatedDelayMs = ms; return this; }
        public Builder grpcDeadlineMs(long ms) { this.grpcDeadlineMs = ms; return this; }
        public Builder udpHeartbeatIntervalMs(long ms) { this.udpHeartbeatIntervalMs = ms; return this; }
        public Builder udpOfflineTimeoutMs(long ms) { this.udpOfflineTimeoutMs = ms; return this; }
        public Builder udpReceiveTimeoutMs(int ms) { this.udpReceiveTimeoutMs = ms; return this; }
        public Builder cartesFile(String cartesFile) { this.cartesFile = cartesFile; return this; }
        public Builder webPort(int webPort) { this.webPort = webPort; return this; }

        public AppConfig build() {
            return new AppConfig(this);
        }
    }
}
