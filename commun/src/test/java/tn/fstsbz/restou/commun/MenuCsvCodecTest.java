package tn.fstsbz.restou.commun;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import tn.fstsbz.restou.commun.dto.WeeklyMenuEntry;
import tn.fstsbz.restou.commun.persistence.MenuCsvCodec;

import java.nio.file.Path;
import java.time.DayOfWeek;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class MenuCsvCodecTest {

    @Test
    void roundTripsEscapedMenuFields(@TempDir Path tempDir) throws Exception {
        Path file = tempDir.resolve("restou-menus.csv");
        WeeklyMenuEntry entry = new WeeklyMenuEntry(
                DayOfWeek.MONDAY, "Pâtes; fromage", "Salade\\pain", "a1b2.jpg", "2026-12-10 12:00");

        MenuCsvCodec.saveAll(file, List.of(entry));

        assertEquals(List.of(entry), MenuCsvCodec.loadAll(file));
    }

    @Test
    void rejectsUnknownAndSundayMenuDays() {
        assertThrows(IllegalArgumentException.class,
                () -> MenuCsvCodec.decode("FUNDAY;Plat;Description;photo.jpg;2026-12-10"));
        assertThrows(IllegalArgumentException.class,
                () -> MenuCsvCodec.decode("SUNDAY;Plat;Description;photo.jpg;2026-12-10"));
    }
}
