# Appli-ecran-distant

Voir l'écran du téléphone sur l'ordinateur, par le Wi-Fi. Le dépôt contient deux choses :

1. **Le canal chiffré**, sorti de Mes comptes : QR code, échange de clés X25519 éphémères,
   code à 6 chiffres, une clé par message, renouvellement toutes les 5 minutes.
2. **L'écran distant**, construit par-dessus.

Il doit pouvoir **tourner seul**, et Mes comptes vient s'y brancher en abandonnant sa copie.

## État

**0.1.0 : le canal chiffré est en place** et Mes comptes s'y branche : l'ordinateur affiche
**l'application entière du téléphone**, la même interface, par un pont distant chiffré (voir
`docs/PONT.md`).

**0.5.0 : l'image en direct** de notre propre appli, chiffrée, pour plusieurs ordinateurs. Restent la
mesure sur un vrai téléphone, le son, l'écran complet et le pilotage. Brief complet dans le projet
Claude « Application Android », document `claude/ecran-distant-brief.md`.

## Ce qui est décidé

| Point | Décision |
|---|---|
| Ce qu'on voit | Les deux au choix : l'écran de l'application, ou tout l'écran du téléphone |
| Première version | **Vue seule.** Le pilotage vient après |
| Côté ordinateur | **Page web seulement**, rien à installer |
| Téléphones | Android 7 et plus |
| Son | Oui, le son suit l'image |
| Spectateurs | Plusieurs ordinateurs en même temps, pour projeter |
| Usage visé | Démonstration, formation, et travailler sur grand écran → la fluidité prime |

## Le canal chiffré

Repris tel quel de Mes comptes v2.24 à v2.29 :

- Serveur HTTP dans l'application, lié à l'IP Wi-Fi, clients du même sous-réseau privé
  seulement.
- QR code `MCW1.<sid>.<clé publique PC>`, paire X25519 éphémère de chaque côté, `sid` en
  attente sur **ce** téléphone, deux minutes de validité.
- **Code à 6 chiffres** dérivé de `SHA-512(clé ‖ pubPC ‖ pubTél)`, confirmé sur le téléphone :
  c'est la protection contre un appareil intercalé.
- Messages en `nacl.secretbox`, une clé par message avec cliquet à sens unique, compteur
  strictement croissant, nouvel échange X25519 toutes les 5 minutes.
- Coupure franche : 10 s sans message, perte du Wi-Fi, veille, onglet fermé, délai
  d'inactivité, 3 messages invalides. Clés remises à zéro.
- **Rien sur l'ordinateur** : mémoire vive seulement, pas de stockage, pas de cookie, pas de
  service worker, impression désactivée, CSP stricte.

## Les trois difficultés connues

1. **Le flux d'images.** Le canal est conçu pour un message à la fois. Il faut lui ajouter un
   flux continu chiffré. À 20 images par seconde, dériver une clé par message est sans doute
   trop lourd sur un Android 7 : prévoir une clé de flux distincte avec compteur de nonce.
2. **Plusieurs spectateurs.** Chaque ordinateur a sa session et sa clé, donc le téléphone
   chiffre autant de flux. L'encodage de l'image, lui, doit être fait **une seule fois** et
   réutilisé, sinon le téléphone ne suivra pas.
3. **Le son.** Celui de nos propres applications se capte sans difficulté. Celui d'une autre
   application ne se capte qu'**à partir d'Android 10**, et seulement si elle l'autorise. Sur
   Android 7 à 9, il n'y aura que l'image : le dire dans l'application plutôt que de laisser
   croire à une panne. Le micro et les appels ne sont jamais accessibles.

## La capture

- **Mode application** : le téléphone envoie l'état de sa propre page. Aucune permission, net,
  léger.
- **Mode écran complet** : `MediaProjection`, autorisation redemandée à chaque session, et
  service de premier plan avec **trois régimes** : rien d'imposé avant Android 10, type de
  service à partir d'Android 10, type `mediaProjection` obligatoire à partir d'Android 14.
- Commencer par des images JPEG ou WebP successives, résolution et cadence adaptées au débit
  (viser 720p, 15 à 20 images/s sur un réseau local). H.264 avec `MediaCodec` en réserve.

## Vie privée

En mode écran complet, **tout** se voit : notifications, messages, mots de passe affichés. Le
dire avant de démarrer, prévoir une coupure immédiate bien visible, et afficher en permanence
combien d'ordinateurs regardent.

## Le pilotage, plus tard

Samsung DeX et Lien avec Windows ne sont pas reproductibles : ils utilisent des accès
réservés au constructeur. Le plus proche atteignable sans câble : pilotage complet **dans nos
applications** (sans permission), et ailleurs un **service d'accessibilité** Android
(`dispatchGesture`, API 24) à activer à la main.

## Organisation du dépôt

```
canal/            le canal chiffré : QR, X25519, cliquet, sessions. Utilisable seul
web/              la page servie à l'ordinateur (connexion + application du téléphone)
java/fr/utillage/ecran/   serveur HTTP et pont NBCanal (capture, son : à venir)
outils/           construire.py → dist/
dist/             les fichiers que les applications recopient
docs/PONT.md      le contrat avec l'application hôte
demo/             démonstration (navigateur)
tests/            essais du canal hors Android (node tests/essais.js)
```
