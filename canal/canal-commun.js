/* =====================================================================
   Canal chiffré — partie commune (téléphone et ordinateur)
   Appli-ecran-distant · sorti de Mes comptes (v2.24 à v2.29)

   - Échange de clés X25519 éphémère (nacl.box.before) par QR code.
   - Code à 6 chiffres = SHA-512(clé ‖ pubPC ‖ pubTél) : à comparer des deux côtés.
   - Une clé par message : deux chaînes à sens unique (« a » ordinateur→téléphone,
     « b » téléphone→ordinateur) ; MK = H("m"‖CK), puis CK = H("c"‖CK), l'ancienne est
     mise à zéro. Les messages arrivés dans le désordre sont acceptés (clés « sautées »,
     200 au plus, chacune utilisable une seule fois) ; un message rejoué est refusé.
   - Nouvel échange X25519 (« _cle ») : racine = H("r"‖racine‖DH), nouvelles chaînes ;
     l'ancienne chaîne de réception reste utilisable 30 s pour les messages en route.
   Dépend de tweetnacl (nacl). Compatible Chrome 78 (pas de ?. ni ??).
   ===================================================================== */
(function (racine) {
  "use strict";
  var enc = new TextEncoder(), dec = new TextDecoder();
  var MAX_SAUT = 200, GRACE = 30000;

  function b64(u) { var s = ""; for (var i = 0; i < u.length; i += 8192) s += String.fromCharCode.apply(null, u.subarray(i, i + 8192)); return btoa(s).replace(/\+/g, "-").replace(/\//g, "_").replace(/=+$/, ""); }
  function unb64(s) { s = String(s || "").replace(/-/g, "+").replace(/_/g, "/"); while (s.length % 4) s += "="; var b = atob(s), u = new Uint8Array(b.length); for (var i = 0; i < b.length; i++) u[i] = b.charCodeAt(i); return u; }
  function zero(u) { if (u && u.fill) u.fill(0); }
  function kdf(label) {
    var parts = Array.prototype.slice.call(arguments, 1), l = enc.encode(label), n = l.length, i;
    for (i = 0; i < parts.length; i++) n += parts[i].length;
    var m = new Uint8Array(n), o = l.length; m.set(l, 0);
    for (i = 0; i < parts.length; i++) { m.set(parts[i], o); o += parts[i].length; }
    var h = nacl.hash(m), k = h.slice(0, 32); zero(h); zero(m); return k;
  }
  function code6(cle, pubA, pubB) {
    var m = new Uint8Array(cle.length + pubA.length + pubB.length); m.set(cle); m.set(pubA, cle.length); m.set(pubB, cle.length + pubA.length);
    var h = nacl.hash(m); zero(m); var c = String(((h[0] << 16) | (h[1] << 8) | h[2]) % 1000000); zero(h);
    while (c.length < 6) c = "0" + c; return c;
  }

  /* Une chaîne de clés à sens unique. */
  function Chaine(rac, sens, idx) { this.ck = kdf("ck" + sens, rac); this.idx = idx || 1; this.sautees = {}; this.nSaut = 0; }
  /* Copie indépendante : les clés sautées sont recopiées, pas partagées. Sinon, effacer l'ancienne chaîne
     (ou une copie d'essai) remettait à zéro les clés des autres messages encore en route (corrigé en 0.2.0). */
  Chaine.prototype.copie = function () { var c = Object.create(Chaine.prototype); c.ck = this.ck.slice(); c.idx = this.idx; c.sautees = {}; for (var k in this.sautees) c.sautees[k] = this.sautees[k].slice(); c.nSaut = this.nSaut; return c; };
  Chaine.prototype.effacer = function () { zero(this.ck); for (var k in this.sautees) zero(this.sautees[k]); this.sautees = {}; this.nSaut = 0; };
  /* Clé du message n (ou null). Modifie la chaîne : travailler sur une copie, puis l'adopter si le message s'ouvre. */
  Chaine.prototype.cle = function (n) {
    if (this.sautees[n]) { var k = this.sautees[n]; delete this.sautees[n]; this.nSaut--; return k; }
    if (!(n >= this.idx) || n - this.idx > MAX_SAUT) return null;
    while (this.idx < n) {
      this.sautees[this.idx] = kdf("m", this.ck); this.nSaut++;
      var nx = kdf("c", this.ck); zero(this.ck); this.ck = nx; this.idx++;
      if (this.nSaut > MAX_SAUT) { var plus = Object.keys(this.sautees).map(Number).sort(function (a, b) { return a - b; })[0]; zero(this.sautees[plus]); delete this.sautees[plus]; this.nSaut--; }
    }
    var mk = kdf("m", this.ck), suiv = kdf("c", this.ck); zero(this.ck); this.ck = suiv; this.idx = n + 1; return mk;
  };

  /* Les deux chaînes d'une session, côté « moi » ("tel" ou "pc"). */
  function Session(cle, cote) {
    this.cote = cote; this.racine = cle;
    this.envoi = new Chaine(cle, cote === "pc" ? "a" : "b");
    this.recep = new Chaine(cle, cote === "pc" ? "b" : "a");
    this.prec = null; this.precJusqua = 0; this.nEnvoi = 0; this.renouv = 0; this.renouvAt = Date.now();
  }
  Session.prototype.chiffrer = function (obj) {
    var n = ++this.nEnvoi, mk = this.envoi.cle(n), nonce = nacl.randomBytes(24);
    obj.n = n; var boite = nacl.secretbox(enc.encode(JSON.stringify(obj)), nonce, mk); zero(mk);
    return { n: n, nonce: b64(nonce), box: b64(boite) };
  };
  /* Ouvre un message {n, nonce, box} ; renvoie l'objet ou null (rien n'est modifié si le message est faux). */
  Session.prototype.ouvrir = function (m) {
    if (!m || !(+m.n > 0)) return null;
    var n = +m.n, essais = [["recep", this.recep]];
    if (this.prec && Date.now() < this.precJusqua) essais.push(["prec", this.prec]);
    for (var i = 0; i < essais.length; i++) {
      var ch = essais[i][1].copie(), mk = ch.cle(n); if (!mk) { ch.effacer(); continue; }
      var pl = null; try { pl = nacl.secretbox.open(unb64(m.box), unb64(m.nonce), mk); } catch (e) { pl = null; }
      zero(mk);
      if (!pl) { ch.effacer(); continue; }
      var o = null; try { o = JSON.parse(dec.decode(pl)); } catch (e) { o = null; } zero(pl);
      if (!o || o.n !== n) { ch.effacer(); continue; }
      var ancien = this[essais[i][0]]; this[essais[i][0]] = ch; ancien.effacer();
      return o;
    }
    return null;
  };
  /* Nouvelle racine après un échange X25519 : nEnvoi = prochain envoi, nRecep = prochain reçu. */
  Session.prototype.basculer = function (dh, nRecepSuivant) {
    var r = kdf("r", this.racine, dh); zero(dh); zero(this.racine); this.racine = r;
    if (this.prec) this.prec.effacer();
    this.prec = this.recep; this.precJusqua = Date.now() + GRACE;
    this.envoi.effacer();
    this.envoi = new Chaine(r, this.cote === "pc" ? "a" : "b", this.nEnvoi + 1);
    this.recep = new Chaine(r, this.cote === "pc" ? "b" : "a", nRecepSuivant);
    this.renouv++; this.renouvAt = Date.now();
  };
  Session.prototype.effacer = function () { zero(this.racine); this.envoi.effacer(); this.recep.effacer(); if (this.prec) this.prec.effacer(); this.prec = null; };

  racine.CanalCommun = { version: "0.3.0", b64: b64, unb64: unb64, zero: zero, kdf: kdf, code6: code6, Chaine: Chaine, Session: Session, MAX_SAUT: MAX_SAUT };
})(typeof window !== "undefined" ? window : globalThis);
