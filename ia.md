# Journal d'utilisation de l'IA (`ia.md`)

**Projet :** RestoU Connect — Applications Réparties (FST Sidi Bouzid, 2026–2027)  
**Binôme :** Yosra Elkamel & Emna Ben Bouali  
**Variante :** V1 (`n = 1` par défaut, `Lmax = 2`, `S = 2.000 DT`, ports `20010`–`20013`)

---

## 1. Outils d'IA utilisés et rôle dans le projet

- **Assistant de développement IA (Antigravity / Gemini)** utilisé pour :
  - Structurer le projet Maven multi-module (`commun`, `serveur`, `etudiant`, `gestionnaire`, `tourniquet`).
  - Rédiger le contrat `.proto` (`EtudiantService`) et les interfaces Java RMI (`RestoUGestionService`, `GestionnaireCallback`).
  - Implémenter les mécanismes de sûreté répartie : verrouillage fin `ReentrantLock` par carte (`A3`), persistance CSV atomique (`A4`), cache de déduplication *at-most-once* par `requestId` UUID (`A5`), gestion non bloquante UDP (`setSoTimeout`, `A2`) et retrait automatique des observateurs RMI morts (`A6`).
  - Écrire la suite de tests unitaires et d'intégration JUnit 5 validant les exigences A1–A8.

---

## 2. Cartographie détaillée des modules (pour explication en soutenance)

### Module `commun`
- `AppConfig` (`config/AppConfig.java`) : charge `config.properties` (avec surcharge `-Drestou.*` ou `RESTOU_*`) et calcule `Lmax`, `S`, `V1/V2` et les ports `P..P+3` à partir de `n`.
- `MontantUtil` (`util/MontantUtil.java`) : convertit les dinars (DT) en millimes entiers (`long`) pour éviter les imprécisions flottantes lors des débits de `0.200 DT`.
- `LogUtil` (`util/LogUtil.java`) : formate les journaux horodatés `[yyyy-MM-dd HH:mm:ss.SSS] [COMPOSANT]`.
- `CarteDTO`, `MenuDTO`, `VenteDTO` (`dto/`) : objets `Serializable` échangés par RMI.
- `CarteIntrouvableException`, `SoldeInsuffisantException`, `QuotaJournalierAtteintException`, `MontantInvalideException` (`exception/`) : exceptions métier propagées côté RMI et traduites en codes gRPC côté serveur.
- `CarteCsvCodec` et `MenuCsvCodec` (`persistence/`) : encode/décode les cartes et menus hebdomadaires en CSV UTF-8 (`;`) avec écriture via fichier `.tmp` et remplacement atomique; `WeeklyMenuEntry` modélise le menu du lundi au samedi.
- `RestoUGestionService` & `GestionnaireCallback` (`rmi/`) : contrat RMI d'administration et interface de rappel asynchrone.
- `restou.proto` (`src/main/proto/restou.proto`) : définition Protobuf3 du service gRPC `EtudiantService` (2 unaires + 1 flux serveur).

### Module `serveur`
- `CarteState` (`core/CarteState.java`) : encapsule l'état d'une carte et son `ReentrantLock` dédié (`A3`), ainsi que la remise à zéro journalière automatique.
- `RestoUCoreService` (`core/RestoUCoreService.java`) : orchestre toutes les opérations métier, maintient `achatCache` pour l'idempotence `at-most-once` (`A5`), gère les abonnés gRPC/RMI et supprime tout `GestionnaireCallback` levant `RemoteException` (`A6`).
- `TcpTourniquetServer` (`tcp/TcpTourniquetServer.java`) : serveur TCP sur threads virtuels Java 21 traitant les commandes ligne UTF-8 `PASSAGE <carte>` (`A1`).
- `UdpHeartbeatServer` (`udp/UdpHeartbeatServer.java`) : écoute UDP avec `setSoTimeout` pour détecter les tourniquets silencieux depuis plus de 6 s sans bloquer (`A2`).
- `RmiGestionServiceImpl` (`rmi/RmiGestionServiceImpl.java`) : publie `RestoUGestion` dans le registre RMI (`20012`).
- `GrpcEtudiantServiceImpl` (`grpc/GrpcEtudiantServiceImpl.java`) : serveur Netty gRPC (`20013`) traduisant les erreurs métier vers `INVALID_ARGUMENT`, `NOT_FOUND` et `FAILED_PRECONDITION`, et gérant l'annulation des flux `SuivreMenus` (`A7`).
- `WebDashboardServer` (`web/WebDashboardServer.java`) & `JsonUtil` : serveur HTTP embarqué (`com.sun.net.httpserver`, port `8080`, SSE `/api/events`) pilotant les vrais services gRPC, RMI et TCP avec une interface web responsive (`resources/web/`).
- Le tableau de bord inclut un menu hebdomadaire du lundi au samedi, avec persistance CSV, images locales validées et actualisation SSE; le menu du jour continue d'alimenter `SuivreMenus`.
- `LoadTestRunner` (`load/LoadTestRunner.java`) : exécute le test de charge de 500 clients concurrents sur threads virtuels (`D4`) avec mesure de débit, latence moyenne/p95 et contrôle de cohérence comptable.
- Le tableau de bord comprend sept espaces, des métriques et historiques alimentés par les services actifs, une progression D4 en direct, ainsi que Chart.js, QRCode.js, la police Inter et leurs licences servis localement.
- L'éditeur web de menu hebdomadaire gère l'aperçu, la galerie photo locale et les téléversements validés (JPG/PNG/WebP, 2 Mo); les menus et photos sont persistés, et les mises à jour sont diffusées aux navigateurs par SSE. Les ajouts visuels isolés sont dans `resources/web/css/decor.css` et `resources/web/js/decor.js`, sans dépendance externe.
- `docs/AUDIT.md`, `docs/architecture.md`, `docs/SLIDES_OUTLINE.md` et `docs/TEST_PLAN.md` recensent la conformité au sujet, le schéma et la préparation de vérification/soutenance.
- `VenteCsvCodec` (`commun/persistence/VenteCsvCodec.java`) conserve les ventes en CSV afin d'alimenter les rapports des sept derniers jours au redémarrage.
- `ServeurMain` (`ServeurMain.java`) : point d'entrée qui démarre les 4 protocoles + le tableau de bord web et enregistre un hook d'arrêt propre.

### Clients (`etudiant`, `gestionnaire`, `tourniquet`)
- `EtudiantMain` (`etudiant`) : client gRPC avec `withDeadlineAfter`, génération/rejeu d'UUID `requestId`, et réception temps réel du flux `SuivreMenus`.
- `GestionnaireMain` & `GestionnaireCallbackImpl` (`gestionnaire`) : client RMI interactif abonné aux alertes serveur (`SOLDE_FAIBLE`, `TOURNIQUET_HORS_LIGNE`).
- `TourniquetMain` (`tourniquet`) : client TCP texte + émetteur UDP `HEARTBEAT;<id>` toutes les 2 s sur thread virtuel.

---

## 3. Vérification et maîtrise personnelle

Chaque classe a été relue, compilée et testée via `mvn clean install` (tests de concurrence à 6 threads virtuels, test de déduplication `requestId`, test de persistance et scénario complet bout-en-bout des 6 étapes).
