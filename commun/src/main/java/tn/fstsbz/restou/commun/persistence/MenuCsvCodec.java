package tn.fstsbz.restou.commun.persistence;

import tn.fstsbz.restou.commun.dto.WeeklyMenuEntry;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.DayOfWeek;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;

public final class MenuCsvCodec {

    private static final String HEADER = "# day;title;description;imageFile;updatedAt";

    private MenuCsvCodec() {
    }

    public static String encode(WeeklyMenuEntry entry) {
        requireMenuDay(entry.day());
        return String.join(";",
                entry.day().name(),
                escape(entry.title()),
                escape(entry.description()),
                escape(entry.imageFile()),
                escape(entry.updatedAt()));
    }

    public static WeeklyMenuEntry decode(String line) {
        List<String> columns = splitEscaped(line);
        if (columns.size() != 5) {
            throw new IllegalArgumentException("Ligne CSV menu invalide (5 colonnes attendues).");
        }
        DayOfWeek day;
        try {
            day = DayOfWeek.valueOf(columns.get(0));
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException("Jour de menu invalide : " + columns.get(0), e);
        }
        requireMenuDay(day);
        return new WeeklyMenuEntry(day, columns.get(1), columns.get(2), columns.get(3), columns.get(4));
    }

    public static void saveAll(Path file, Collection<WeeklyMenuEntry> entries) throws IOException {
        Path parent = file.getParent();
        if (parent != null) {
            Files.createDirectories(parent);
        }
        StringBuilder content = new StringBuilder(HEADER).append(System.lineSeparator());
        entries.stream()
                .sorted(Comparator.comparingInt(entry -> entry.day().getValue()))
                .forEach(entry -> content.append(encode(entry)).append(System.lineSeparator()));
        Path temporary = file.resolveSibling(file.getFileName() + ".tmp");
        Files.writeString(temporary, content.toString(), StandardCharsets.UTF_8);
        Files.move(temporary, file, StandardCopyOption.REPLACE_EXISTING);
    }

    public static List<WeeklyMenuEntry> loadAll(Path file) throws IOException {
        List<WeeklyMenuEntry> entries = new ArrayList<>();
        if (!Files.isRegularFile(file)) {
            return entries;
        }
        for (String raw : Files.readAllLines(file, StandardCharsets.UTF_8)) {
            String line = raw.trim();
            if (!line.isEmpty() && !line.startsWith("#")) {
                entries.add(decode(line));
            }
        }
        return entries;
    }

    public static void requireMenuDay(DayOfWeek day) {
        if (day == null || day == DayOfWeek.SUNDAY) {
            throw new IllegalArgumentException("Le menu est disponible du lundi au samedi.");
        }
    }

    private static String escape(String value) {
        if (value == null) {
            return "";
        }
        return value.replace("\\", "\\\\")
                .replace(";", "\\;")
                .replace("\r", "")
                .replace("\n", " ");
    }

    private static List<String> splitEscaped(String line) {
        List<String> columns = new ArrayList<>();
        StringBuilder current = new StringBuilder();
        boolean escaped = false;
        for (int i = 0; i < line.length(); i++) {
            char character = line.charAt(i);
            if (escaped) {
                current.append(character);
                escaped = false;
            } else if (character == '\\') {
                escaped = true;
            } else if (character == ';') {
                columns.add(current.toString());
                current.setLength(0);
            } else {
                current.append(character);
            }
        }
        if (escaped) {
            current.append('\\');
        }
        columns.add(current.toString());
        return columns;
    }
}
