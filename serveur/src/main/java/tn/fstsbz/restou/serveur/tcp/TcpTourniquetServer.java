package tn.fstsbz.restou.serveur.tcp;

import tn.fstsbz.restou.commun.util.LogUtil;
import tn.fstsbz.restou.serveur.core.PassageResult;
import tn.fstsbz.restou.serveur.core.RestoUCoreService;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.io.PrintWriter;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.SocketException;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Serveur TCP concurrent pour les tourniquets (Variante V1, exigences A1 & A3).
 * Protocole texte UTF-8 delimite par fin de ligne :
 *   Requete : PASSAGE <idCarte>
 *   Reponse : OK <idCarte> TICKETS_RESTANTS=<n>  ou  ERR <MOTIF>
 */
public class TcpTourniquetServer {

    private static final String TAG = "TCP";

    private final int port;
    private final RestoUCoreService core;
    private final ExecutorService virtualExecutor = Executors.newVirtualThreadPerTaskExecutor();
    private volatile boolean running;
    private ServerSocket serverSocket;

    public TcpTourniquetServer(int port, RestoUCoreService core) {
        this.port = port;
        this.core = core;
    }

    public void start() throws IOException {
        this.serverSocket = new ServerSocket(port);
        this.running = true;
        LogUtil.info(TAG, "Serveur TCP tourniquets demarre sur le port " + port + " (threads virtuels)");

        virtualExecutor.submit(() -> {
            while (running) {
                try {
                    Socket client = serverSocket.accept();
                    virtualExecutor.submit(() -> handleClient(client));
                } catch (SocketException e) {
                    if (running) {
                        LogUtil.warn(TAG, "Erreur accept TCP : " + e.getMessage());
                    }
                } catch (IOException e) {
                    if (running) {
                        LogUtil.warn(TAG, "Erreur I/O accept TCP : " + e.getMessage());
                    }
                }
            }
        });
    }

    private void handleClient(Socket socket) {
        String remote = socket.getRemoteSocketAddress().toString();
        LogUtil.info(TAG, "Connexion tourniquet ouverte depuis " + remote);

        try (socket;
             BufferedReader in = new BufferedReader(
                     new InputStreamReader(socket.getInputStream(), StandardCharsets.UTF_8));
             PrintWriter out = new PrintWriter(
                     new OutputStreamWriter(socket.getOutputStream(), StandardCharsets.UTF_8), true)) {

            String line;
            while ((line = in.readLine()) != null) {
                String response = processCommand(line);
                out.println(response);
            }
            // Fin de flux (EOF) proprement geree lorsque le client ferme sa socket
            LogUtil.info(TAG, "Fin de flux (EOF) propre pour le tourniquet " + remote);
        } catch (IOException e) {
            if (running) {
                LogUtil.warn(TAG, "Connexion tourniquet interrompue (" + remote + ") : " + e.getMessage());
            }
        }
    }

    /** Parse et execute une commande texte recue sur la socket TCP. */
    String processCommand(String rawLine) {
        if (rawLine == null) {
            return "ERR COMMANDE_INVALIDE";
        }
        String trimmed = rawLine.trim();
        if (trimmed.isEmpty()) {
            return "ERR COMMANDE_INVALIDE";
        }
        String[] tokens = trimmed.split("\\s+");
        if (tokens.length != 2 || !"PASSAGE".equals(tokens[0])) {
            LogUtil.warn(TAG, "Commande invalide recue : '" + trimmed + "'");
            core.recordEvent("TCP", "WARN", "Commande invalide recue : " + trimmed);
            return "ERR COMMANDE_INVALIDE";
        }
        PassageResult result = core.validerPassage(tokens[1]);
        return result.toTcpLine();
    }

    public int getPort() {
        return serverSocket != null ? serverSocket.getLocalPort() : port;
    }

    public void stop() {
        running = false;
        if (serverSocket != null && !serverSocket.isClosed()) {
            try {
                serverSocket.close();
            } catch (IOException ignored) {
            }
        }
        virtualExecutor.close();
        LogUtil.info(TAG, "Serveur TCP arrete.");
    }
}
