# Contrat du canal chiffré (VERSION_CANAL 0.1.0)

Ce qui suit est la frontière avec l'application hôte. **La casser, c'est une version majeure.**

## Ce que l'application recopie

| Fichier du dépôt | Où dans l'application |
|---|---|
| `dist/canal-telephone.js` | chargé dans la page de l'application (avant son propre code) |
| `dist/canal-ordinateur.html` | `assets/www/canal/ordinateur.html` (servi à l'ordinateur) |
| `java/fr/utillage/ecran/CanalServeur.java`, `CanalPont.java` | `app/src/main/java/fr/utillage/ecran/` |

## Côté Android : lignes « HÔTE »

Manifeste : `INTERNET` et `ACCESS_NETWORK_STATE`.

```java
// dans l'activité, après la création de la WebView
canal = new fr.utillage.ecran.CanalPont(this, web, "www/canal/ordinateur.html");
web.addJavascriptInterface(canal, "NBCanal");
// dans onDestroy()
if (canal != null) canal.fermer();
```

Le serveur écoute sur l'adresse Wi-Fi (ou du partage de connexion, IPv4 ou IPv6), n'accepte que
les appareils du même réseau (/24 en IPv4, /64 en IPv6), sert :
- `GET /` → la page de l'ordinateur ;
- `GET /www/…` → les fichiers de l'application (html, js, css, images, polices ; **jamais les
  données**, qui ne passent que par le canal chiffré) ;
- `POST /api/hello|poll|rpc` → `window.canalNatif(id, chemin, corps)`.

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
