package tn.fstsbz.restou.serveur.web;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.Base64;

import static org.junit.jupiter.api.Assertions.*;

class MenuImageUtilTest {

    @Test
    void rejectsOversizedAndInvalidImages() {
        String oversized = Base64.getEncoder().encodeToString(new byte[MenuImageUtil.MAX_IMAGE_BYTES + 1]);
        assertThrows(IllegalArgumentException.class,
                () -> MenuImageUtil.decodeAndValidate(oversized, "image/png"));
        assertThrows(IllegalArgumentException.class,
                () -> MenuImageUtil.decodeAndValidate("bm90LWEtcG5n", "image/png"));
        assertThrows(IllegalArgumentException.class,
                () -> MenuImageUtil.decodeAndValidate("YWJj", "image/svg+xml"));
    }

    @Test
    void rejectsPathTraversalForStoredImageNames(@TempDir Path tempDir) {
        assertThrows(IllegalArgumentException.class,
                () -> MenuImageUtil.resolveImage(tempDir, "../secret.png"));
        assertThrows(IllegalArgumentException.class,
                () -> MenuImageUtil.resolveImage(tempDir, "C:\\secret.png"));
    }
}
