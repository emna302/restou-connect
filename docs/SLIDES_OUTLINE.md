# Plan de présentation — RestoU Connect

Plan de 10 diapositives à exporter en PDF pour la soutenance (8–12 diapositives demandées).
Temps conseillé : 3–4 minutes pour la démonstration, puis questions individuelles.

1. **Titre et équipe** — RestoU Connect, restaurant universitaire connecté, Yosra Elkamel et Emna Ben Bouali, FST Sidi Bouzid 2026–2027.
2. **Problème et objectifs** — remplacer le ticket papier; carte rechargeable, achat, contrôle d'accès et alertes.
3. **Architecture V1** — modules Maven et rôles de `commun`, `serveur`, `etudiant`, `gestionnaire`, `tourniquet`; renvoi au schéma Mermaid de `architecture.md`.
4. **Paramètres du binôme** — `n=1`, V1, `Lmax=2`, `S=2 DT`, ticket `0.200 DT`, ports `20010`–`20013`; formules pour un autre `n`.
5. **Tourniquet et UDP (A1–A2)** — ligne TCP `PASSAGE <carte>`, réponses `OK/ERR`, heartbeat UDP toutes les 2 s et détection hors ligne après 6 s.
6. **Concurrence, persistance et idempotence (A3–A5)** — verrou par carte, CSV explicite, UUID `requestId`, rejeu sans second débit, délais.
7. **RMI et gRPC (A6–A7)** — administration et callbacks RMI; RPC gRPC, flux `SuivreMenus`, deadlines et codes d'erreur.
8. **Tableau de bord et menu hebdomadaire** — données réelles, SSE, menus du lundi au samedi, photos locales et thèmes responsive.
9. **Démonstration en 6 étapes** — démarrage, cartes/menu, achats jusqu'à `Lmax`, rejeu/alerte, passage TCP, arrêt d'un tourniquet.
10. **Tests, D4 et conclusion** — résultats Maven, 500 clients virtuels, débit/latences/cohérence; limites de périmètre et partage des réponses.

Visuels à préparer : `architecture.md`, captures locales des pages du dashboard et terminal montrant
le refus de quota, le rejeu A5 et les heartbeats.
