# Journal des versions

## 0.6.1 — 26/12/2026
- **« Interdit » en partage de connexion, corrigé** : le téléphone relié à un Wi-Fi et partageant sa connexion affichait
  l'adresse du Wi-Fi, puis refusait les appareils du partage. Il accepte maintenant tout voisin direct, sur chacun de ses
  réseaux locaux et avec leur vrai masque (les réseaux plus larges que /24 étaient refusés aussi). Données mobiles et
  VPN restent refusés ; QR code et code à 6 chiffres inchangés.
- La page de refus dit quoi faire au lieu d'afficher « Interdit ». Partages par USB et par Bluetooth nommés.
- Essai : `tests/acces.sh`, vrai serveur Java sur des réseaux séparés. IPv6 et vrai téléphone : pas encore essayés.

## 0.6.0 — 26/12/2026
- **Tout le téléphone** : autres applis, accueil, notifications. Android demande l'accord à chaque fois. Seulement quand un
  ordinateur confirmé par le code à 6 chiffres regarde ; dès que le dernier part, la projection s'arrête.
- **Prévenir et couper** : une notification permanente avec « Arrêter », et un bouton « Arrêter » par-dessus les autres
  applis, déplaçable. Sans l'autorisation d'afficher ce bouton, le mode ne démarre pas. Un toucher coupe l'image aussitôt,
  sans attendre la page, puis ferme les sessions.
- Même flux chiffré, mêmes tailles et cadences que le mode application. L'écran qui tourne est suivi.
- Notification « Ordinateur connecté » : icône fixe dessinée par le module.
- Rétrocompatible : sans `ServiceEcran` dans le manifeste, `NBCanal.entierPossible()` rend faux et rien ne change.
- **Compilé, pas encore essayé sur un téléphone.** Pas de son, pas de pilotage.

## 0.5.0 — 19/12/2026
- **Image en direct, mode application** : l'ordinateur voit l'écran de l'appli tel qu'il est sur le téléphone, sans
  permission. Les notifications et les autres applis n'y sont jamais. `hote` répond `{ mode: "image", titre }`.
- **Encodée et chiffrée une seule fois** pour tous les ordinateurs, avec une clé de flux distincte (XSalsa20-Poly1305
  en Java, compatible tweetnacl). La clé change à chaque arrivée, à chaque départ et toutes les 5 minutes : un
  ordinateur parti ne peut plus rien lire.
- **Jamais de retard** : chaque ordinateur demande l'image suivante, un réseau lent en saute. Le téléphone ne capture
  que si quelqu'un regarde, et n'envoie rien quand l'écran est immobile, après une dernière image fine.
- Taille et cadence s'adaptent au téléphone. Android 8 et plus : copie par la puce graphique. Android 7 : la page se
  redessine, plus lentement et sans les vues 3D.
- L'ordinateur affiche la cadence, le plein écran, et dit quand l'appli n'est plus à l'écran du téléphone.
- Le téléphone qui sert compte comme une activité : pas de coupure d'inactivité pendant une démonstration.
- Serveur : jusqu'à 24 demandes en même temps au lieu de 4. Rien ne change pour une appli qui n'utilise pas l'image.
- **Pas encore essayé sur un téléphone.** Pas de son, pas d'écran complet, pas de pilotage.

## 0.4.0 — 18/12/2026
- **« Précédent » ne déconnecte plus** : sur l'ordinateur, le bouton Précédent du navigateur (ou le
  balayage du pavé tactile) agit comme le bouton retour du téléphone dans l'application
  (`window.canalRetour()` si l'appli la fournit, sinon `window.onBack()`) ; la page ne se quitte
  plus par un geste (`overscroll-behavior:none`) ; fermer l'onglet ou recharger demande
  confirmation tant que l'appli est ouverte.
- **Une réponse lente ne coupe plus tout** : un appel synchrone sans réponse échoue (l'appli peut
  le dire), les fichiers sont relus au ping suivant (`surRevision(rev, {})`), et seul le ping
  décide de couper (deux échecs). Un message refusé ou altéré coupe toujours aussitôt.
- **Déconnexion rapide** : quand le téléphone ferme une session, il répond « session » à
  l'ordinateur (même accès arrêté) et garde son serveur 2,5 s (`arreter(delai)`, `arreter(0)`
  pour tout de suite) ; l'ordinateur pingue toutes les 1,5 s et coupe dès cette réponse, ou dès
  « hors ligne ». Moins de 2 s au lieu de 4 à 6.
- **Adresse sans majuscules imposées** : le chemin secret est reconnu quelle que soit la casse
  (`CanalServeur`).
- **Ouverture plus rapide** : fichiers de l'appli en morceaux de 768 Ko (au lieu de 192), barre de
  progression sur l'ordinateur ; le serveur attend le téléphone jusqu'à 12 s (au lieu de 6),
  l'ordinateur 13 s.
- **Activité** : la souris qui bouge, le défilement et la frappe comptent pour la coupure
  d'inactivité.

## 0.3.0 — 05/12/2026
- **Adresse secrète** : `NBCanal.demarrerSur(port, secret, ip)` ; l'ordinateur ouvre
  `http://ip:port/<secret>/`, tout le reste répond 404. La page de l'ordinateur appelle `api/…` en
  relatif. Un nouveau port et un nouveau chemin rendent l'ancienne adresse inutilisable.
- **Choix du réseau** : `NBCanal.adresses()` liste Wi-Fi, partage de connexion, câble, IPv6.
- **Durée de connexion** : `confirmer` peut répondre `{ok, duree}` (minutes, 0 = sans limite) ;
  le ping donne le temps restant (`reste`), l'ordinateur l'affiche dans sa barre ; événement
  `bientot` deux minutes avant la fin ; `canal.prolonger(minutes)`.
- **L'ordinateur se décrit** (opération chiffrée `_appareil`) : navigateur, système, écran, langue,
  fuseau, cœurs, mémoire, tactile. Le téléphone note aussi l'IP vue par le serveur
  (`canalNatif(id, chemin, corps, ip)`) et le nom du Wi-Fi (`NBCanal.reseauNom()`).
- **Refus signalés** (événement `refus`) : QR étranger ou expiré, code refusé.
- **Historique commun** : `CanalTelephone.historique.entree / purger (6 mois) / decrire`.
- **Notification « Ordinateur connecté »** avec un bouton Déconnecter (`NBCanal.notifier`,
  `retirerNotification`) ; le bouton appelle `window.canalNotification("couper")`.

## 0.2.0 — 05/12/2026
- **Correctif de sécurité du cœur** : les clés des messages arrivés en retard étaient partagées entre
  une chaîne et sa copie de travail ; ouvrir un message (ou un essai raté) remettait à zéro les clés
  des autres messages encore en route, qui devenaient illisibles et faisaient couper la session.
  Les clés sont maintenant recopiées. Deux essais le vérifient.
- **Le code de l'application passe par le canal chiffré** : nouvelle opération `_fichier` (lue par
  `NBCanal.lireFichier`, seulement `www/…` et des types de site). La page de l'ordinateur reçoit la
  page de l'appli et ses scripts par le canal, et les remplace par des URL `blob:` ; les scripts
  chargés à la demande et les images relatives passent aussi par le canal (`CANAL_URL`).
  `GET /www/…` n'est plus servi (sauf `servirFichiersEnClair(true)`). Seule la petite page
  d'appairage reste en clair.
- **Gros contenus en morceaux** : envois de plus de 170 000 caractères découpés (`_morceau`, chacun
  chiffré avec sa clé, sous la limite de 256 Ko), grosses réponses découpées (`_suite`). Une photo de
  plusieurs Mo s'envoie et se relit depuis l'ordinateur.
- Un ping qui expire pendant un gros échange synchrone n'est plus compté comme une panne ; un appel
  synchrone réussi prouve que l'ordinateur n'était pas en veille.
- `surJournal(evt, texte)` côté ordinateur : ce qui se passe, erreurs comprises, pour comprendre une
  coupure (mémoire seulement).
- Page de l'ordinateur : explique pourquoi le navigateur affiche « Non sécurisé » alors que tout est chiffré.
- Serveur : jusqu'à 80 requêtes par seconde (les morceaux), en-tête CSP avec `blob:` pour les scripts.

## 0.1.1 — 30/11/2026
- Page de l'ordinateur : la barre « Connecté au téléphone · Déconnecter » est posée en haut,
  sur toute la largeur, et l'application s'affiche dessous : elle ne cache plus rien de
  l'application (avant, elle flottait en bas à gauche, par-dessus). Texte raccourci sous 360 px.
- Le texte du QR affiché est exposé dans `window.CANAL_QR` (essais automatisés).
- Vérifié de bout en bout avec Mes comptes : l'index Android réel sur le téléphone, la page
  ordinateur servie par un serveur d'essai qui imite `CanalServeur`, saisie et suppression
  dans les deux sens, coupure franche.

## 0.1.0 — 30/11/2026
- **Canal chiffré sorti de Mes comptes** (`canal/`), en partie nettement séparée : commun,
  téléphone, ordinateur. Messages dans le désordre acceptés (clés « sautées », une seule
  fois chacune), ancienne chaîne gardée 30 s après un renouvellement.
- **L'application entière sur l'ordinateur** : la page de l'ordinateur charge la même page que
  le téléphone et lui donne un pont distant du même nom (appels synchrones chiffrés). Rien
  n'est écrit sur l'ordinateur (stockages remplacés par la mémoire vive).
- Serveur Android générique (`java/fr/utillage/ecran/`) : pont « NBCanal », Wi-Fi ou partage
  de connexion, IPv4 et IPv6, fichiers de l'application servis, données jamais servies en clair.
- `outils/construire.py` → `dist/canal-telephone.js`, `dist/canal-ordinateur.html`.
- Démonstration navigateur (`demo/`), essais Node (`tests/essais.js`), contrat `docs/PONT.md`.

## 0.0.1
- Ossature du dépôt : consignes, organisation des dossiers, rien de codé.
