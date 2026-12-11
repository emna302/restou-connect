package tn.fstsbz.restou.serveur.udp;

import tn.fstsbz.restou.commun.util.LogUtil;
import tn.fstsbz.restou.serveur.core.RestoUCoreService;

import java.io.IOException;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.SocketException;
import java.net.SocketTimeoutException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Recepteur UDP des heartbeats des tourniquets (Variante V1, exigence A2).
 * - Utilise setSoTimeout(receiveTimeoutMs) pour ne jamais bloquer indefiniment sur receive().
 * - Declare un tourniquet hors ligne si aucun signal n'est recu pendant offlineTimeoutMs (6 s).
 */
public class UdpHeartbeatServer {

    private static final String TAG = "UDP";

    public record TurnstileStatus(String id, boolean online, long lastSeenMs, long ageMs) {}

    private static final class Presence {
        volatile long lastSeenMs;
        volatile boolean online;

        Presence(long lastSeenMs, boolean online) {
            this.lastSeenMs = lastSeenMs;
            this.online = online;
        }
    }

    private final int port;
    private final int receiveTimeoutMs;
    private final long offlineTimeoutMs;
    private final RestoUCoreService core;
    private final ConcurrentHashMap<String, Presence> tourniquets = new ConcurrentHashMap<>();

    private volatile boolean running;
    private DatagramSocket socket;
    private Thread workerThread;

    public UdpHeartbeatServer(int port, int receiveTimeoutMs, long offlineTimeoutMs, RestoUCoreService core) {
        this.port = port;
        this.receiveTimeoutMs = receiveTimeoutMs;
        this.offlineTimeoutMs = offlineTimeoutMs;
        this.core = core;
        tourniquets.put("T1", new Presence(0, false));
        tourniquets.put("T2", new Presence(0, false));
    }

    public void start() throws SocketException {
        this.socket = new DatagramSocket(port);
        this.socket.setSoTimeout(receiveTimeoutMs);
        this.running = true;

        LogUtil.info(TAG, String.format(
                "Ecoute UDP heartbeat demarree sur le port %d (timeout reception=%dms, hors-ligne=%dms)",
                port, receiveTimeoutMs, offlineTimeoutMs));

        this.workerThread = Thread.ofVirtual().name("udp-heartbeat-server").start(this::runLoop);
    }

    private void runLoop() {
        byte[] buffer = new byte[512];
        while (running) {
            DatagramPacket packet = new DatagramPacket(buffer, buffer.length);
            try {
                socket.receive(packet);
                String msg = new String(packet.getData(), packet.getOffset(), packet.getLength(), StandardCharsets.UTF_8).trim();
                handleDatagram(msg);
            } catch (SocketTimeoutException e) {
                // Delai normal (A2) : permet de verifier les tourniquets hors ligne sans blocage
            } catch (SocketException e) {
                if (running) {
                    LogUtil.warn(TAG, "Erreur socket UDP : " + e.getMessage());
                }
            } catch (IOException e) {
                if (running) {
                    LogUtil.warn(TAG, "Erreur I/O UDP : " + e.getMessage());
                }
            }
            checkOfflineTurnstiles();
        }
    }

    private void handleDatagram(String msg) {
        if (!msg.startsWith("HEARTBEAT;")) {
            LogUtil.warn(TAG, "Datagramme UDP ignore (format inconnu) : " + msg);
            return;
        }
        String id = msg.substring("HEARTBEAT;".length()).trim();
        if (id.isEmpty()) {
            return;
        }
        long now = System.currentTimeMillis();
        Presence p = tourniquets.get(id);
        if (p == null) {
            tourniquets.put(id, new Presence(now, true));
            LogUtil.info(TAG, "Tourniquet " + id + " en ligne (premier heartbeat recu)");
            core.notifierAlertes("TOURNIQUET_EN_LIGNE", "Tourniquet " + id + " connecte.");
        } else {
            boolean wasOffline = !p.online;
            p.lastSeenMs = now;
            p.online = true;
            if (wasOffline) {
                LogUtil.info(TAG, "Tourniquet " + id + " de nouveau en ligne");
                core.notifierAlertes("TOURNIQUET_EN_LIGNE", "Tourniquet " + id + " retabli.");
            }
        }
    }

    private void checkOfflineTurnstiles() {
        long now = System.currentTimeMillis();
        for (Map.Entry<String, Presence> entry : tourniquets.entrySet()) {
            Presence p = entry.getValue();
            if (p.online && (now - p.lastSeenMs) > offlineTimeoutMs) {
                p.online = false;
                String msg = String.format("Tourniquet %s HORS LIGNE (aucun heartbeat depuis > %d ms)",
                        entry.getKey(), offlineTimeoutMs);
                LogUtil.warn(TAG, msg);
                core.notifierAlertes("TOURNIQUET_HORS_LIGNE", msg);
            }
        }
    }

    public boolean isOnline(String tourniquetId) {
        Presence p = tourniquets.get(tourniquetId);
        return p != null && p.online;
    }

    public List<TurnstileStatus> getTurnstileStatuses() {
        long now = System.currentTimeMillis();
        List<TurnstileStatus> list = new ArrayList<>();
        for (Map.Entry<String, Presence> entry : tourniquets.entrySet()) {
            Presence p = entry.getValue();
            long ageMs = p.lastSeenMs == 0 ? -1L : Math.max(0L, now - p.lastSeenMs);
            list.add(new TurnstileStatus(entry.getKey(), p.online, p.lastSeenMs, ageMs));
        }
        list.sort(Comparator.comparing(TurnstileStatus::id));
        return list;
    }

    public int getPort() {
        return socket != null ? socket.getLocalPort() : port;
    }

    public boolean isRunning() {
        return running && socket != null && !socket.isClosed();
    }

    public void stop() {
        running = false;
        if (socket != null && !socket.isClosed()) {
            socket.close();
        }
        if (workerThread != null) {
            workerThread.interrupt();
        }
        LogUtil.info(TAG, "Serveur UDP arrete.");
    }
}
