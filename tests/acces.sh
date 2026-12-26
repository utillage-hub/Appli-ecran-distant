#!/bin/bash
# Qui peut ouvrir l'adresse du téléphone ? Vrai CanalServeur, réseaux séparés par des espaces de noms Linux (root).
# Un « téléphone » sur trois réseaux : Wi-Fi (wlan0), partage de connexion (ap0), données mobiles (rmnet0).
# Besoin : ANDROID_JAR (android.jar), JDK, iproute2, curl. Code 404 = accepté (mauvais chemin), 403 = refusé.
cd "$(dirname "$0")/.." || exit 1
T=$(mktemp -d); trap 'kill $S 2>/dev/null; for n in tel pcw pcp ext; do ip netns del $n 2>/dev/null; done; rm -rf $T' EXIT
javac -nowarn -d $T -cp "$ANDROID_JAR" java/fr/utillage/ecran/*.java tests/java/fr/utillage/ecran/EssaiAcces.java 2>$T/javac.txt || { cat $T/javac.txt; exit 1; }
# org.json n'est qu'une coquille dans android.jar : le strict nécessaire pour adresses()
mkdir -p $T/j/org/json
cat > $T/j/org/json/JSONObject.java <<'J'
package org.json; public class JSONObject { private final StringBuilder b = new StringBuilder(); public JSONObject() { } public JSONObject put(String k, Object v) { b.append(b.length() > 0 ? "," : "").append('"').append(k).append("\":\"").append(v).append('"'); return this; } public String toString() { return "{" + b + "}"; } }
J
cat > $T/j/org/json/JSONArray.java <<'J'
package org.json; public class JSONArray { private final StringBuilder b = new StringBuilder(); public JSONArray put(Object v) { b.append(b.length() > 0 ? "," : "").append(v); return this; } public String toString() { return "[" + b + "]"; } }
J
javac -nowarn -d $T $T/j/org/json/*.java || exit 1
for n in tel pcw pcp ext; do ip netns add $n; ip -n $n link set lo up; done
relie() { ip link add $1 netns tel type veth peer name eth0 netns $2; ip -n tel link set $1 up; ip -n $2 link set eth0 up; }
relie wlan0 pcw; relie ap0 pcp; relie rmnet0 ext
KO=0; S=
prepare() { # wifi ap : adresses du téléphone ; puis PC du Wi-Fi, PC du partage
  for i in wlan0 ap0 rmnet0; do ip -n tel addr flush dev $i scope global; done; for n in pcw pcp ext; do ip -n $n addr flush dev eth0 scope global; done
  [ -n "$1" ] && ip -n tel addr add $1 dev wlan0; [ -n "$2" ] && ip -n tel addr add $2 dev ap0
  [ -n "$3" ] && ip -n pcw addr add $3 dev eth0; [ -n "$4" ] && ip -n pcp addr add $4 dev eth0
  ip -n tel addr add 10.99.0.2/24 dev rmnet0; ip -n ext addr add 10.99.0.9/24 dev eth0
  for n in pcw pcp ext; do ip -n $n route replace default dev eth0 2>/dev/null; ip -n $n -6 route replace default dev eth0 2>/dev/null; done; }
serveur() { [ -n "$S" ] && kill $S 2>/dev/null; wait $S 2>/dev/null; ip netns exec tel java -cp "$T:$ANDROID_JAR" fr.utillage.ecran.EssaiAcces 8790 "$1" >$T/ip 2>$T/err & S=$!; for i in $(seq 60); do [ -s $T/ip ] && break; sleep 0.1; done; IP=$(head -1 $T/ip); }
# les veth n'ont pas de passerelle : chaque PC joint l'adresse du téléphone directement, comme par la passerelle du partage
voir() { local h=$2; case $h in *:*) h="[$h]";; esac; local c=$(ip netns exec $1 curl -s -o $T/corps -w '%{http_code}' -m 4 "http://$h:8790/"); if [ "$c" = "$3" ]; then echo "  ok   $4 ($c)"; else echo "  ÉCHEC $4 : $c au lieu de $3"; KO=1; fi; }
echo "1. Wi-Fi et partage en même temps, adresse automatique"; prepare 192.168.1.20/24 192.168.43.1/24 192.168.1.50/24 192.168.43.50/24; serveur ""; echo "  adresse proposée : $IP"
voir pcw "$IP" 404 "appareil du Wi-Fi"; voir pcp "$IP" 404 "appareil relié au partage"; voir ext "$IP" 403 "appareil des données mobiles, refusé"
grep -q "partage de connexion" $T/corps && echo "  ok   la page de refus dit quoi faire" || { echo "  ÉCHEC page de refus"; KO=1; }
echo "2. Partage seul"; prepare "" 192.168.43.1/24 "" 192.168.43.50/24; serveur ""; echo "  adresse proposée : $IP"; voir pcp "$IP" 404 "appareil relié au partage"
echo "3. Réseau plus large que /24"; prepare 10.20.0.5/20 "" 10.20.9.50/20 ""; serveur ""; echo "  adresse proposée : $IP"; voir pcw "$IP" 404 "même réseau, autre tranche"
if [ -e /proc/net/if_inet6 ]; then
echo "4. Adresse IPv6 choisie, appareil en IPv4 sur l'autre adresse affichée"; prepare "" 192.168.43.1/24 "" 192.168.43.50/24; ip -n tel addr add fd12:3456::1/64 dev ap0; ip -n pcp addr add fd12:3456::50/64 dev eth0; serveur fd12:3456:0:0:0:0:0:1; echo "  adresse proposée : $IP"
voir pcp fd12:3456::1 404 "en IPv6"; voir pcp 192.168.43.1 404 "en IPv4"; voir ext 192.168.43.1 403 "appareil des données mobiles, refusé"
else echo "4. IPv6 : absent de cette machine, non essayé"; fi
[ $KO = 0 ] && echo "Tout est bon" || { echo "Des essais ont échoué"; exit 1; }
