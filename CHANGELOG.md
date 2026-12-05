# Journal des versions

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
