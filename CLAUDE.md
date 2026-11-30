# Consignes pour Claude — Appli-ecran-distant

Écran du téléphone sur l'ordinateur, et canal chiffré commun. L'utilisateur écrit en
français ; l'interface et la documentation restent en français, tutoiement dans l'interface.

Aucune donnée réelle dans ce dépôt.

## L'ordre de travail

1. Installer le **canal chiffré** sorti de Mes comptes dans `canal/`, en partie nettement
   séparée. **Vérifier que la visualisation web de Mes comptes marche toujours** avant
   d'ajouter quoi que ce soit : c'est du code en service.
2. Le **flux d'images chiffré**, en mode application d'abord. C'est là qu'est le risque.
3. **Mesurer la cadence réelle sur un téléphone Android 7** avant d'aller plus loin.
4. Le son, puis les spectateurs multiples.
5. Le mode écran complet et ses trois régimes de service de premier plan.
6. Seulement ensuite, le pilotage.

## Règles de sécurité, non négociables

- Le **code à 6 chiffres** se confirme sur le téléphone avant tout échange de contenu. Sans
  lui, un appareil intercalé peut tout lire et modifier la page servie.
- Les clés secrètes sont **remises à zéro** dès qu'elles ne servent plus.
- **Rien n'est écrit sur l'ordinateur** : mémoire vive seulement.
- Un `sid` n'est accepté que s'il est **en attente sur ce téléphone**. Un QR venu d'ailleurs
  ou périmé est refusé.
- Les coupures sont **franches** : au moindre doute, on ferme la session et on redemande un
  QR code.
- En écran complet, prévenir que tout est visible, et garder une coupure immédiate à l'écran.

## Règles communes à tous les modules

- **Un seul dépôt de référence.** Toute correction se fait ici, puis est recopiée dans chaque
  application. Jamais de variante propre à une application.
- `VERSION` en semver, historique dans `CHANGELOG.md`, consignes dans ce fichier.
- Chaque application qui intègre le module note la version embarquée (`VERSION_ECRAN`).
- La frontière avec l'application hôte — pont Android, manifeste, variables CSS de couleur —
  se garde stable. La casser, c'est une version majeure.
- `demo/` contient une application de démonstration pour essayer le module sans toucher aux
  vraies applications.

## Ergonomie (vaut pour tout ce qui s'affiche)

- **Tout se déplace par appui long** : icônes, tuiles, éléments de liste, onglets. L'ordre
  choisi est enregistré.
- **Tout tient sur un écran de 320 px de large.** Aucune valeur coupée, pas de texte qui se
  chevauche. Sur petit écran, on retire le superflu plutôt que de tasser. Vérifier à 320 px
  et 390 px avant chaque version.
- Cibles de 44 px au moins. Rien qui dépende du survol. Jamais la couleur seule pour porter
  un sens.
- Interface et documentation en français, tutoiement dans l'interface.

## Compatibilité

Android 7 et plus, donc **WebView Chrome 78** : pas de `??` ni `?.`, pas de `min()`/`max()`/
`clamp()` sans repli déclaré deux fois, pas de `gap` en flex, pas de `inset`, pas de
`:focus-visible`, pas de `:where()`, pas de `dvh`, pas de `overflow:clip`.

## Outil de débogage

Reprendre la dernière version de `utillage-hub/outil-debogage` (`dist/debogage.js`) avant de
publier. Voir le `CLAUDE.md` de ce dépôt pour l'intégration.
