package tn.fstsbz.restou.serveur.load;

import io.grpc.ManagedChannel;
import io.grpc.ManagedChannelBuilder;
import io.grpc.Status;
import io.grpc.StatusRuntimeException;
import tn.fstsbz.restou.commun.dto.CarteDTO;
import tn.fstsbz.restou.commun.util.MontantUtil;
import tn.fstsbz.restou.grpc.AcheterTicketRequest;
import tn.fstsbz.restou.grpc.AcheterTicketResponse;
import tn.fstsbz.restou.grpc.EtudiantServiceGrpc;
import tn.fstsbz.restou.serveur.core.RestoUCoreService;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.IntConsumer;

/**
 * Defi D4 : Test de charge de 500 clients concurrents sur threads virtuels Java 21.
 * Execute 500 appels gRPC AcheterTicket en parallele (incluant des doublons requestId
 * pour verifier A5 et des depassements de quota Lmax pour verifier A3),
 * puis mesure le debit, les latences (moyenne, p95) et la coherence comptable.
 */
public final class LoadTestRunner {

    public record LoadTestResult(
            int totalRequests,
            int cardsUsed,
            int lmax,
            int succeeded,
            int rejected,
            int deduplicatedReplays,
            int errors,
            long durationMs,
            double throughputReqPerSec,
            double avgLatencyMs,
            double p95LatencyMs,
            boolean consistencyOk,
            String consistencyDetails
    ) {
    }

    private LoadTestRunner() {
    }

    public static LoadTestResult run500Clients(RestoUCoreService core, int grpcPort) throws Exception {
        return run500Clients(core, grpcPort, progress -> { });
    }

    public static LoadTestResult run500Clients(RestoUCoreService core, int grpcPort,
                                               IntConsumer progress) throws Exception {
        final int totalRequests = 500;
        final int cardCount = 100;
        final int lmax = core.getConfig().getLmax();
        final double initialBalanceDt = 5.000;
        final long initialMillimes = MontantUtil.dtToMillimes(initialBalanceDt);

        String runPrefix = "LOAD-" + (System.currentTimeMillis() % 100000) + "-";
        List<String> cardIds = new ArrayList<>(cardCount);
        for (int i = 0; i < cardCount; i++) {
            String id = String.format("%s%03d", runPrefix, i + 1);
            core.creerCarte(id, "LoadUser-" + (i + 1), initialBalanceDt);
            cardIds.add(id);
        }

        // Pre-generer 400 UUID uniques + 100 UUID dupliques (500 requetes au total)
        // Avec 100 cartes et Lmax=2 -> au plus 200 achats valides, ~200 rejets quota, ~100 rejeux A5.
        List<String> reqCardIds = new ArrayList<>(totalRequests);
        List<String> reqUuids = new ArrayList<>(totalRequests);
        for (int i = 0; i < 400; i++) {
            reqCardIds.add(cardIds.get(i % cardCount));
            reqUuids.add(UUID.randomUUID().toString());
        }
        for (int i = 0; i < 100; i++) {
            reqCardIds.add(reqCardIds.get(i));
            reqUuids.add(reqUuids.get(i));
        }

        ManagedChannel channel = ManagedChannelBuilder
                .forAddress("localhost", grpcPort)
                .usePlaintext()
                .build();
        EtudiantServiceGrpc.EtudiantServiceBlockingStub stub = EtudiantServiceGrpc.newBlockingStub(channel);

        long[] latenciesNs = new long[totalRequests];
        AtomicInteger succeeded = new AtomicInteger();
        AtomicInteger rejected = new AtomicInteger();
        AtomicInteger replays = new AtomicInteger();
        AtomicInteger errors = new AtomicInteger();
        AtomicInteger completed = new AtomicInteger();
        AtomicLong totalLatencyNs = new AtomicLong();

        CountDownLatch startGate = new CountDownLatch(1);
        long startNs = System.nanoTime();

        try (ExecutorService pool = Executors.newVirtualThreadPerTaskExecutor()) {
            List<Future<?>> futures = new ArrayList<>(totalRequests);
            for (int i = 0; i < totalRequests; i++) {
                final int idx = i;
                futures.add(pool.submit(() -> {
                    startGate.await();
                    long t0 = System.nanoTime();
                    try {
                        AcheterTicketResponse resp = stub
                                .withDeadlineAfter(15, TimeUnit.SECONDS)
                                .acheterTicket(AcheterTicketRequest.newBuilder()
                                        .setIdCarte(reqCardIds.get(idx))
                                        .setRequestId(reqUuids.get(idx))
                                        .build());
                        if (resp.getDejaTraite()) {
                            replays.incrementAndGet();
                        } else {
                            succeeded.incrementAndGet();
                        }
                    } catch (StatusRuntimeException e) {
                        if (e.getStatus().getCode() == Status.Code.FAILED_PRECONDITION) {
                            rejected.incrementAndGet();
                        } else {
                            errors.incrementAndGet();
                        }
                    } finally {
                        long dt = System.nanoTime() - t0;
                        latenciesNs[idx] = dt;
                        totalLatencyNs.addAndGet(dt);
                        progress.accept(completed.incrementAndGet());
                    }
                    return null;
                }));
            }
            startGate.countDown();
            for (Future<?> f : futures) {
                f.get();
            }
        } finally {
            channel.shutdownNow();
            channel.awaitTermination(2, TimeUnit.SECONDS);
        }

        long durationMs = Math.max(1L, (System.nanoTime() - startNs) / 1_000_000L);
        double throughput = (totalRequests * 1000.0) / durationMs;
        double avgLatencyMs = (totalLatencyNs.get() / (double) totalRequests) / 1_000_000.0;

        Arrays.sort(latenciesNs);
        int p95Index = Math.min(totalRequests - 1, (int) Math.ceil(totalRequests * 0.95) - 1);
        double p95LatencyMs = latenciesNs[p95Index] / 1_000_000.0;

        // Verification de coherence comptable sur les 100 cartes
        long totalDebitedMillimes = 0L;
        int maxTicketsObserved = 0;
        boolean negativeFound = false;
        for (String id : cardIds) {
            CarteDTO c = core.consulterSolde(id);
            totalDebitedMillimes += (initialMillimes - c.getSoldeMillimes());
            if (c.getTicketsAchetesJour() > maxTicketsObserved) {
                maxTicketsObserved = c.getTicketsAchetesJour();
            }
            if (c.getSoldeMillimes() < 0) {
                negativeFound = true;
            }
        }

        long expectedDebitedMillimes = succeeded.get() * core.getConfig().getPrixTicketMillimes();
        boolean consistencyOk = (errors.get() == 0)
                && !negativeFound
                && maxTicketsObserved <= lmax
                && totalDebitedMillimes == expectedDebitedMillimes;

        String details = String.format(
                "Debite=%s (attendu=%s), maxTickets/carte=%d (Lmax=%d), soldesNegatifs=%s",
                MontantUtil.formatDt(totalDebitedMillimes),
                MontantUtil.formatDt(expectedDebitedMillimes),
                maxTicketsObserved, lmax, negativeFound);

        core.recordEvent("LOADTEST-D4", consistencyOk ? "INFO" : "WARN",
                String.format("D4 500 clients : %d OK, %d rejetes, %d rejeux A5, %.1f req/s (%s)",
                        succeeded.get(), rejected.get(), replays.get(), throughput,
                        consistencyOk ? "COHERENT" : "INCOHERENT"));

        return new LoadTestResult(
                totalRequests,
                cardCount,
                lmax,
                succeeded.get(),
                rejected.get(),
                replays.get(),
                errors.get(),
                durationMs,
                throughput,
                avgLatencyMs,
                p95LatencyMs,
                consistencyOk,
                details
        );
    }
}
