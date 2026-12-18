/* =====================================================================
   Canal chiffré — côté ordinateur (page servie par le téléphone)
   CanalOrdinateur.creer(options) → canal
     options.surQR(texte)          afficher ce texte en QR code (le téléphone le scanne)
     options.surCode(code)         afficher le code à 6 chiffres à comparer
     options.surConnecte()         le téléphone a confirmé : on peut travailler
     options.surCoupe(raison)      tout est effacé ; un nouveau QR suit automatiquement
     options.surRevision(rev)      le téléphone signale des changements (objet de numéros)
     options.surInjoignable()      le téléphone ne répond pas au démarrage
     options.surJournal(evt, texte) ce qui se passe (erreurs comprises), pour comprendre une coupure
     options.surInfo(ping)          à chaque ping connecté : { reste (s, ou null), inactif (min) }
     options.transport(chemin, corps) → Promise(JSON)   (défaut : fetch /api/<chemin>)
     options.transportSync(chemin, corps) → JSON          (défaut : XHR synchrone /api/<chemin>)
     options.renouvellement (5 min)
   canal.appel(op, args) → Promise · canal.appelSync(op, args) → valeur (bloquant, pour un pont
   synchrone) · canal.activite() · canal.couper(raison) · canal.demarrer()
   Rien n'est écrit sur l'ordinateur : tout reste en mémoire, effacé à la coupure.
   ===================================================================== */
(function (racine) {
  "use strict";
  var C = racine.CanalCommun;

  function fetchJSON(chemin, corps) {
    var ctl = typeof AbortController !== "undefined" ? new AbortController() : null, t = setTimeout(function () { if (ctl) ctl.abort(); }, 13000);   // 0.4.0 : le serveur attend le téléphone jusqu'à 12 s
    return fetch("api/" + chemin, { method: "POST", headers: { "Content-Type": "application/json" }, body: JSON.stringify(corps), cache: "no-store", credentials: "omit", signal: ctl ? ctl.signal : undefined })
      .then(function (r) { clearTimeout(t); if (!r.ok) throw new Error("HTTP " + r.status); return r.json(); });
  }
  function xhrSync(chemin, corps) {
    var x = new XMLHttpRequest(); x.open("POST", "api/" + chemin, false); x.setRequestHeader("Content-Type", "application/json");
    x.send(JSON.stringify(corps)); if (x.status !== 200) throw new Error("HTTP " + x.status); return JSON.parse(x.responseText);
  }

  // « session close : <raison donnée par le téléphone> » → message affiché sur l'ordinateur
  function raisonClose(m) { var r = String(m || "").split("session close : ")[1] || "Connexion fermée depuis le téléphone."; r = r.replace(/[<>]/g, ""); return (/[.!?]$/.test(r) ? r : r + ".") + " Scanne à nouveau le QR code pour revenir."; }
  function creer(opt) {
    opt = opt || {};
    var transport = opt.transport || fetchJSON, transportSync = opt.transportSync || xhrSync, RENOUV = opt.renouvellement || 5 * 60000;
    var cb = function (nom) { var a = Array.prototype.slice.call(arguments, 1); try { if (opt[nom]) return opt[nom].apply(null, a); } catch (e) { if (racine.console) console.warn("[canal]", nom, e); } };
    var K = null, ETAT = "arret", ECHECS = 0, SYNC = 0, DERNIER = Date.now(), ACT = Date.now(), GELE = 0, OCCUPE = false, minuteur = null, REV = null, RESYNC = false;
    var TIC = 1500;   // 0.4.0 : une coupure côté téléphone se voit en moins de 2 s

    function nettoyer() { if (K) { C.zero(K.kp.secretKey); if (K.crypto) K.crypto.effacer(); } K = null; }
    function couper(raison) {
      var avant = ETAT;
      if (K && K.crypto && (avant === "app" || avant === "verif")) { try { var m = K.crypto.chiffrer({ op: "_fin", a: null, t: Date.now() }); m.sid = K.sid; transport("rpc", m).catch(function () { }); } catch (e) { } }
      nettoyer(); REV = null; ETAT = "arret";
      cb("surCoupe", raison || "");
      demarrer();
    }
    async function demarrer() {
      ETAT = "debut"; ECHECS = 0; nettoyer();
      var kp = nacl.box.keyPair(), sid = C.b64(nacl.randomBytes(16)); K = { sid: sid, kp: kp, crypto: null };
      try { await transport("hello", { sid: sid, ua: String((typeof navigator !== "undefined" && navigator.platform) || "").slice(0, 40) }); }
      catch (e) { ETAT = "injoignable"; cb("surInjoignable"); return; }
      ETAT = "qr"; cb("surQR", "MCW1." + sid + "." + C.b64(kp.publicKey));
      if (!minuteur) minuteur = setInterval(tic, TIC);
    }
    function ouvrir(r) {
      if (!r || r.err) throw new Error((r && r.err) || "session");
      if (!K || !K.crypto) throw new Error("session");
      var m = K.crypto.ouvrir(r); if (!m) { cb("surJournal", "illisible", "n=" + r.n + " attendu=" + K.crypto.recep.idx + " renouv=" + K.crypto.renouv); throw new Error("message altéré"); }
      if (m.err) throw new Error(m.err); return m.d;
    }
    function paquet(op, a) { if (!K || !K.crypto) throw new Error("session"); var m = K.crypto.chiffrer({ op: op, a: a === undefined ? null : a, t: Date.now() }); m.sid = K.sid; return m; }
    async function appel(op, a) { var k0 = K, m = paquet(op, a), r = await transport("rpc", m); if (K !== k0) throw new Error("session"); return ouvrir(r); }
    function appelSync(op, a) {
      var m = paquet(op, a), r; SYNC = Date.now();
      // 0.4.0 : une réponse qui n'arrive pas (téléphone occupé, réseau lent) n'est pas un doute de
      // sécurité : l'appel échoue, les fichiers seront relus au prochain ping réussi, et c'est le
      // ping qui coupe si le téléphone ne répond vraiment plus. Un message refusé coupe toujours.
      try { r = transportSync("rpc", m); DERNIER = SYNC = Date.now(); } catch (e) { ECHECS++; RESYNC = true; cb("surJournal", "sync", op + " : " + ((e && e.message) || "?")); throw e; }
      try { return ouvrir(r); } catch (e) { if (/session|altéré|hors ligne/.test(e.message)) setTimeout(function () { couper(/session close/.test(e.message) ? raisonClose(e.message) : /hors ligne/.test(e.message) ? "Accès arrêté sur le téléphone. Scanne à nouveau le QR code pour revenir." : "Connexion refusée par le téléphone. Scanne à nouveau le QR code."); }, 0); throw e; }
    }

    function renouveler() {
      var kp = nacl.box.keyPair(), d = appelSync("_cle", { pub: C.b64(kp.publicKey) });
      // la réponse vient d'arriver : nRecep suivant = son numéro + 1
      var pub = C.unb64(d.pub), dh = nacl.box.before(pub, kp.secretKey); C.zero(kp.secretKey);
      K.crypto.basculer(dh, K.crypto.recep.idx > 1 ? K.crypto.recep.idx : 1);
    }
    async function tic() {
      var t = Date.now();
      if (GELE && t < GELE) return; if (GELE) GELE = 0;
      var trou = t - DERNIER; DERNIER = t;
      if (trou > 12000 && (ETAT === "app" || ETAT === "verif" || ETAT === "qr")) return couper("Session fermée : l'ordinateur s'est mis en veille. Scanne à nouveau le QR code.");
      if (OCCUPE) return; OCCUPE = true;
      try {
        if (ETAT === "injoignable") { await demarrer(); }
        else if (ETAT === "qr") {
          var r = await transport("poll", { sid: K.sid }); ECHECS = 0;
          if (r.state === "gone") return couper("QR code expiré : un nouveau est affiché.");
          if (r.state === "paired") {
            var pub = C.unb64(r.pub), cle = nacl.box.before(pub, K.kp.secretKey);
            cb("surCode", C.code6(cle, K.kp.publicKey, pub));
            K.crypto = new C.Session(cle, "pc"); C.zero(K.kp.secretKey); ETAT = "verif";
          }
        } else if (ETAT === "verif" || ETAT === "app") {
          var p = await appel("_ping"); ECHECS = 0;
          if (ETAT === "verif" && p.state === "ok") { ETAT = "app"; ACT = Date.now(); cb("surConnecte"); }
          if (ETAT === "app") {
            if (p.inactif && t - ACT > p.inactif * 60000) return couper("Session fermée après " + p.inactif + " min sans activité.");
            cb("surInfo", { reste: p.reste == null ? null : p.reste, inactif: p.inactif });
            if (RESYNC && p.rev) { RESYNC = false; REV = p.rev; cb("surRevision", p.rev, {}); }   // après un appel sans réponse : on relit tout
            else if (p.rev && JSON.stringify(p.rev) !== JSON.stringify(REV)) { var avant = REV; REV = p.rev; if (avant) cb("surRevision", p.rev, avant); }
            if (t - K.crypto.renouvAt > RENOUV) renouveler();
          }
        }
      } catch (e) {
        // un gros échange synchrone (fichier en morceaux) bloque la page : le ping en attente
        // expire sans que le téléphone soit en cause. On ne le compte pas comme un échec.
        cb("surJournal", "erreur", ETAT + " : " + ((e && (e.name + " " + e.message)) || "?"));
        if (Date.now() - SYNC < 15000 && (e.name === "AbortError" || /abort|délai/i.test(e.message || ""))) return;
        if (ETAT === "qr" || ETAT === "verif" || ETAT === "app") { ECHECS++; if (/session close/.test(e.message) && ETAT !== "qr") return couper(raisonClose(e.message)); if (/hors ligne/.test(e.message) && ETAT !== "qr") return couper("Accès arrêté sur le téléphone. Scanne à nouveau le QR code pour revenir."); if (/session|altéré/.test(e.message) || ECHECS >= 2) return couper(ETAT === "qr" ? "" : "Le téléphone ne répond plus (Wi-Fi quitté, accès arrêté ou session refusée). Scanne à nouveau le QR code."); }
      } finally { OCCUPE = false; }
    }
    return {
      demarrer: demarrer, appel: appel, appelSync: appelSync, couper: couper,
      activite: function () { ACT = Date.now(); },
      geler: function (ms) { GELE = Date.now() + ms; },          // essais : simule la veille
      renouvelerMaintenant: function () { if (ETAT === "app") renouveler(); },
      etat: function () { return ETAT; },
      infos: function () { return K && K.crypto ? { renouv: K.crypto.renouv, n: K.crypto.nEnvoi } : null; }
    };
  }
  racine.CanalOrdinateur = { version: "0.3.0", creer: creer };
})(typeof window !== "undefined" ? window : globalThis);
