# Contrat du canal chiffré (VERSION_CANAL 0.3.0)

Ce qui suit est la frontière avec l'application hôte. **La casser, c'est une version majeure.**

## Ce que l'application recopie

| Fichier du dépôt | Où dans l'application |
|---|---|
| `dist/canal-telephone.js` | chargé dans la page de l'application (avant son propre code) |
| `dist/canal-ordinateur.html` | `assets/www/canal/ordinateur.html` (servi à l'ordinateur) |
| `java/fr/utillage/ecran/CanalServeur.java`, `CanalPont.java` | `app/src/main/java/fr/utillage/ecran/` |

## Côté Android : lignes « HÔTE »

Manifeste : `INTERNET` et `ACCESS_NETWORK_STATE` ; pour la notification `POST_NOTIFICATIONS`
(Android 13+, à demander) ; pour le nom du Wi-Fi `ACCESS_WIFI_STATE` et une permission de localisation.

```java
// dans l'activité, après la création de la WebView
canal = new fr.utillage.ecran.CanalPont(this, web, "www/canal/ordinateur.html");
web.addJavascriptInterface(canal, "NBCanal");
// dans onDestroy()
if (canal != null) canal.fermer();
```

Le serveur écoute sur l'adresse Wi-Fi (ou du partage de connexion, IPv4 ou IPv6), n'accepte que
les appareils du même réseau (/24 en IPv4, /64 en IPv6), sert :
- `GET /` → la page d'appairage de l'ordinateur (**la seule chose envoyée en clair**) ;
- `POST /api/hello|poll|rpc` → `window.canalNatif(id, chemin, corps)`.

Depuis la 0.2.0, les fichiers de l'application (sa page, ses scripts, ses images) passent eux aussi
par le canal chiffré : opération `_fichier`, lue par `NBCanal.lireFichier(chemin, debut, taille)`
(seulement `www/…`, types html, js, css, images, polices, json ; jamais de `..`). `GET /www/…`
n'est plus servi, sauf `canal.servirFichiersEnClair(true)` côté Java (ancien fonctionnement).

Gros contenus : un argument de plus de 170 000 caractères part en morceaux (`_morceau`), une réponse
de plus de 900 000 caractères revient en morceaux (`_suite`). C'est transparent pour l'application.

## Côté page du téléphone

```js
const canal = CanalTelephone.creer({
  confirmer: async (code, session) => true | false,   // l'utilisateur compare le code à 6 chiffres
  etat: (evt, info) => {},                            // "session", "connecte", "renouvellement", "fin"
  appel: async (op, args, session) => valeur,         // opérations propres à l'application
  hote: session => ({ page: "/www/index.html", titre, pont: { nom: "AndroidBridge",
          methodes: [...], asynchrones: { ocr: { rappel: "onNative", id: 0 } },
          telecharger: { share: { lire: "readBase64", chemin: 0 } }, inutiles: [...] } }),
  pont: { objet: () => window.AndroidBridge, methodes: [...], asynchrones: {...}, apres: (nom, args) => {} },
  revisions: () => ({ fichier: numéro }),             // l'ordinateur relit ce qui a changé
  inactif: () => minutes                              // coupure côté ordinateur
});
const android = CanalTelephone.android(canal, up => canal.reseau(up));
canal.demarrer(); const adresse = android.demarrer(8790);   // "192.168.1.20" ou "[2a01:…]"
await canal.appairer(texteDuQR);                     // après le scan
canal.couper(raison); canal.arreter(raison); android.arreter();
```

## Côté ordinateur : l'application entière, une seule interface

Après la connexion, la page de l'ordinateur charge **la même page que le téléphone**
(`hote().page`) dans un cadre, et remplace son pont natif par un **pont distant** du même nom :
- les `methodes` sont appelées **de façon synchrone** (requête bloquante chiffrée) et exécutées
  par le vrai pont du téléphone ;
- les `asynchrones` répondent par `window[rappel](id, résultat)`, comme sur le téléphone ;
- les `telecharger` (ex. « partager un fichier ») deviennent un téléchargement sur l'ordinateur ;
- les `inutiles` ne font rien (ex. garder l'écran allumé).

L'application sait qu'elle est sur l'ordinateur par `window.CANAL_DISTANT === true`. Quand le
téléphone signale un changement (`revisions`), la page de l'ordinateur appelle
`window.canalChangement(rev, avant)` dans l'application, qui relit ce qui a changé.

Rien n'est écrit sur l'ordinateur : `localStorage` et `sessionStorage` sont remplacés par une
mémoire vive, `indexedDB` et les service workers sont désactivés, l'impression est bloquée.

## Opérations réservées du canal
`_ping`, `_cle` (renouvellement), `_fin`, `_pont`, `_hote`. Les autres noms sont à l'application.

## Ajouts de la 0.3.0 (rétrocompatibles)

| Côté | Nouveau |
|---|---|
| Java `NBCanal` | `demarrerSur(port, secret, ip)`, `adresses()`, `reseauNom()`, `notifier(titre, texte)`, `retirerNotification()` |
| Téléphone | `confirmer` → `{ok, duree}` · événements `appareil`, `bientot`, `refus` · `canal.prolonger(min)` · `CanalTelephone.historique` · `android.demarrerSur/adresses/reseauNom/notifier/retirerNotification` · `window.canalNotification(action)` |
| Ordinateur | barre « Reste … », se décrit au téléphone, `surInfo`, `surJournal` |

## Ajouts de la 0.5.0 (rétrocompatibles) : image en direct

```js
const flux = FluxTelephone.creer({ surSpectateurs: n => … });   // n ordinateurs regardent : à afficher en permanence
const canal = CanalTelephone.creer({ …, flux: flux, max: 3, hote: () => ({ mode: "image", titre: "Mon appli" }) });
```
- Fichiers Java de plus à recopier : `Boite.java`, `FluxImages.java`, `CaptureEcran.java`. Aucune permission, aucune ligne
  de plus dans l'activité : `CanalPont` s'en occupe.
- `NBCanal` : `fluxRegler(epoque, cle, jetons)`, `fluxArreter()`, `fluxMesures()` ; appelées par `FluxTelephone`.
- Serveur : `GET /flux/<jeton>/<numéro>` rend l'image suivante, déjà chiffrée, 204 si rien de neuf en 3 s, 404 si le
  jeton n'est pas celui d'un ordinateur connecté. Le jeton passe en clair : sans la clé, il ne donne que du bruit.
- Opération réservée du canal : `_flux`.
- **À la charge de l'appli** : dire combien d'ordinateurs regardent, et offrir une coupure immédiate (`canal.couper()`).

## Ajouts de la 0.6.0 (rétrocompatibles) : tout le téléphone

Fichier Java de plus : `ServiceEcran.java`. Il faut `compileSdk` 34 ou plus. Manifeste :

```xml
<uses-permission android:name="android.permission.FOREGROUND_SERVICE" />
<uses-permission android:name="android.permission.FOREGROUND_SERVICE_MEDIA_PROJECTION" />
<uses-permission android:name="android.permission.SYSTEM_ALERT_WINDOW" />   <!-- le bouton « Arrêter » -->
<service android:name="fr.utillage.ecran.ServiceEcran" android:exported="false" android:foregroundServiceType="mediaProjection" />
```
Dans `onActivityResult` : `if (canal != null && canal.resultat(demande, resultat, donnees)) return;`

- `NBCanal.entierPossible()`, `entierBouton()`, `entierReglage()`, `entierDemander()`, `entierArreter()`.
- `window.canalEntier(etat, raison)` : `sansbouton` (autorisation à donner), `bouton` (donnée), `ouvert`, `refus`, `fini`
  (Android l'a arrêté : l'image revient à l'appli seule), `coupe` (l'utilisateur a touché « Arrêter » : **appelle
  `canal.couper()`**).
- **À la charge de l'appli** : prévenir avant, en clair, que notifications, messages et codes seront visibles.
- Les applis protégées (banque, vidéo payante) apparaissent en noir : c'est Android qui l'impose.
