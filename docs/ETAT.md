# État d'avancement — Appli-ecran-distant

Mis à jour le 26/12/2026.

| Étape (ordre de `CLAUDE.md`) | État |
|---|---|
| 1. Canal chiffré sorti de Mes comptes, dans `canal/` | **Fait** — 0.1.0, puis 0.1.1 |
| ↳ Mes comptes branché dessus, visualisation web vérifiée | **Fait** — Mes comptes v2.31 embarque le canal 0.2.0 (`VERSION_CANAL`), essai de bout en bout 19/19, cinq fois de suite |
| ↳ Renforcement (feuille de route A0) | **Fait** en 0.2.0 — code de l'appli par le canal chiffré, gros fichiers en morceaux, correctif des clés en retard |
| 2. Flux d'images chiffré, mode application | **Écrit** en 0.5.0, essayé hors Android (22 essais, deux ordinateurs) |
| 3. Cadence mesurée sur un Android 7 | **À faire avant d'aller plus loin** : la barre de l'ordinateur donne les images par seconde |
| 4. Son, puis spectateurs multiples | À faire |
| 5. Mode écran complet (trois régimes de service) | **Écrit** en 0.6.0, avancé à la demande de l'utilisateur (26/12). Compilé, pas essayé sur un téléphone |
| 6. Pilotage | Plus tard |

## Ce que le canal sait faire aujourd'hui

- Appairage par QR `MCW1.<sid>.<pubPC>`, code à 6 chiffres confirmé sur le téléphone.
- Une clé par message (chaînes « a » et « b »), messages dans le désordre acceptés,
  rejeu refusé, nouvel échange X25519 toutes les 5 min.
- **L'application hôte entière sur l'ordinateur** : la page ordinateur charge la même page
  que le téléphone et lui donne un pont distant du même nom (`_hote`, `_pont`). Une seule
  interface à développer et à déboguer.
- Synchronisation par numéros de révision renvoyés au `_ping`.
- Serveur Android générique (`CanalServeur`, `CanalPont` = « NBCanal »), Wi-Fi ou partage de
  connexion, IPv4 et IPv6.

## Applications qui l'embarquent

| Application | Version du canal | Depuis |
|---|---|---|
| Mes comptes | 0.2.0 | v2.31 (05/12/2026) |
| Caisse à Outils | 0.6.0 | v2.2 (branche `v2.0`) |
