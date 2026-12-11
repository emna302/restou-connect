# Plan de Test & Préparation Soutenance — RestoU Connect (V1)

**Configuration :** `n = 1` · `Lmax = 2` · `S = 2.000 DT` · Ticket = `0.200 DT` · Ports `20010`–`20013` · Web `http://localhost:8080`

---

## 1. Ordre de démarrage

1. **Serveur central** : `mvn -pl serveur exec:java` → Affiche le démarrage TCP (`20010`), UDP (`20011`), RMI (`20012`), gRPC (`20013`) et HTTP (`8080`).
2. **Tourniquet T1** : `mvn -pl tourniquet exec:java -Dexec.args="T1"` → Envoie `HEARTBEAT;T1` toutes les 2 s.
3. **Tourniquet T2** : `mvn -pl tourniquet exec:java -Dexec.args="T2"` → Envoie `HEARTBEAT;T2` toutes les 2 s.
4. **Gestionnaire (RMI)** : `mvn -pl gestionnaire exec:java` → S'abonne aux callbacks RMI.
5. **Étudiant (gRPC)** : `mvn -pl etudiant exec:java` → S'abonne au flux `SuivreMenus`.
6. **Tableau de bord Web** : ouvrir `http://localhost:8080` dans le navigateur.

---

## 2. Scénario de démonstration en 6 étapes (3–4 min)

1. **Serveur + 2 tourniquets** : Vérifier dans *Vue globale* et *Tourniquet* que `T1` et `T2` passent **En ligne** (point vert).
2. **Création, recharge et menu** : Dans *Gestionnaire* → *Créer une carte* (`C101`, `1.500 DT`), *Recharger* (`+1.000 DT` → `2.500 DT`), *Publier le menu* → Vérifier que le menu apparaît immédiatement dans *Vue globale* et *Espace Étudiant* (flux gRPC).
3. **Achat jusqu'à `Lmax = 2`** : Dans *Espace Étudiant*, consulter `C101`, cliquer **Acheter un ticket** deux fois (`0.200 DT` × 2). Cliquer une 3ᵉ fois → Refus métier clair (`FAILED_PRECONDITION`, quota journalier `Lmax=2` atteint).
4. **Rejeu `requestId` & solde faible** : Cliquer **Rejouer le dernier requestId** → `dejaTraite = true`, aucun second débit. Recharger/créer une carte sous `S = 2.000 DT` et acheter un ticket → Alerte *Solde faible* reçue côté gestionnaire et avertissement visible côté étudiant (`#student-warning`).
5. **Passage au tourniquet** : Dans *Tourniquet*, envoyer `PASSAGE C101` deux fois → réponses OK avec respectivement `TICKETS_RESTANTS=1` puis `0`; le passage suivant renvoie `ERR AUCUN_TICKET_DISPONIBLE`. Cliquer **Tester commande invalide** → `ERR COMMANDE_INVALIDE`.
6. **Arrêt T2 & redémarrage serveur** : Couper `T2` (`Ctrl+C`) → après 6 s, `T2` passe **Hors ligne** et une alerte `TOURNIQUET_HORS_LIGNE` est émise sans bloquer le serveur. Redémarrer le serveur → les cartes et soldes sont rechargés depuis `data/restou-cartes.csv`.

---

## 3. Checklist par page Web

- **Vue globale & Logs** : bannière *Bonjour !*, 4 cartes de stats, graphique 7 jours, *Menu du jour* avec photo, état des tourniquets, flux d'activité, journaux SSE (*Pause* / *Effacer*).
- **Étudiant (gRPC)** : consultation carte, QR code, `#student-warning` si solde < `2.000 DT`, achat ticket, rejeu `requestId`, historique, menu en direct.
- **Gestionnaire (RMI)** : tester les 4 actions rapides (*Créer une carte*, *Recharger un solde*, *Publier le menu du jour*, *Voir les ventes*); utiliser les onglets et boutons du menu hebdomadaire ci-dessous; vérifier le graphique CA, les alertes RMI (*Se désabonner* / *S'abonner*) et le tableau des cartes.
- **Tourniquet (TCP/UDP)** : cartes `T1`/`T2`, indicateurs TCP/UDP/RMI/gRPC, formulaire `PASSAGE`, bouton commande invalide, historique.
- **Test de charge (D4)** : bouton *Lancer le test*, barre de progression, graphique, résultats et cohérence comptable.
- **Paramètres & À propos** : valeurs `config.properties` en lecture seule, bascule thème sombre/clair, bannière *Restaurant Universitaire - FST Sidi Bouzid*.
- **Responsive** : tester en largeur téléphone (≤ 720 px) → menu latéral repliable, aucun défilement horizontal.

---

## 4. Menu hebdomadaire et photos — contrôle manuel

1. Dans **Gestionnaire → Menu de la semaine**, sélectionner successivement les onglets *Lundi* à *Samedi*. Pour chaque jour, saisir un titre et une description, puis cliquer **Enregistrer** : l'état est sauvegardé et un toast confirme le succès.
2. Pour un jour, cliquer une vignette de la galerie locale `plat-1.jpg` à `plat-4.jpg`; l'aperçu doit changer. Pour un autre jour, choisir une photo JPG, PNG ou WebP de moins de 2 Mo ou la déposer dans la zone : l'aperçu s'affiche. Cliquer **Enregistrer** et vérifier la vignette du jour correspondant dans **Étudiant → Menu de la semaine**.
3. Enregistrer un menu pour aujourd'hui : le menu du jour change dans **Vue globale** et **Étudiant**; un étudiant déjà abonné reçoit la publication du menu via le flux gRPC. Laisser une entrée sans photo : une photo locale `plat-1.jpg`…`plat-4.jpg` est sélectionnée selon le jour de l'année.
4. Ouvrir le dashboard étudiant dans un second onglet, puis enregistrer une modification : l'affichage se rafraîchit par SSE sans rechargement. Dans les outils réseau, le flux `/api/events` reçoit `event: menu-week-updated`.
5. Cliquer **Effacer** pour un jour renseigné : un toast confirme la suppression, le jour ne contient plus de plat et la section étudiant affiche son état vide. Si c'est aujourd'hui, la publication gRPC est également mise à jour. Vérifier que les autres jours restent inchangés.
6. Contrôler les erreurs : téléverser un fichier non-image ou de plus de 2 Mo → toast d'erreur, aucune nouvelle image enregistrée; tenter un jour `SUNDAY` sur l'API → HTTP 400; demander `/menu-images/..%2F..%2Fconfig.properties` → HTTP 400.
7. Redémarrer le serveur selon l'ordre de démarrage, puis revenir dans **Gestionnaire → Menu de la semaine** : titres, descriptions et images existants sont toujours chargés depuis `data/restou-menus.csv` et `data/menu-images/`.

---

## 5. Cas limites à vérifier

- Carte inconnue (`C999`) → `NOT_FOUND` (gRPC) / `ERR CARTE_INCONNUE` (TCP).
- Solde insuffisant (`< 0.200 DT`) → `FAILED_PRECONDITION`.
- Quota `Lmax = 2` atteint → refus clair sans débit.
- Rejeu du même `requestId` → `dejaTraite = true`, solde inchangé.
- Solde `< 2.000 DT` (`S`) → alerte RMI + avertissement étudiant.
- Commande TCP invalide → `ERR COMMANDE_INVALIDE`, socket non bloquée.
- TCP fin de flux (fermer le client sans envoyer de ligne) → le serveur libère le socket sans erreur fatale.
- Arrêt `T2` → hors ligne après 6 s.
- Redémarrage serveur → rechargement `data/restou-cartes.csv`.
- Menu semaine : jour invalide et format d'image non pris en charge rejetés; taille supérieure à 2 Mo rejetée; nom d'image avec `../` ou chemin Windows rejeté.
- Exemple officiel G07 : en construisant `AppConfig.builder().binomeN(7).build()`, vérifier `Lmax=2`, `S=4 DT`, ports `20070` à `20073`, ticket `0.200 DT`.

---

## 6. Défi D4 (500 clients sur threads virtuels)

Cliquer **Lancer le test** dans *Test de charge (D4)* :
- **Attendu** : 500 requêtes gRPC concurrentes exécutées, débit (req/s), latence moyenne et p95 affichés, et **Cohérence comptable : OK** (aucun double débit ni dépassement de `Lmax`).

---

## 7. Soutenance : 10 questions « Que se passe-t-il si… »

1. **On supprime le `ReentrantLock` dans `CarteState` ?** → Risque de *race condition* sous concurrence : deux achats simultanés peuvent lire le même solde/compteur et provoquer un double débit ou dépasser `Lmax`.
2. **On supprime le cache `achatCache` (`requestId`) ?** → Un rejeu réseau ou un double clic re-débite la carte au lieu de renvoyer la réponse mémorisée (violation de A5 *au plus une fois*).
3. **On change `server.tcpPort` dans `config.properties` sans relancer le tourniquet ?** → Le tourniquet se connecte sur l'ancien port et échoue (`Connection refused`).
4. **On enlève `datagramSocket.setSoTimeout(1000)` côté UDP ?** → `receive()` bloque indéfiniment si aucun paquet n'arrive, empêchant la détection des tourniquets hors ligne et l'arrêt propre du thread.
5. **Un client RMI (`GestionnaireCallback`) se ferme brutalement ?** → Lors de la prochaine notification, `RemoteException` est capturée et l'observateur mort est retiré de la liste (A6).
6. **On utilise `double` au lieu de `long` (millimes) pour les montants ?** → Erreurs d'arrondi flottant (ex. `0.2 + 0.2 + 0.2 = 0.6000000000000001`), faussant les comparaisons de solde.
7. **On supprime `withDeadlineAfter` côté client gRPC ?** → Si le serveur est ralenti ou bloqué, le client attend indéfiniment au lieu de recevoir `DEADLINE_EXCEEDED`.
8. **On écrit directement dans `restou-cartes.csv` sans fichier `.tmp` ?** → Un crash pendant l'écriture peut corrompre le fichier CSV et perdre les données.
9. **On supprime `css/decor.css` et `js/decor.js` ?** → Le tableau de bord continue de fonctionner à 100 % avec ses styles et scripts d'origine (`app.css`, `polish.css`, `app.js`).
10. **On passe `binome.n = 2` dans `config.properties` ?** → `AppConfig` recalcule automatiquement `Lmax = 3`, `S = 3 DT` et les ports `20020`–`20023`.
