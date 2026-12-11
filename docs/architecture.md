# Architecture — RestoU Connect (V1)

Le serveur central héberge le cœur métier et les services réseau. Les données de cartes,
de ventes et de menus hebdomadaires sont persistées en CSV; les images de menus sont
stockées séparément. Le navigateur utilise le tableau de bord HTTP local sans dépendance CDN.

```mermaid
flowchart LR
    Student["Étudiant (CLI)"] -- "gRPC : solde, achat, SuivreMenus" --> Grpc["GrpcEtudiantServiceImpl"]
    Manager["Gestionnaire (CLI)"] -- "RMI : cartes, menu, ventes" --> Rmi["RmiGestionServiceImpl"]
    Rmi -- "callbacks : alertes" --> Manager
    Gate["Tourniquet T1/T2"] -- "TCP texte : PASSAGE <carte>" --> Tcp["TcpTourniquetServer"]
    Gate -- "UDP : HEARTBEAT;<id> (2 s)" --> Udp["UdpHeartbeatServer"]
    Web["Dashboard (HTML/CSS/JS local)"] -- "HTTP REST + SSE" --> Http["WebDashboardServer"]
    Web -- "images de menu" --> Images["/menu-images/{file}"]
    Http -- "gRPC / RMI / TCP" --> Grpc
    Http --> Rmi
    Http --> Tcp
    Grpc --> Core["RestoUCoreService"]
    Rmi --> Core
    Tcp --> Core
    Udp --> Core
    Http --> Core
    Core --> Cards["data/restou-cartes.csv"]
    Core --> Sales["data/restou-cartes.csv.ventes.csv"]
    Core --> Menus["data/restou-menus.csv"]
    Http --> Images
    Images --> MenuPhotos["data/menu-images/"]
```

Les paramètres dérivés de `n` sont centralisés dans `AppConfig`. Pour la configuration
active `n=1`, le projet utilise V1, `Lmax=2`, `S=2.000 DT`, TCP `20010`, UDP `20011`,
RMI `20012` et gRPC `20013`.
