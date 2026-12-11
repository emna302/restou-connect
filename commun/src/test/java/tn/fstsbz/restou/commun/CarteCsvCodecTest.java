package tn.fstsbz.restou.commun;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import tn.fstsbz.restou.commun.config.AppConfig;
import tn.fstsbz.restou.commun.dto.CarteDTO;
import tn.fstsbz.restou.commun.persistence.CarteCsvCodec;

import java.io.IOException;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

class CarteCsvCodecTest {

    @Test
    void configComputesParametersForBinome1() {
        AppConfig cfg = AppConfig.builder().binomeN(1).build();
        assertEquals("V1", cfg.getVariant());
        assertEquals(2, cfg.getLmax());
        assertEquals(2000L, cfg.getSeuilAlerteMillimes());
        assertEquals(20010, cfg.getTcpPort());
        assertEquals(20011, cfg.getUdpPort());
        assertEquals(20012, cfg.getRmiPort());
        assertEquals(20013, cfg.getGrpcPort());
    }

    @Test
    void configMatchesOfficialG07Example() {
        AppConfig cfg = AppConfig.builder().binomeN(7).build();
        assertEquals("V1", cfg.getVariant());
        assertEquals(2, cfg.getLmax());
        assertEquals(4000L, cfg.getSeuilAlerteMillimes());
        assertEquals(200, cfg.getPrixTicketMillimes());
        assertEquals(20070, cfg.getTcpPort());
        assertEquals(20071, cfg.getUdpPort());
        assertEquals(20072, cfg.getRmiPort());
        assertEquals(20073, cfg.getGrpcPort());
    }

    @Test
    void saveAndReloadRoundTripPreservesCardsAndEscapesSemicolons(@TempDir Path tempDir) throws IOException {
        Path file = tempDir.resolve("cartes.csv");
        List<CarteDTO> input = List.of(
                new CarteDTO("C001", "Yosra;Elkamel", 2200L, 1, 1, "2026-12-04"),
                new CarteDTO("C002", "Emna Ben Bouali", 5000L, 0, 0, "2026-12-04")
        );

        CarteCsvCodec.saveAll(file, input);
        List<CarteDTO> loaded = CarteCsvCodec.loadAll(file);

        assertEquals(2, loaded.size());
        assertEquals("C001", loaded.get(0).getIdCarte());
        assertEquals("Yosra;Elkamel", loaded.get(0).getNomEtudiant());
        assertEquals(2200L, loaded.get(0).getSoldeMillimes());
        assertEquals(1, loaded.get(0).getTicketsAchetesJour());
        assertEquals(1, loaded.get(0).getTicketsDisponibles());
        assertEquals("Emna Ben Bouali", loaded.get(1).getNomEtudiant());
    }
}
