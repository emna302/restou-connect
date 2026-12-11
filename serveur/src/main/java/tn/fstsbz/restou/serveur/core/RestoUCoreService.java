package tn.fstsbz.restou.serveur.core;

import tn.fstsbz.restou.commun.config.AppConfig;
import tn.fstsbz.restou.commun.dto.CarteDTO;
import tn.fstsbz.restou.commun.dto.MenuDTO;
import tn.fstsbz.restou.commun.dto.VenteDTO;
import tn.fstsbz.restou.commun.dto.WeeklyMenuEntry;
import tn.fstsbz.restou.commun.exception.CarteIntrouvableException;
import tn.fstsbz.restou.commun.exception.MontantInvalideException;
import tn.fstsbz.restou.commun.exception.QuotaJournalierAtteintException;
import tn.fstsbz.restou.commun.exception.SoldeInsuffisantException;
import tn.fstsbz.restou.commun.persistence.CarteCsvCodec;
import tn.fstsbz.restou.commun.persistence.MenuCsvCodec;
import tn.fstsbz.restou.commun.persistence.VenteCsvCodec;
import tn.fstsbz.restou.commun.rmi.GestionnaireCallback;
import tn.fstsbz.restou.commun.util.LogUtil;
import tn.fstsbz.restou.commun.util.MontantUtil;

import java.io.IOException;
import java.nio.file.Path;
import java.rmi.RemoteException;
import java.time.LocalDate;
import java.time.DayOfWeek;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;
import java.util.regex.Pattern;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedDeque;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;

/**
 * Coeur metier central du serveur RestoU Connect.
 * Gere :
 * - l'etat thread-safe des cartes (verrou fin ReentrantLock par carte, exigence A3),
 * - la deduplication "au plus une fois" par requestId UUID (exigence A5),
 * - la persistance CSV explicite rechargee au demarrage (exigence A4),
 * - la diffusion des menus (gRPC) et les rappels RMI avec suppression des observateurs morts (A6).
 */
public class RestoUCoreService {

    private static final String TAG = "CORE";
    private static final int MAX_RECENT_EVENTS = 150;
    private static final Pattern MENU_IMAGE_FILE = Pattern.compile("[a-f0-9]{32}\\.(jpg|png|webp)");

    private final AppConfig config;
    private final ConcurrentHashMap<String, CarteState> cartes = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, CarteDTO> snapshots = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, AchatResult> achatCache = new ConcurrentHashMap<>();
    private final CopyOnWriteArrayList<VenteDTO> ventesDuJour = new CopyOnWriteArrayList<>();
    private final ConcurrentHashMap<String, Long> studentLastSeen = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<DayOfWeek, WeeklyMenuEntry> weeklyMenus = new ConcurrentHashMap<>();
    private final CopyOnWriteArrayList<GestionnaireCallback> alertSubscribers = new CopyOnWriteArrayList<>();
    private final CopyOnWriteArrayList<Consumer<MenuDTO>> menuSubscribers = new CopyOnWriteArrayList<>();
    private final ConcurrentLinkedDeque<ServerEvent> recentEvents = new ConcurrentLinkedDeque<>();
    private final CopyOnWriteArrayList<Consumer<ServerEvent>> eventSubscribers = new CopyOnWriteArrayList<>();
    private final AtomicReference<MenuDTO> menuDuJour = new AtomicReference<>();
    private final AtomicLong venteSeq = new AtomicLong(0);
    private final AtomicLong eventSeq = new AtomicLong(0);
    private final Object persistenceLock = new Object();
    private final Object weeklyMenuLock = new Object();
    private final Path weeklyMenusFile;
    private final Path menuImagesDirectory;

    public RestoUCoreService(AppConfig config) {
        this.config = config;
        Path dataDirectory = config.getCartesFile().toAbsolutePath().normalize().getParent();
        this.weeklyMenusFile = dataDirectory.resolve("restou-menus.csv");
        this.menuImagesDirectory = dataDirectory.resolve("menu-images");
        chargerCartesDepuisDisque();
        chargerMenusDepuisDisque();
    }

    public AppConfig getConfig() {
        return config;
    }

    /** Delai artificiel configurable sur les appels distants (A5 / A7). */
    public void simulerDelaiReseau() {
        long delayMs = config.getSimulatedDelayMs();
        if (delayMs <= 0) {
            return;
        }
        try {
            Thread.sleep(delayMs);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    /** Recharge les cartes persistees au demarrage du serveur (A4). */
    private void chargerCartesDepuisDisque() {
        try {
            List<CarteDTO> loaded = CarteCsvCodec.loadAll(config.getCartesFile());
            String aujourdhui = LocalDate.now().toString();
            for (CarteDTO dto : loaded) {
                CarteState state = CarteState.fromDTO(dto);
                state.resetSiNouveauJour(aujourdhui);
                cartes.put(state.getIdCarte(), state);
                snapshots.put(state.getIdCarte(), state.toDTO());
            }
            List<VenteDTO> loadedSales = VenteCsvCodec.loadAll(getVentesFile());
            String oldestSaleDate = LocalDate.now().minusDays(30).toString();
            for (VenteDTO vente : loadedSales) {
                if (vente.getHorodatage().compareTo(oldestSaleDate) >= 0) {
                    ventesDuJour.add(vente);
                    venteSeq.accumulateAndGet(extractSaleSequence(vente.getIdVente()), Math::max);
                }
            }
            LogUtil.info(TAG, String.format("Persistance (A4) : %d carte(s) chargee(s) depuis %s",
                    loaded.size(), config.getCartesFile()));
        } catch (IOException e) {
            LogUtil.warn(TAG, "Erreur lors du chargement des cartes : " + e.getMessage());
        }
    }

    /** Sauvegarde atomique des cartes sur disque au format CSV explicite (A4). */
    private void sauvegarderCartes() {
        synchronized (persistenceLock) {
            try {
                List<CarteDTO> ordered = new ArrayList<>(snapshots.values());
                ordered.sort(Comparator.comparing(CarteDTO::getIdCarte));
                CarteCsvCodec.saveAll(config.getCartesFile(), ordered);
            } catch (IOException e) {
                LogUtil.warn(TAG, "Erreur de sauvegarde CSV : " + e.getMessage());
            }
        }
    }

    private Path getVentesFile() {
        return config.getCartesFile().resolveSibling(config.getCartesFile().getFileName() + ".ventes.csv");
    }

    private void chargerMenusDepuisDisque() {
        try {
            for (WeeklyMenuEntry entry : MenuCsvCodec.loadAll(weeklyMenusFile)) {
                if (entry.imageFile().isEmpty() || MENU_IMAGE_FILE.matcher(entry.imageFile()).matches()) {
                    weeklyMenus.put(entry.day(), entry);
                } else {
                    LogUtil.warn(TAG, "Nom de fichier image de menu invalide ignore : " + entry.imageFile());
                }
            }
            LogUtil.info(TAG, String.format("Menu hebdomadaire : %d jour(s) charge(s) depuis %s",
                    weeklyMenus.size(), weeklyMenusFile));
        } catch (IOException | IllegalArgumentException e) {
            LogUtil.warn(TAG, "Erreur de chargement du menu hebdomadaire : " + e.getMessage());
        }
    }

    public Path getMenuImagesDirectory() {
        return menuImagesDirectory;
    }

    public List<WeeklyMenuEntry> getWeeklyMenuEntries() {
        return weeklyMenus.values().stream()
                .sorted(Comparator.comparingInt(entry -> entry.day().getValue()))
                .toList();
    }

    public WeeklyMenuEntry getWeeklyMenuEntry(DayOfWeek day) {
        MenuCsvCodec.requireMenuDay(day);
        return weeklyMenus.get(day);
    }

    public WeeklyMenuEntry saveWeeklyMenuEntry(DayOfWeek day, String title, String description) {
        MenuCsvCodec.requireMenuDay(day);
        String cleanTitle = title == null ? "" : title.trim();
        String cleanDescription = description == null ? "" : description.trim();
        if (cleanTitle.isEmpty()) {
            throw new IllegalArgumentException("Le titre du menu est obligatoire.");
        }
        if (cleanTitle.length() > 100) {
            throw new IllegalArgumentException("Le titre ne peut pas dépasser 100 caractères.");
        }
        if (cleanDescription.length() > 300) {
            throw new IllegalArgumentException("La description ne peut pas dépasser 300 caractères.");
        }
        WeeklyMenuEntry updated;
        synchronized (weeklyMenuLock) {
            WeeklyMenuEntry previous = weeklyMenus.get(day);
            updated = new WeeklyMenuEntry(day, cleanTitle, cleanDescription,
                    previous == null ? "" : previous.imageFile(), LogUtil.now());
            List<WeeklyMenuEntry> next = new ArrayList<>(weeklyMenus.values());
            next.removeIf(entry -> entry.day() == day);
            next.add(updated);
            persistWeeklyMenus(next);
            weeklyMenus.put(day, updated);
        }
        publishWeeklyMenuUpdate(day, "Menu du " + frenchDay(day) + " mis à jour");
        if (day == LocalDate.now().getDayOfWeek()) {
            publierMenu("", cleanTitle, cleanDescription);
        }
        return updated;
    }

    public WeeklyMenuEntry saveWeeklyMenuImage(DayOfWeek day, String imageFile) {
        MenuCsvCodec.requireMenuDay(day);
        if (imageFile == null || !MENU_IMAGE_FILE.matcher(imageFile).matches()) {
            throw new IllegalArgumentException("Nom de fichier image invalide.");
        }
        WeeklyMenuEntry updated;
        String oldImage;
        synchronized (weeklyMenuLock) {
            WeeklyMenuEntry previous = weeklyMenus.get(day);
            oldImage = previous == null ? "" : previous.imageFile();
            updated = new WeeklyMenuEntry(day,
                    previous == null ? "" : previous.title(),
                    previous == null ? "" : previous.description(),
                    imageFile, LogUtil.now());
            List<WeeklyMenuEntry> next = new ArrayList<>(weeklyMenus.values());
            next.removeIf(entry -> entry.day() == day);
            next.add(updated);
            persistWeeklyMenus(next);
            weeklyMenus.put(day, updated);
        }
        deleteUnusedMenuImage(oldImage);
        if (day == LocalDate.now().getDayOfWeek() && !updated.title().isBlank()) {
            publierMenu("", updated.title(), updated.description());
        }
        publishWeeklyMenuUpdate(day, "Photo du menu du " + frenchDay(day) + " mise à jour");
        return updated;
    }

    public void clearWeeklyMenuEntry(DayOfWeek day) {
        MenuCsvCodec.requireMenuDay(day);
        WeeklyMenuEntry removed;
        synchronized (weeklyMenuLock) {
            removed = weeklyMenus.get(day);
            if (removed != null) {
                List<WeeklyMenuEntry> next = new ArrayList<>(weeklyMenus.values());
                next.removeIf(entry -> entry.day() == day);
                persistWeeklyMenus(next);
                weeklyMenus.remove(day);
            }
        }
        if (removed != null) {
            deleteUnusedMenuImage(removed.imageFile());
            if (day == LocalDate.now().getDayOfWeek()) {
                publierMenu("", "", "");
            }
        }
        publishWeeklyMenuUpdate(day, "Menu du " + frenchDay(day) + " effacé");
    }

    private void deleteUnusedMenuImage(String imageFile) {
        if (imageFile == null || imageFile.isEmpty() || weeklyMenus.values().stream()
                .anyMatch(entry -> entry.imageFile().equals(imageFile))) {
            return;
        }
        try {
            java.nio.file.Files.deleteIfExists(menuImagesDirectory.resolve(imageFile));
        } catch (IOException e) {
            LogUtil.warn(TAG, "Impossible de supprimer l'image du menu : " + e.getMessage());
        }
    }

    private void persistWeeklyMenus(List<WeeklyMenuEntry> entries) {
        try {
            MenuCsvCodec.saveAll(weeklyMenusFile, entries);
        } catch (IOException e) {
            throw new IllegalStateException("Impossible d'enregistrer le menu hebdomadaire.", e);
        }
    }

    private void publishWeeklyMenuUpdate(DayOfWeek day, String message) {
        LogUtil.info(TAG, message);
        recordEvent("MENU_WEEK_UPDATED", "INFO", message);
    }

    private static String frenchDay(DayOfWeek day) {
        return switch (day) {
            case MONDAY -> "lundi";
            case TUESDAY -> "mardi";
            case WEDNESDAY -> "mercredi";
            case THURSDAY -> "jeudi";
            case FRIDAY -> "vendredi";
            case SATURDAY -> "samedi";
            case SUNDAY -> throw new IllegalArgumentException("Le menu est disponible du lundi au samedi.");
        };
    }

    private void sauvegarderVentes() {
        synchronized (persistenceLock) {
            try {
                String oldestSaleDate = LocalDate.now().minusDays(30).toString();
                List<VenteDTO> recentSales = ventesDuJour.stream()
                        .filter(vente -> vente.getHorodatage().compareTo(oldestSaleDate) >= 0)
                        .toList();
                VenteCsvCodec.saveAll(getVentesFile(), recentSales);
            } catch (IOException e) {
                LogUtil.warn(TAG, "Erreur de sauvegarde des ventes CSV : " + e.getMessage());
            }
        }
    }

    private static long extractSaleSequence(String idVente) {
        if (idVente == null || !idVente.startsWith("V-")) return 0;
        try {
            return Long.parseLong(idVente.substring(2));
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    public CarteDTO creerCarte(String idCarte, String nomEtudiant, double soldeInitialDt)
            throws MontantInvalideException {
        if (idCarte == null || idCarte.isBlank()) {
            throw new MontantInvalideException("Identifiant de carte obligatoire.");
        }
        if (nomEtudiant == null || nomEtudiant.isBlank()) {
            throw new MontantInvalideException("Nom de l'etudiant obligatoire.");
        }
        long soldeMillimes = MontantUtil.dtToMillimes(soldeInitialDt);
        if (soldeMillimes < 0) {
            throw new MontantInvalideException("Le solde initial ne peut pas etre negatif.");
        }

        String idClean = idCarte.trim();
        String nomClean = nomEtudiant.trim();
        String aujourdhui = LocalDate.now().toString();

        CarteState newState = new CarteState(idClean, nomClean, soldeMillimes, 0, 0, aujourdhui);
        CarteState existing = cartes.putIfAbsent(idClean, newState);
        if (existing != null) {
            throw new MontantInvalideException("La carte " + idClean + " existe deja.");
        }

        CarteDTO dto = newState.toDTO();
        snapshots.put(idClean, dto);
        sauvegarderCartes();
        LogUtil.info(TAG, "Carte creee : " + dto);
        recordEvent("RMI", "INFO", "Carte creee : " + dto.getIdCarte() + " (" + dto.getNomEtudiant() + ", "
                + MontantUtil.formatDt(dto.getSoldeMillimes()) + ")");
        notifierAlertes("CARTE_CREEE", "Carte " + dto.getIdCarte() + " créée pour " + dto.getNomEtudiant() + ".");
        return dto;
    }

    public CarteDTO rechargerCarte(String idCarte, double montantDt)
            throws CarteIntrouvableException, MontantInvalideException {
        if (idCarte == null || idCarte.isBlank()) {
            throw new MontantInvalideException("Identifiant de carte obligatoire.");
        }
        long montantMillimes = MontantUtil.dtToMillimes(montantDt);
        if (montantMillimes <= 0) {
            throw new MontantInvalideException("Le montant de recharge doit etre strictement positif.");
        }

        String idClean = idCarte.trim();
        CarteState state = cartes.get(idClean);
        if (state == null) {
            throw new CarteIntrouvableException(idClean);
        }

        CarteDTO dto;
        state.lock().lock();
        try {
            state.resetSiNouveauJour(LocalDate.now().toString());
            state.crediter(montantMillimes);
            dto = state.toDTO();
            snapshots.put(idClean, dto);
        } finally {
            state.lock().unlock();
        }
        sauvegarderCartes();
        LogUtil.info(TAG, String.format("Recharge +%s sur %s -> nouveau solde %s",
                MontantUtil.formatDt(montantMillimes), idClean, MontantUtil.formatDt(dto.getSoldeMillimes())));
        recordEvent("RMI", "INFO", String.format("Recharge +%s sur %s -> %s",
                MontantUtil.formatDt(montantMillimes), idClean, MontantUtil.formatDt(dto.getSoldeMillimes())));
        return dto;
    }

    public CarteDTO consulterSolde(String idCarte) throws CarteIntrouvableException {
        if (idCarte == null || idCarte.isBlank()) {
            throw new IllegalArgumentException("Identifiant de carte obligatoire.");
        }
        String idClean = idCarte.trim();
        CarteState state = cartes.get(idClean);
        if (state == null) {
            throw new CarteIntrouvableException(idClean);
        }

        state.lock().lock();
        try {
            state.resetSiNouveauJour(LocalDate.now().toString());
            CarteDTO dto = state.toDTO();
            snapshots.put(idClean, dto);
            studentLastSeen.put(idClean, System.currentTimeMillis());
            return dto;
        } finally {
            state.lock().unlock();
        }
    }

    /**
     * Achat d'un ticket (0.200 DT) protege contre la concurrence (A3)
     * et contre les rejeux reseau via requestId UUID (A5 - at-most-once).
     */
    public AchatResult acheterTicket(String idCarte, String requestId)
            throws CarteIntrouvableException, QuotaJournalierAtteintException, SoldeInsuffisantException {
        if (idCarte == null || idCarte.isBlank()) {
            throw new IllegalArgumentException("Identifiant de carte obligatoire.");
        }
        if (requestId == null || requestId.isBlank()) {
            throw new IllegalArgumentException("requestId (UUID) obligatoire.");
        }
        // Validation stricte du format UUID
        UUID parsedUuid = UUID.fromString(requestId.trim());
        String reqKey = parsedUuid.toString();
        String idClean = idCarte.trim();

        CarteState state = cartes.get(idClean);
        if (state == null) {
            throw new CarteIntrouvableException(idClean);
        }

        // Verification rapide avant verrouillage si la requete a deja ete traitee
        AchatResult fastCached = achatCache.get(reqKey);
        if (fastCached != null) {
            if (!fastCached.idCarte().equals(idClean)) {
                throw new IllegalArgumentException("Ce requestId est deja associe a une autre carte.");
            }
            LogUtil.info(TAG, String.format("Rejeu filtre (A5) pour req=%s carte=%s -> reponse memorisee renvoyee",
                    reqKey, idClean));
            recordEvent("GRPC-A5", "INFO", String.format("Rejeu filtre (at-most-once) req=%s carte=%s", reqKey, idClean));
            return fastCached.asReplay();
        }

        AchatResult freshResult;
        boolean alerteSolde = false;
        long soldeApres;

        state.lock().lock();
        try {
            // Double verification sous verrou pour contrer deux appels concurrents avec le meme requestId
            AchatResult lockedCached = achatCache.get(reqKey);
            if (lockedCached != null) {
                if (!lockedCached.idCarte().equals(idClean)) {
                    throw new IllegalArgumentException("Ce requestId est deja associe a une autre carte.");
                }
                LogUtil.info(TAG, String.format("Rejeu concurrent filtre (A5) pour req=%s carte=%s",
                        reqKey, idClean));
                return lockedCached.asReplay();
            }

            String aujourdhui = LocalDate.now().toString();
            state.resetSiNouveauJour(aujourdhui);

            if (state.getTicketsAchetesJour() >= config.getLmax()) {
                throw new QuotaJournalierAtteintException(idClean, state.getTicketsAchetesJour(), config.getLmax());
            }
            if (state.getSoldeMillimes() < config.getPrixTicketMillimes()) {
                throw new SoldeInsuffisantException(idClean, state.getSoldeMillimes(), config.getPrixTicketMillimes());
            }

            state.debiterPourTicket(config.getPrixTicketMillimes());
            soldeApres = state.getSoldeMillimes();
            alerteSolde = soldeApres < config.getSeuilAlerteMillimes();

            String idVente = String.format("V-%05d", venteSeq.incrementAndGet());
            String horodatage = LogUtil.now();

            VenteDTO vente = new VenteDTO(
                    idVente, idClean, reqKey, config.getPrixTicketMillimes(), soldeApres, horodatage);
            ventesDuJour.add(vente);

            freshResult = new AchatResult(
                    idClean,
                    reqKey,
                    idVente,
                    soldeApres,
                    state.getTicketsAchetesJour(),
                    state.getTicketsDisponibles(),
                    config.getLmax(),
                    alerteSolde,
                    false,
                    String.format("Ticket %s achete (-%s). Solde restant : %s",
                            idVente, MontantUtil.formatDt(config.getPrixTicketMillimes()),
                            MontantUtil.formatDt(soldeApres))
            );
            achatCache.put(reqKey, freshResult);
            snapshots.put(idClean, state.toDTO());
            studentLastSeen.put(idClean, System.currentTimeMillis());
        } finally {
            state.lock().unlock();
        }

        sauvegarderCartes();
        sauvegarderVentes();
        LogUtil.info(TAG, String.format("Achat valide %s | carte=%s | req=%s | solde=%s | tickets=%d/%d",
                freshResult.idVente(), idClean, reqKey, MontantUtil.formatDt(soldeApres),
                freshResult.ticketsAchetesJour(), config.getLmax()));
        recordEvent("GRPC", "INFO", String.format("Ticket %s achete (%s) -> solde %s (%d/%d)",
                freshResult.idVente(), idClean, MontantUtil.formatDt(soldeApres),
                freshResult.ticketsAchetesJour(), config.getLmax()));

        if (alerteSolde) {
            String msg = String.format("Carte %s sous le seuil S=%s (solde actuel : %s)",
                    idClean, MontantUtil.formatDt(config.getSeuilAlerteMillimes()), MontantUtil.formatDt(soldeApres));
            LogUtil.warn(TAG, "SOLDE_FAIBLE -> " + msg);
            notifierAlertes("SOLDE_FAIBLE", msg);
        }

        return freshResult;
    }

    /** Valide le passage d'une carte au tourniquet (TCP A1). */
    public PassageResult validerPassage(String idCarte) {
        if (idCarte == null || idCarte.isBlank()) {
            return new PassageResult(false, "", 0, "CARTE_INVALIDE");
        }
        String idClean = idCarte.trim();
        CarteState state = cartes.get(idClean);
        if (state == null) {
            recordEvent("TCP", "WARN", "PASSAGE " + idClean + " -> ERR CARTE_INCONNUE");
            return new PassageResult(false, idClean, 0, "CARTE_INCONNUE");
        }

        PassageResult result;
        state.lock().lock();
        try {
            state.resetSiNouveauJour(LocalDate.now().toString());
            if (!state.consommerTicketPassage()) {
                recordEvent("TCP", "WARN", "PASSAGE " + idClean + " -> ERR AUCUN_TICKET_DISPONIBLE");
                return new PassageResult(false, idClean, 0, "AUCUN_TICKET_DISPONIBLE");
            }
            snapshots.put(idClean, state.toDTO());
            result = new PassageResult(true, idClean, state.getTicketsDisponibles(), null);
        } finally {
            state.lock().unlock();
        }

        sauvegarderCartes();
        LogUtil.info(TAG, String.format("Passage autorise pour %s (tickets restants=%d)",
                idClean, result.ticketsRestants()));
        recordEvent("TCP", "INFO", String.format("PASSAGE %s -> OK (restants=%d)",
                idClean, result.ticketsRestants()));
        return result;
    }

    public MenuDTO publierMenu(String entree, String platPrincipal, String dessert) {
        MenuDTO menu = new MenuDTO(
                LocalDate.now().toString(),
                entree == null ? "" : entree.trim(),
                platPrincipal == null ? "" : platPrincipal.trim(),
                dessert == null ? "" : dessert.trim(),
                LogUtil.now()
        );
        menuDuJour.set(menu);
        LogUtil.info(TAG, "Menu publie : " + menu);
        recordEvent("MENU", "INFO", String.format("Menu publie : %s / %s / %s",
                menu.getEntree(), menu.getPlatPrincipal(), menu.getDessert()));
        String notification = menu.getEntree().isBlank() && menu.getPlatPrincipal().isBlank()
                && menu.getDessert().isBlank()
                ? "Menu du jour effacé."
                : "Menu du jour publié.";
        notifierAlertes("MENU_PUBLIE", notification);

        for (Consumer<MenuDTO> subscriber : menuSubscribers) {
            try {
                subscriber.accept(menu);
            } catch (Exception e) {
                menuSubscribers.remove(subscriber);
            }
        }
        return menu;
    }

    public MenuDTO getMenuDuJour() {
        return menuDuJour.get();
    }

    public void abonnerMenus(Consumer<MenuDTO> subscriber) {
        menuSubscribers.add(subscriber);
    }

    public void desabonnerMenus(Consumer<MenuDTO> subscriber) {
        menuSubscribers.remove(subscriber);
    }

    public List<VenteDTO> consulterVentesDuJour() {
        String aujourdhui = LocalDate.now().toString();
        List<VenteDTO> result = new ArrayList<>();
        for (VenteDTO v : ventesDuJour) {
            if (v.getHorodatage().startsWith(aujourdhui)) {
                result.add(v);
            }
        }
        return result;
    }

    public List<VenteDTO> consulterVentesDepuis(LocalDate dateDebut) {
        List<VenteDTO> result = new ArrayList<>();
        String debut = dateDebut.toString();
        for (VenteDTO vente : ventesDuJour) {
            if (vente.getHorodatage().compareTo(debut) >= 0) {
                result.add(vente);
            }
        }
        result.sort(Comparator.comparing(VenteDTO::getHorodatage));
        return result;
    }

    public int getActiveStudentCount() {
        long threshold = System.currentTimeMillis() - TimeUnit.MINUTES.toMillis(5);
        studentLastSeen.entrySet().removeIf(entry -> entry.getValue() < threshold);
        return studentLastSeen.size();
    }

    public List<CarteDTO> listerCartes() {
        List<CarteDTO> list = new ArrayList<>(snapshots.values());
        list.sort(Comparator.comparing(CarteDTO::getIdCarte));
        return list;
    }

    public void sabonnerAlertes(GestionnaireCallback callback) {
        if (callback != null && !alertSubscribers.contains(callback)) {
            alertSubscribers.add(callback);
            LogUtil.info(TAG, "Nouvel observateur RMI abonne aux alertes (total=" + alertSubscribers.size() + ")");
        }
    }

    public void seDesabonnerAlertes(GestionnaireCallback callback) {
        if (callback != null && alertSubscribers.remove(callback)) {
            LogUtil.info(TAG, "Observateur RMI desabonne (total=" + alertSubscribers.size() + ")");
        }
    }

    /**
     * Notifie tous les gestionnaires abonnes et retire automatiquement
     * tout observateur mort ou injoignable (exigence A6).
     */
    public void notifierAlertes(String typeAlerte, String message) {
        String horodatage = LogUtil.now();
        String level = ("SOLDE_FAIBLE".equals(typeAlerte) || "TOURNIQUET_HORS_LIGNE".equals(typeAlerte)) ? "WARN" : "INFO";
        recordEvent(typeAlerte, level, message);
        for (GestionnaireCallback cb : alertSubscribers) {
            try {
                cb.onAlerte(typeAlerte, message, horodatage);
            } catch (RemoteException e) {
                alertSubscribers.remove(cb);
                LogUtil.warn(TAG, "Observateur RMI mort detecte et retire automatiquement (A6) : " + e.getMessage());
                recordEvent("RMI-A6", "WARN", "Observateur RMI mort retire automatiquement");
            }
        }
    }

    /** Enregistre un evenement horodate et le pousse vers les abonnes SSE du tableau de bord. */
    public void recordEvent(String category, String level, String message) {
        ServerEvent event = new ServerEvent(eventSeq.incrementAndGet(), LogUtil.now(), category, level, message);
        recentEvents.addLast(event);
        while (recentEvents.size() > MAX_RECENT_EVENTS) {
            recentEvents.pollFirst();
        }
        for (Consumer<ServerEvent> sub : eventSubscribers) {
            try {
                sub.accept(event);
            } catch (Exception e) {
                eventSubscribers.remove(sub);
            }
        }
    }

    public List<ServerEvent> getRecentEvents() {
        return new ArrayList<>(recentEvents);
    }

    public void subscribeEvents(Consumer<ServerEvent> subscriber) {
        if (subscriber != null) {
            eventSubscribers.add(subscriber);
        }
    }

    public void unsubscribeEvents(Consumer<ServerEvent> subscriber) {
        if (subscriber != null) {
            eventSubscribers.remove(subscriber);
        }
    }
}
