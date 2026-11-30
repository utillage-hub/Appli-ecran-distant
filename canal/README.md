# canal

Le canal chiffré, sorti de Mes comptes (v2.24 à v2.29). Utilisable seul.

- `canal-commun.js` : clés (X25519, SHA-512), chaînes à sens unique, une clé par message,
  messages dans le désordre acceptés une seule fois, renouvellement.
- `canal-telephone.js` : sessions, QR en attente, code à 6 chiffres, pont distant, coupures ;
  `CanalTelephone.android()` pour le serveur natif.
- `canal-ordinateur.js` : connexion, appels (asynchrones et synchrones), ping, veille,
  inactivité, renouvellement toutes les 5 min.
- `lib/` : tweetnacl (domaine public), qrcode-generator (MIT), jsQR (Apache-2.0).

Le contrat est dans `docs/PONT.md`.
