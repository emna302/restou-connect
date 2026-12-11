# Audit de conformité — RestoU Connect

Date de l'audit initial : 2026-12-11. Périmètre actif : binôme `n = 1`, donc variante V1
(client étudiant gRPC, gestionnaire RMI, tourniquet TCP/UDP). Les exigences V2 ne sont pas
certifiées ici : changer `n` modifie les valeurs calculées, mais ne remplace pas les protocoles V1.

## Tableau d'audit

| Domaine / exigence | Avant corrections | Preuve (fichier / classe) | Après corrections |
|---|---|---|---|
| Carte étudiante, consultation du solde, ticket à 0,200 DT, achat et alerte si solde `< S` | OK | `RestoUCoreService`, `GrpcEtudiantServiceImpl`, `EtudiantMain`, `web/js/app.js` (`student-warning`) | OK |
| Gestionnaire : création/recharge, publication quotidienne, ventes du jour et alertes | PARTIAL — les callbacks de création et de publication du menu ne sont pas émis par le cœur métier | `RmiGestionServiceImpl`, `RestoUCoreService`, `GestionnaireCallbackImpl` | OK — callbacks de création, publication et effacement vérifiés en intégration |
| Tourniquet : passage seulement avec ticket disponible, heartbeat UDP | OK | `RestoUCoreService.validerPassage`, `TcpTourniquetServer`, `UdpHeartbeatServer`, `TourniquetMain` | OK |
| Formules `Lmax`, `S`, `P`, prix et choix V1 pour `n=1` | OK pour la configuration active; l'exemple officiel G07 n'a pas de test | `AppConfig`, `config.properties`, `README.md`, `CarteCsvCodecTest` | OK — tests pour `n=1` et G07 (`n=7`) |
| A1 — TCP texte UTF-8, délimitation ligne, EOF et commande invalide | OK | `TcpTourniquetServer.processCommand`, `EndToEndV1Test.fullSixStepV1Scenario` | OK |
| A2 — UDP avec délai de réception et détection hors ligne | OK | `UdpHeartbeatServer.setSoTimeout`, `EndToEndV1Test.fullSixStepV1Scenario` | OK |
| A3 — concurrence sans double débit ni dépassement de `Lmax` | OK | `CarteState.lock`, `RestoUCoreService.acheterTicket`, `RestoUCoreServiceTest` | OK |
| A4 — persistance explicite CSV rechargée au démarrage; aucune désérialisation d'objet par socket | OK | `CarteCsvCodec`, `VenteCsvCodec`, `RestoUCoreService`; recherche d'usage `ObjectInputStream` sans utilisation dans les sockets | OK |
| A5 — `requestId` UUID, réponse mémorisée et délai gRPC | OK | `RestoUCoreService.acheterTicket`, `EtudiantMain`, `EndToEndV1Test` | OK |
| A6 — RMI, DTO sérialisables, abonnement/désabonnement et observateur mort retiré | OK, sauf rappels manquants de la ligne Gestionnaire | `RestoUGestionService`, DTOs, `RestoUCoreService.notifierAlertes`, `RestoUCoreServiceTest.deadRmiObserverIsRemovedOnLowBalanceAlert` | OK — rappels de création, publication et effacement couverts en intégration |
| A7 — contrat `.proto`, RPC unaires/flux, deadlines et codes d'erreur | OK | `commun/src/main/proto/restou.proto`, `GrpcEtudiantServiceImpl`, `EtudiantMain`, `EndToEndV1Test` | OK |
| A8 — modules Maven, configuration, journaux horodatés et README | OK | `pom.xml`, `config.properties`, `LogUtil`, `README.md` | OK |
| D4 — 500 clients virtuels, débit, latence moyenne/p95 et cohérence | OK | `LoadTestRunner`, endpoint `/api/loadtest`, `WebAndLoadTest` | OK |
| Menu hebdomadaire — CSV, images validées, endpoints, UI et diffusion du menu du jour | PARTIAL — le comportement existe, mais l'événement SSE nommé n'est pas encore vérifié par un test d'intégration; le fallback de photo du menu hebdomadaire n'est pas rotatif | `WeeklyMenuEntry`, `MenuCsvCodec`, `MenuImageUtil`, `RestoUCoreService`, `WebDashboardServer`, `web/js/app.js` | OK — SSE nommé, validation endpoint, chemin sûr, rechargement et effacement du menu du jour couverts |
| Dashboard local et responsive — thèmes, icônes, photos, pages et décorations | PARTIAL — les pages utilisent les photos de plats comme arrière-plan hors menu; certains choix de galerie hérités ne sont que des aperçus locaux | `web/index.html`, `web/css/decor.css`, `web/css/polish.css`, `web/js/decor.js`, `web/js/app.js` | PARTIAL — fonds corrigés et galerie héritée retirée; vérification visuelle réelle du navigateur et du téléphone reste manuelle |
| Livrables de soutenance — schéma, plan de diapositives et plan de tests | MISSING — `docs/architecture.md` et `docs/SLIDES_OUTLINE.md` absents; `docs/TEST_PLAN.md` ne décrit pas le menu hebdomadaire | `README.md`, `docs/TEST_PLAN.md` | OK — schéma Mermaid, plan de 10 diapositives et tests manuels du menu ajoutés |

## Corrections

1. Émettre les callbacks RMI `CARTE_CREEE` et `MENU_PUBLIE`, avec assertions dans le scénario intégré — réalisé.
2. Ajouter un test de configuration pour l'exemple officiel `G07` (`Lmax=2`, `S=4 DT`, ports `20070`–`20073`) — réalisé.
3. Créer le schéma `docs/architecture.md` et le plan de 10 diapositives `docs/SLIDES_OUTLINE.md` — réalisés.
4. Utiliser les photos locales du menu en fallback selon le jour de l'année; garder les photos de plats hors des arrière-plans des pages — réalisé.
5. Ajouter une assertion d'intégration du SSE nommé `menu-week-updated`, puis compléter le plan de test manuel pour la fonctionnalité hebdomadaire — réalisé.

Le seul point encore à valider avant la soutenance est l'inspection visuelle interactive du dashboard dans les deux thèmes et à largeur téléphone; les scénarios exacts sont listés dans `docs/TEST_PLAN.md`. Le PDF de soutenance reste à exporter à partir du plan de diapositives.
