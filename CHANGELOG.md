# Journal des versions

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
