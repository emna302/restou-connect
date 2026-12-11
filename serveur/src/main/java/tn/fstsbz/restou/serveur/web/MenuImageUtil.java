package tn.fstsbz.restou.serveur.web;

import java.nio.file.Path;
import java.util.Base64;
import java.util.Locale;
import java.util.regex.Pattern;

public final class MenuImageUtil {

    public static final int MAX_IMAGE_BYTES = 2 * 1024 * 1024;
    private static final int MAX_BASE64_CHARS = ((MAX_IMAGE_BYTES + 2) / 3) * 4;
    private static final Pattern SAFE_IMAGE_NAME = Pattern.compile("[a-f0-9]{32}\\.(jpg|png|webp)");
    private static final byte[] PNG_SIGNATURE = {
            (byte) 0x89, 'P', 'N', 'G', 0x0d, 0x0a, 0x1a, 0x0a
    };

    private MenuImageUtil() {
    }

    public static ValidatedImage decodeAndValidate(String data, String contentType) {
        String encoded = data == null ? "" : data.trim();
        String declaredType = contentType == null ? "" : contentType.trim().toLowerCase(Locale.ROOT);
        if (encoded.startsWith("data:")) {
            int comma = encoded.indexOf(',');
            if (comma < 0) {
                throw new IllegalArgumentException("Données d'image invalides.");
            }
            String dataHeader = encoded.substring(5, comma);
            int separator = dataHeader.indexOf(';');
            String headerType = (separator < 0 ? dataHeader : dataHeader.substring(0, separator))
                    .toLowerCase(Locale.ROOT);
            if (!declaredType.isEmpty() && !declaredType.equals(headerType)) {
                throw new IllegalArgumentException("Le type MIME de l'image ne correspond pas.");
            }
            declaredType = headerType;
            encoded = encoded.substring(comma + 1);
        }
        if (encoded.length() > MAX_BASE64_CHARS) {
            throw new IllegalArgumentException("L'image ne peut pas dépasser 2 Mo.");
        }
        String extension = switch (declaredType) {
            case "image/jpeg", "image/jpg" -> "jpg";
            case "image/png" -> "png";
            case "image/webp" -> "webp";
            default -> throw new IllegalArgumentException("Format refusé : utilisez JPG, PNG ou WebP.");
        };
        byte[] bytes;
        try {
            bytes = Base64.getDecoder().decode(encoded);
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException("Données d'image Base64 invalides.", e);
        }
        if (bytes.length == 0) {
            throw new IllegalArgumentException("L'image est vide.");
        }
        if (bytes.length > MAX_IMAGE_BYTES) {
            throw new IllegalArgumentException("L'image ne peut pas dépasser 2 Mo.");
        }
        if (!matchesImageContainer(bytes, extension)) {
            throw new IllegalArgumentException("Le contenu ne correspond pas au format d'image annoncé.");
        }
        String normalizedType = extension.equals("jpg") ? "image/jpeg" : "image/" + extension;
        return new ValidatedImage(bytes, extension, normalizedType);
    }

    public static Path resolveImage(Path directory, String fileName) {
        if (fileName == null || !SAFE_IMAGE_NAME.matcher(fileName).matches()) {
            throw new IllegalArgumentException("Nom de fichier image invalide.");
        }
        Path root = directory.toAbsolutePath().normalize();
        Path image = root.resolve(fileName).normalize();
        if (!image.startsWith(root)) {
            throw new IllegalArgumentException("Chemin d'image invalide.");
        }
        return image;
    }

    private static boolean matchesImageContainer(byte[] bytes, String extension) {
        return switch (extension) {
            case "jpg" -> bytes.length >= 4
                    && (bytes[0] & 0xff) == 0xff && (bytes[1] & 0xff) == 0xd8 && (bytes[2] & 0xff) == 0xff
                    && (bytes[bytes.length - 2] & 0xff) == 0xff && (bytes[bytes.length - 1] & 0xff) == 0xd9;
            case "png" -> isPng(bytes);
            case "webp" -> isWebp(bytes);
            default -> false;
        };
    }

    private static boolean isPng(byte[] bytes) {
        if (!startsWith(bytes, PNG_SIGNATURE) || bytes.length < 45
                || readBigEndianInt(bytes, 8) != 13
                || bytes[12] != 'I' || bytes[13] != 'H' || bytes[14] != 'D' || bytes[15] != 'R'
                || readBigEndianInt(bytes, 16) <= 0 || readBigEndianInt(bytes, 20) <= 0) {
            return false;
        }
        int end = bytes.length - 12;
        return bytes[end] == 0 && bytes[end + 1] == 0 && bytes[end + 2] == 0 && bytes[end + 3] == 0
                && bytes[end + 4] == 'I' && bytes[end + 5] == 'E'
                && bytes[end + 6] == 'N' && bytes[end + 7] == 'D';
    }

    private static boolean isWebp(byte[] bytes) {
        if (bytes.length < 20 || bytes[0] != 'R' || bytes[1] != 'I' || bytes[2] != 'F' || bytes[3] != 'F'
                || bytes[8] != 'W' || bytes[9] != 'E' || bytes[10] != 'B' || bytes[11] != 'P') {
            return false;
        }
        long declaredLength = Integer.toUnsignedLong(readLittleEndianInt(bytes, 4)) + 8L;
        long chunkLength = Integer.toUnsignedLong(readLittleEndianInt(bytes, 16));
        return declaredLength == bytes.length && chunkLength > 0 && chunkLength <= bytes.length - 20L
                && bytes[12] == 'V' && bytes[13] == 'P' && bytes[14] == '8';
    }

    private static int readBigEndianInt(byte[] bytes, int offset) {
        return (bytes[offset] & 0xff) << 24 | (bytes[offset + 1] & 0xff) << 16
                | (bytes[offset + 2] & 0xff) << 8 | bytes[offset + 3] & 0xff;
    }

    private static int readLittleEndianInt(byte[] bytes, int offset) {
        return bytes[offset] & 0xff | (bytes[offset + 1] & 0xff) << 8
                | (bytes[offset + 2] & 0xff) << 16 | (bytes[offset + 3] & 0xff) << 24;
    }

    private static boolean startsWith(byte[] bytes, byte[] prefix) {
        if (bytes.length < prefix.length) {
            return false;
        }
        for (int i = 0; i < prefix.length; i++) {
            if (bytes[i] != prefix[i]) {
                return false;
            }
        }
        return true;
    }

    public record ValidatedImage(byte[] bytes, String extension, String contentType) {
    }
}
