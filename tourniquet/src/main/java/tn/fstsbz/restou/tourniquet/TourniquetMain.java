package tn.fstsbz.restou.tourniquet;

import tn.fstsbz.restou.commun.config.AppConfig;
import tn.fstsbz.restou.commun.util.LogUtil;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.io.PrintWriter;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetAddress;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.Scanner;

/**
 * Simulateur de tourniquet (Variante V1 : TCP texte + UDP heartbeat).
 * - Envoie un datagramme UDP HEARTBEAT;<id> toutes les 2 s (A2).
 * - Echange des commandes UTF-8 delimitees par ligne sur TCP (A1) :
 *   PASSAGE <idCarte> -> OK <idCarte> TICKETS_RESTANTS=<n> / ERR <motif>
 */
public class TourniquetMain {

    private static volatile boolean running = true;

    public static void main(String[] args) {
        String id = resolveTourniquetId(args);
        String tag = "TOURNIQUET-" + id;
        AppConfig config = AppConfig.load();

        LogUtil.info(tag, String.format("Demarrage tourniquet %s -> TCP=%s:%d, UDP=%s:%d (%s)",
                id, config.getServerHost(), config.getTcpPort(),
                config.getServerHost(), config.getUdpPort(), config.getVariant()));

        Thread heartbeatThread = Thread.ofVirtual().name("udp-hb-" + id)
                .start(() -> runHeartbeatLoop(id, tag, config));

        try {
            runTcpConsole(tag, config);
        } finally {
            running = false;
            heartbeatThread.interrupt();
            LogUtil.info(tag, "Tourniquet " + id + " arrete.");
        }
    }

    private static String resolveTourniquetId(String[] args) {
        if (args != null && args.length > 0 && !args[0].isBlank()) {
            return args[0].trim();
        }
        String prop = System.getProperty("tourniquet.id");
        if (prop != null && !prop.isBlank()) {
            return prop.trim();
        }
        return "T1";
    }

    /** Envoie periodiquement HEARTBEAT;<id> via UDP sans blocage (A2). */
    private static void runHeartbeatLoop(String id, String tag, AppConfig config) {
        try (DatagramSocket udpSocket = new DatagramSocket()) {
            udpSocket.setSoTimeout(config.getUdpReceiveTimeoutMs());
            InetAddress addr = InetAddress.getByName(config.getServerHost());
            byte[] payload = ("HEARTBEAT;" + id).getBytes(StandardCharsets.UTF_8);

            while (running) {
                DatagramPacket packet = new DatagramPacket(payload, payload.length, addr, config.getUdpPort());
                udpSocket.send(packet);
                try {
                    Thread.sleep(config.getUdpHeartbeatIntervalMs());
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    break;
                }
            }
        } catch (IOException e) {
            if (running) {
                LogUtil.warn(tag, "Erreur UDP heartbeat : " + e.getMessage());
            }
        }
    }

    private static void runTcpConsole(String tag, AppConfig config) {
        try (Socket socket = new Socket(config.getServerHost(), config.getTcpPort());
             BufferedReader in = new BufferedReader(
                     new InputStreamReader(socket.getInputStream(), StandardCharsets.UTF_8));
             PrintWriter out = new PrintWriter(
                     new OutputStreamWriter(socket.getOutputStream(), StandardCharsets.UTF_8), true);
             Scanner scanner = new Scanner(System.in, StandardCharsets.UTF_8)) {

            socket.setSoTimeout(5000);
            LogUtil.info(tag, "Connecte au serveur TCP. Tapez un ID carte (ex: C001), une commande brute (ex: PING), ou 'quit'.");

            while (running) {
                System.out.print("[" + tag + "] > ");
                if (!scanner.hasNextLine()) {
                    break;
                }
                String input = scanner.nextLine().trim();
                if ("quit".equalsIgnoreCase(input) || "exit".equalsIgnoreCase(input)) {
                    break;
                }
                if (input.isEmpty()) {
                    continue;
                }

                // Raccourci : un identifiant seul est envoye comme "PASSAGE <id>" ;
                // toute autre chaine (ex: "PASSAGE", "PING") est envoyee brute pour tester A1.
                String wireCommand = (!input.contains(" ") && !input.equalsIgnoreCase("PING")
                        && !input.equalsIgnoreCase("PASSAGE"))
                        ? "PASSAGE " + input
                        : input;

                out.println(wireCommand);
                String response = in.readLine();
                if (response == null) {
                    LogUtil.warn(tag, "Serveur TCP deconnecte (EOF recu).");
                    break;
                }
                LogUtil.info(tag, String.format("Envoye: '%s' -> Recu: '%s'", wireCommand, response));
            }
        } catch (IOException e) {
            LogUtil.warn(tag, "Erreur connexion TCP : " + e.getMessage());
        }
    }
}
