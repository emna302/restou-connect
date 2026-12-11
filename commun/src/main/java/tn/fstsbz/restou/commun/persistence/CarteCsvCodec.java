package tn.fstsbz.restou.commun.persistence;

import tn.fstsbz.restou.commun.dto.CarteDTO;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;

/**
 * Serialisation et persistance explicites des cartes au format texte CSV (UTF-8, delimiteur ';').
 * Repond a l'exigence A4 : format lisible, sans ObjectInputStream sur socket, recharge au demarrage.
 */
public final class CarteCsvCodec {

    private static final String HEADER = "# idCarte;nomEtudiant;soldeMillimes;ticketsAchetesJour;ticketsDisponibles;dateJour";

    private CarteCsvCodec() {
    }

    /** Encode une carte en une ligne CSV explicite. */
    public static String encode(CarteDTO carte) {
        return String.join(";",
                escape(carte.getIdCarte()),
                escape(carte.getNomEtudiant()),
                Long.toString(carte.getSoldeMillimes()),
                Integer.toString(carte.getTicketsAchetesJour()),
                Integer.toString(carte.getTicketsDisponibles()),
                escape(carte.getDateJour()));
    }

    /** Decode une ligne CSV explicite en CarteDTO. */
    public static CarteDTO decode(String line) {
        List<String> cols = splitEscaped(line);
        if (cols.size() != 6) {
            throw new IllegalArgumentException("Ligne CSV carte invalide (6 colonnes attendues) : " + line);
        }
        return new CarteDTO(
                cols.get(0),
                cols.get(1),
                Long.parseLong(cols.get(2)),
                Integer.parseInt(cols.get(3)),
                Integer.parseInt(cols.get(4)),
                cols.get(5)
        );
    }

    /** Sauvegarde toutes les cartes dans le fichier cible via un fichier temporaire. */
    public static void saveAll(Path file, Collection<CarteDTO> cartes) throws IOException {
        Path parent = file.getParent();
        if (parent != null) {
            Files.createDirectories(parent);
        }
        StringBuilder sb = new StringBuilder();
        sb.append(HEADER).append(System.lineSeparator());
        for (CarteDTO carte : cartes) {
            sb.append(encode(carte)).append(System.lineSeparator());
        }
        Path tmp = file.resolveSibling(file.getFileName() + ".tmp");
        Files.writeString(tmp, sb.toString(), StandardCharsets.UTF_8);
        Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING);
    }

    /** Charge les cartes depuis le fichier CSV (retourne une liste vide si le fichier n'existe pas). */
    public static List<CarteDTO> loadAll(Path file) throws IOException {
        List<CarteDTO> result = new ArrayList<>();
        if (!Files.isRegularFile(file)) {
            return result;
        }
        List<String> lines = Files.readAllLines(file, StandardCharsets.UTF_8);
        for (String raw : lines) {
            String line = raw.trim();
            if (line.isEmpty() || line.startsWith("#")) {
                continue;
            }
            result.add(decode(line));
        }
        return result;
    }

    private static String escape(String value) {
        if (value == null) {
            return "";
        }
        return value
                .replace("\\", "\\\\")
                .replace(";", "\\;")
                .replace("\r", "")
                .replace("\n", " ");
    }

    private static List<String> splitEscaped(String line) {
        List<String> parts = new ArrayList<>();
        StringBuilder current = new StringBuilder();
        boolean escaped = false;
        for (int i = 0; i < line.length(); i++) {
            char c = line.charAt(i);
            if (escaped) {
                current.append(c);
                escaped = false;
            } else if (c == '\\') {
                escaped = true;
            } else if (c == ';') {
                parts.add(current.toString());
                current.setLength(0);
            } else {
                current.append(c);
            }
        }
        parts.add(current.toString());
        return parts;
    }
}
