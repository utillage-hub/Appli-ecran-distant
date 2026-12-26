# tests

`node tests/essais.js` : chaînes de clés, désordre, rejeu, altération, renouvellement,
poignée de main complète, pont synchrone, méthode refusée, révisions, coupures.

- `NODE_PATH=$(npm root -g) node tests/flux.js` : l'image en direct de bout en bout, avec le vrai code Java du flux (JDK), la vraie page de l'ordinateur et deux ordinateurs. La capture d'écran Android (`CaptureEcran.java`) est seulement compilée.

- `ANDROID_JAR=…/android.jar tests/acces.sh` (root, iproute2) : qui peut ouvrir l'adresse du téléphone, sur des réseaux séparés (Wi-Fi, partage de connexion, données mobiles).
