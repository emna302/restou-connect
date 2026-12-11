package tn.fstsbz.restou.serveur;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import tn.fstsbz.restou.commun.config.AppConfig;
import tn.fstsbz.restou.commun.dto.CarteDTO;
import tn.fstsbz.restou.commun.dto.MenuDTO;
import tn.fstsbz.restou.commun.exception.QuotaJournalierAtteintException;
import tn.fstsbz.restou.commun.exception.SoldeInsuffisantException;
import tn.fstsbz.restou.commun.rmi.GestionnaireCallback;
import tn.fstsbz.restou.serveur.core.AchatResult;
import tn.fstsbz.restou.serveur.core.PassageResult;
import tn.fstsbz.restou.serveur.core.RestoUCoreService;

import java.nio.file.Path;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.rmi.RemoteException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

class RestoUCoreServiceTest {

    private AppConfig testConfig(Path tempDir) {
        return AppConfig.builder()
                .binomeN(1) // V1, Lmax=2, S=2.000 DT
                .simulatedDelayMs(0)
                .cartesFile(tempDir.resolve("cartes.csv").toString())
                .build();
    }

    @Test
    void concurrentPurchasesNeverExceedLmaxOrDoubleDebit(@TempDir Path tempDir) throws Exception {
        RestoUCoreService core = new RestoUCoreService(testConfig(tempDir));
        core.creerCarte("C001", "Yosra", 5.000);

        int threads = 6;
        CountDownLatch startGate = new CountDownLatch(1);
        AtomicInteger successes = new AtomicInteger();
        AtomicInteger quotaRejections = new AtomicInteger();

        try (ExecutorService pool = Executors.newVirtualThreadPerTaskExecutor()) {
            List<Future<?>> futures = new ArrayList<>();
            for (int i = 0; i < threads; i++) {
                futures.add(pool.submit(() -> {
                    startGate.await();
                    try {
                        core.acheterTicket("C001", UUID.randomUUID().toString());
                        successes.incrementAndGet();
                    } catch (QuotaJournalierAtteintException e) {
                        quotaRejections.incrementAndGet();
                    }
                    return null;
                }));
            }
            startGate.countDown();
            for (Future<?> f : futures) {
                f.get();
            }
        }

        assertEquals(2, successes.get(), "Exactement Lmax=2 achats doivent reussir");
        assertEquals(4, quotaRejections.get());
        CarteDTO after = core.consulterSolde("C001");
        assertEquals(4600L, after.getSoldeMillimes());
        assertEquals(2, after.getTicketsAchetesJour());
    }

    @Test
    void concurrentPurchasesNeverOverdrawBalance(@TempDir Path tempDir) throws Exception {
        RestoUCoreService core = new RestoUCoreService(testConfig(tempDir));
        core.creerCarte("C002", "Emna Ben Bouali", 0.200);

        int threads = 5;
        CountDownLatch startGate = new CountDownLatch(1);
        AtomicInteger successes = new AtomicInteger();
        AtomicInteger balanceRejections = new AtomicInteger();

        try (ExecutorService pool = Executors.newVirtualThreadPerTaskExecutor()) {
            List<Future<?>> futures = new ArrayList<>();
            for (int i = 0; i < threads; i++) {
                futures.add(pool.submit(() -> {
                    startGate.await();
                    try {
                        core.acheterTicket("C002", UUID.randomUUID().toString());
                        successes.incrementAndGet();
                    } catch (SoldeInsuffisantException e) {
                        balanceRejections.incrementAndGet();
                    }
                    return null;
                }));
            }
            startGate.countDown();
            for (Future<?> f : futures) {
                f.get();
            }
        }

        assertEquals(1, successes.get());
        assertEquals(4, balanceRejections.get());
        assertEquals(0L, core.consulterSolde("C002").getSoldeMillimes());
    }

    @Test
    void weeklyMenuPersistsAndPublishesTodaysEntryToSubscribers(@TempDir Path tempDir) {
        AppConfig config = testConfig(tempDir);
        RestoUCoreService core = new RestoUCoreService(config);
        DayOfWeek today = LocalDate.now().getDayOfWeek();
        assumeTrue(today != DayOfWeek.SUNDAY, "Les menus hebdomadaires ne couvrent pas le dimanche.");
        List<MenuDTO> delivered = new ArrayList<>();
        core.abonnerMenus(delivered::add);

        core.saveWeeklyMenuEntry(today, "Pâtes au fromage", "Salade, yaourt, pain");
        RestoUCoreService restartedCore = new RestoUCoreService(config);

        assertEquals("Pâtes au fromage", restartedCore.getWeeklyMenuEntry(today).title());
        assertEquals("Pâtes au fromage", delivered.get(0).getPlatPrincipal());
        assertEquals("Salade, yaourt, pain", delivered.get(0).getDessert());
        assertEquals(1, delivered.size());

        core.clearWeeklyMenuEntry(today);
        assertNull(core.getWeeklyMenuEntry(today));
        assertEquals(2, delivered.size());
        assertEquals("", delivered.get(1).getPlatPrincipal());
    }

    @Test
    void atMostOnceDeduplicatesSameRequestIdAndRestoresFromDisk(@TempDir Path tempDir) throws Exception {
        AppConfig cfg = testConfig(tempDir);
        RestoUCoreService core = new RestoUCoreService(cfg);
        core.creerCarte("C003", "Etudiant", 2.200);

        String reqId = UUID.randomUUID().toString();
        AchatResult first = core.acheterTicket("C003", reqId);
        AchatResult replay = core.acheterTicket("C003", reqId);

        assertFalse(first.dejaTraite());
        assertTrue(replay.dejaTraite());
        assertEquals(first.idVente(), replay.idVente());
        assertEquals(2000L, replay.soldeApresMillimes());

        // Passage au tourniquet consomme 1 ticket disponible mais garde ticketsAchetesJour=1
        PassageResult ok = core.validerPassage("C003");
        assertTrue(ok.autorise());
        assertEquals(0, ok.ticketsRestants());

        PassageResult denied = core.validerPassage("C003");
        assertFalse(denied.autorise());
        assertEquals("AUCUN_TICKET_DISPONIBLE", denied.motifErreur());

        // Rechargement depuis le disque (A4)
        RestoUCoreService reloaded = new RestoUCoreService(cfg);
        CarteDTO persisted = reloaded.consulterSolde("C003");
        assertEquals(2000L, persisted.getSoldeMillimes());
        assertEquals(1, persisted.getTicketsAchetesJour());
        assertEquals(0, persisted.getTicketsDisponibles());
        assertEquals(1, reloaded.consulterVentesDepuis(java.time.LocalDate.now()).size());
    }

    @Test
    void deadRmiObserverIsRemovedOnLowBalanceAlert(@TempDir Path tempDir) throws Exception {
        RestoUCoreService core = new RestoUCoreService(testConfig(tempDir));
        core.creerCarte("C004", "Alerte", 2.100); // Apres 1 ticket: 1.900 DT < S (2.000 DT)

        List<String> receivedAlerts = Collections.synchronizedList(new ArrayList<>());
        AtomicInteger deadCallCount = new AtomicInteger();

        GestionnaireCallback deadObserver = (type, msg, ts) -> {
            deadCallCount.incrementAndGet();
            throw new RemoteException("Client RMI deconnecte");
        };
        GestionnaireCallback healthyObserver = (type, msg, ts) -> receivedAlerts.add(type + ":" + msg);

        core.sabonnerAlertes(deadObserver);
        core.sabonnerAlertes(healthyObserver);

        core.acheterTicket("C004", UUID.randomUUID().toString());
        core.notifierAlertes("INFO", "Deuxieme alerte");

        assertEquals(1, deadCallCount.get(), "L'observateur mort doit etre retire apres le 1er echec");
        assertEquals(2, receivedAlerts.size());
        assertTrue(receivedAlerts.get(0).startsWith("SOLDE_FAIBLE:"));
    }
}
