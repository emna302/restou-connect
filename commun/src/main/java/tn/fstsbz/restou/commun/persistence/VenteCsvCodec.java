package tn.fstsbz.restou.commun.persistence;

import tn.fstsbz.restou.commun.dto.VenteDTO;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;

/** Persistance explicite des ventes en CSV UTF-8. */
public final class VenteCsvCodec {

    private static final String HEADER =
            "# idVente;idCarte;requestId;montantMillimes;soldeApresMillimes;horodatage";

    private VenteCsvCodec() {
    }

    public static String encode(VenteDTO vente) {
        return String.join(";",
                escape(vente.getIdVente()),
                escape(vente.getIdCarte()),
                escape(vente.getRequestId()),
                Long.toString(vente.getMontantMillimes()),
                Long.toString(vente.getSoldeApresMillimes()),
                escape(vente.getHorodatage()));
    }

    public static VenteDTO decode(String line) {
        List<String> columns = splitEscaped(line);
        if (columns.size() != 6) {
            throw new IllegalArgumentException("Ligne CSV vente invalide (6 colonnes attendues).");
        }
        return new VenteDTO(
                columns.get(0),
                columns.get(1),
                columns.get(2),
                Long.parseLong(columns.get(3)),
                Long.parseLong(columns.get(4)),
                columns.get(5));
    }

    public static void saveAll(Path file, Collection<VenteDTO> ventes) throws IOException {
        Path parent = file.getParent();
        if (parent != null) Files.createDirectories(parent);
        StringBuilder content = new StringBuilder(HEADER).append(System.lineSeparator());
        for (VenteDTO vente : ventes) {
            content.append(encode(vente)).append(System.lineSeparator());
        }
        Path temporary = file.resolveSibling(file.getFileName() + ".tmp");
        Files.writeString(temporary, content.toString(), StandardCharsets.UTF_8);
        Files.move(temporary, file, StandardCopyOption.REPLACE_EXISTING);
    }

    public static List<VenteDTO> loadAll(Path file) throws IOException {
        List<VenteDTO> result = new ArrayList<>();
        if (!Files.isRegularFile(file)) return result;
        for (String line : Files.readAllLines(file, StandardCharsets.UTF_8)) {
            String value = line.trim();
            if (!value.isEmpty() && !value.startsWith("#")) result.add(decode(value));
        }
        return result;
    }

    private static String escape(String value) {
        if (value == null) return "";
        return value.replace("\\", "\\\\")
                .replace(";", "\\;")
                .replace("\r", "")
                .replace("\n", " ");
    }

    private static List<String> splitEscaped(String line) {
        List<String> columns = new ArrayList<>();
        StringBuilder column = new StringBuilder();
        boolean escaped = false;
        for (int i = 0; i < line.length(); i++) {
            char character = line.charAt(i);
            if (escaped) {
                column.append(character);
                escaped = false;
            } else if (character == '\\') {
                escaped = true;
            } else if (character == ';') {
                columns.add(column.toString());
                column.setLength(0);
            } else {
                column.append(character);
            }
        }
        if (escaped) column.append('\\');
        columns.add(column.toString());
        return columns;
    }
}
