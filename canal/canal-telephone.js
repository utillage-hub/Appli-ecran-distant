/* =====================================================================
   Canal chiffré — côté téléphone
   CanalTelephone.creer(options) → canal
     options.appel(op, args, session)   async : opérations de l'application hôte (obligatoire)
     options.confirmer(code, session)   async → true/false : demander à l'utilisateur de comparer
                                        le code à 6 chiffres (obligatoire)
     options.etat(evt, info)            "session" (nouvelle, non confirmée), "connecte",
                                        "fin" (info.raison), "renouvellement"
     options.inactif()                  minutes d'inactivité tolérées côté ordinateur (défaut 5)
     options.revisions()                objet {nom: numéro} renvoyé à chaque ping (synchronisation)
     options.pont                       { objet: () => pont natif, methodes: [...noms synchrones],
                                          asynchrones: { nom: { rappel: "onNative", id: 0 } },
                                          apres(nom, args) } — appels de pont venus de l'ordinateur
     options.hote(session)              ce que l'ordinateur doit charger : { page, titre, pont: { nom,
                                        methodes, asynchrones, telecharger } } (voir web/ordinateur.html)
     options.silence (10 s), options.dureeQR (2 min), options.max (1 session)
   Requêtes de l'ordinateur : canal.traiter(chemin, corps) → réponse JSON
     hello {sid, ua} · poll {sid} · rpc {sid, n, nonce, box}
   Opérations réservées : _ping, _cle (renouvellement), _fin, _pont, _hote
   ===================================================================== */
(function (racine) {
  "use strict";
  var C = racine.CanalCommun;
  var SID = /^[A-Za-z0-9_-]{22}$/, QR = /^MCW1\.([A-Za-z0-9_-]{22})\.([A-Za-z0-9_-]{43})$/;

  function creer(opt) {
    opt = opt || {};
    var SILENCE = opt.silence || 10000, DQR = opt.dureeQR || 120000, MAX = opt.max || 1;
    var actif = false, reseau = true, enAttente = {}, sessions = {}, minuteur = null;
    var etat = function (e, i) { try { if (opt.etat) opt.etat(e, i || {}); } catch (x) { } };

    function fin(sid, raison) {
      var s = sessions[sid]; if (!s) return; delete sessions[sid];
      s.crypto.effacer(); s.fini = true; etat("fin", { session: s, raison: raison || "" });
    }
    function finTout(raison) { Object.keys(sessions).forEach(function (k) { fin(k, raison); }); }
    function tic() {
      var t = Date.now();
      Object.keys(enAttente).forEach(function (k) { if (t - enAttente[k].t > DQR) delete enAttente[k]; });
      Object.keys(sessions).forEach(function (k) { if (t - sessions[k].dernier > SILENCE) fin(k, "L'ordinateur ne répond plus (veille, page fermée ou Wi-Fi)."); });
    }

    async function pont(a) {
      var p = opt.pont, nom = a && a.m, args = (a && a.args) || [];
      if (!p || typeof nom !== "string") throw new Error("pont indisponible");
      var obj = p.objet(); if (!obj || typeof obj[nom] !== "function") throw new Error("méthode inconnue");
      var asy = p.asynchrones && p.asynchrones[nom];
      if (asy) {
        // méthode qui répond plus tard par window[rappel](id, résultat)
        var id = "canal" + Date.now() + Math.random().toString(36).slice(2), rappel = asy.rappel;
        var res = await new Promise(function (ok) {
          var avant = racine[rappel];
          racine[rappel] = function (i, r) { if (i === id) { racine[rappel] = avant; ok(r); } else if (avant) avant(i, r); };
          var a2 = args.slice(); a2[asy.id || 0] = id; obj[nom].apply(obj, a2);
          setTimeout(function () { if (racine[rappel] !== avant) { racine[rappel] = avant; ok(null); } }, 60000);
        });
        if (p.apres) try { p.apres(nom, args); } catch (e) { }
        return res;
      }
      if ((p.methodes || []).indexOf(nom) < 0) throw new Error("méthode refusée");
      var r = obj[nom].apply(obj, args);
      if (p.apres) try { p.apres(nom, args); } catch (e) { }
      return r === undefined ? null : r;
    }

    async function traiter(chemin, b) {
      if (!actif || !reseau) return { err: "hors ligne" };
      b = b && typeof b === "object" ? b : {}; var t = Date.now(), sidOk = typeof b.sid === "string" && SID.test(b.sid);
      if (chemin === "hello") {
        if (!sidOk) return { err: "requête" };
        var L = Object.keys(enAttente); if (L.length >= 5) { L.sort(function (x, y) { return enAttente[x].t - enAttente[y].t; }); delete enAttente[L[0]]; }
        enAttente[b.sid] = { t: t, ua: String(b.ua || "").slice(0, 40) }; return { ok: 1 };
      }
      if (chemin === "poll") {
        if (!sidOk) return { err: "requête" };
        if (sessions[b.sid]) return { state: "paired", pub: C.b64(sessions[b.sid].pub) };
        return enAttente[b.sid] ? { state: "wait" } : { state: "gone" };
      }
      if (chemin !== "rpc") return { err: "requête" };
      var s = sidOk && sessions[b.sid]; if (!s) return { err: "session" };
      var m = s.crypto.ouvrir(b);
      if (!m) { if (++s.mauvais >= 3) fin(s.sid, "Connexion coupée : messages invalides reçus."); return { err: "session" }; }
      s.dernier = t;
      var d = null, err = "", bascule = null;
      try {
        if (m.op === "_ping") d = { state: s.ok ? "ok" : "confirm", inactif: opt.inactif ? opt.inactif() : 5, rev: s.ok && opt.revisions ? opt.revisions() : null, renouv: s.crypto.renouv };
        else if (m.op === "_cle") {
          var pc = C.unb64(m.a && m.a.pub); if (pc.length !== 32) throw new Error("clé invalide");
          var kp = nacl.box.keyPair(); bascule = { dh: nacl.box.before(pc, kp.secretKey), n: m.n }; C.zero(kp.secretKey);
          d = { pub: C.b64(kp.publicKey) };
        } else if (m.op === "_fin") { setTimeout(function () { fin(s.sid, "L'ordinateur s'est déconnecté."); }, 0); d = { ok: 1 }; }
        else if (!s.ok) err = "attente";
        else if (m.op === "_pont") d = await pont(m.a);
        else if (m.op === "_hote") d = opt.hote ? opt.hote(s) : null;
        else { s.nOps++; d = await opt.appel(m.op, m.a, s); }
      } catch (e) { err = (e && e.message) || "erreur"; }
      if (s.fini) return { err: "session" };
      var rep = s.crypto.chiffrer({ d: d === undefined ? null : d, err: err });
      if (bascule) { s.crypto.basculer(bascule.dh, bascule.n + 1); etat("renouvellement", { session: s }); }
      return rep;
    }

    /* Variante synchrone (démonstration dans un navigateur, essais) : seulement _ping, _pont
       vers des méthodes synchrones, et les opérations que l'hôte fournit dans options.appelSync. */
    function traiterSync(chemin, b) {
      if (chemin !== "rpc") throw new Error("synchrone : rpc seulement");
      if (!actif || !reseau) return { err: "hors ligne" };
      b = b && typeof b === "object" ? b : {}; var s = typeof b.sid === "string" && SID.test(b.sid) && sessions[b.sid]; if (!s) return { err: "session" };
      var m = s.crypto.ouvrir(b);
      if (!m) { if (++s.mauvais >= 3) fin(s.sid, "Connexion coupée : messages invalides reçus."); return { err: "session" }; }
      s.dernier = Date.now(); var d = null, err = "", bascule = null;
      try {
        if (m.op === "_ping") d = { state: s.ok ? "ok" : "confirm", inactif: opt.inactif ? opt.inactif() : 5, rev: s.ok && opt.revisions ? opt.revisions() : null, renouv: s.crypto.renouv };
        else if (m.op === "_cle") { var pc = C.unb64(m.a && m.a.pub); if (pc.length !== 32) throw new Error("clé invalide"); var kp = nacl.box.keyPair(); bascule = { dh: nacl.box.before(pc, kp.secretKey), n: m.n }; C.zero(kp.secretKey); d = { pub: C.b64(kp.publicKey) }; }
        else if (!s.ok) err = "attente";
        else if (m.op === "_pont") { var p = opt.pont, nom = m.a && m.a.m, obj = p && p.objet(); if (!obj || (p.methodes || []).indexOf(nom) < 0) throw new Error("méthode refusée"); d = obj[nom].apply(obj, m.a.args || []); if (d === undefined) d = null; if (p.apres) try { p.apres(nom, m.a.args || []); } catch (e) { } }
        else if (opt.appelSync) { s.nOps++; d = opt.appelSync(m.op, m.a, s); }
        else err = "synchrone indisponible";
      } catch (e) { err = (e && e.message) || "erreur"; }
      var rep = s.crypto.chiffrer({ d: d === undefined ? null : d, err: err });
      if (bascule) { s.crypto.basculer(bascule.dh, bascule.n + 1); etat("renouvellement", { session: s }); }
      return rep;
    }

    /* Le téléphone a lu le QR code de l'ordinateur. */
    async function appairer(texte) {
      var r = QR.exec(String(texte || "").trim());
      if (!r) return { ok: false, raison: "Ce n'est pas un QR code de connexion." };
      if (!enAttente[r[1]]) return { ok: false, raison: "Ce QR code ne vient pas de ce téléphone ou a expiré : recharge la page sur l'ordinateur." };
      var ua = enAttente[r[1]].ua; delete enAttente[r[1]];
      var ks = Object.keys(sessions); if (ks.length >= MAX) fin(ks[0], "Ancienne connexion remplacée.");
      var pc = C.unb64(r[2]), kp = nacl.box.keyPair(), cle = nacl.box.before(pc, kp.secretKey); C.zero(kp.secretKey);
      var s = { sid: r[1], pub: kp.publicKey, ua: ua, ok: false, mauvais: 0, nOps: 0, dernier: Date.now(), debut: Date.now(), code: C.code6(cle, pc, kp.publicKey), crypto: new C.Session(cle, "tel") };
      sessions[s.sid] = s; etat("session", { session: s });
      var oui = false; try { oui = await opt.confirmer(s.code, s); } catch (e) { oui = false; }
      if (!sessions[s.sid]) return { ok: false, raison: "Connexion interrompue." };
      if (!oui) { fin(s.sid, "Connexion refusée."); return { ok: false, raison: "Connexion refusée." }; }
      s.ok = true; s.dernier = Date.now(); etat("connecte", { session: s }); return { ok: true, session: s };
    }

    return {
      traiter: traiter, traiterSync: traiterSync, appairer: appairer,
      demarrer: function () { actif = true; reseau = true; enAttente = {}; if (!minuteur) minuteur = setInterval(tic, 2000); },
      arreter: function (raison) { finTout(raison || "Accès depuis l'ordinateur arrêté."); actif = false; enAttente = {}; if (minuteur) { clearInterval(minuteur); minuteur = null; } },
      reseau: function (up) { reseau = !!up; if (!up) finTout("Le téléphone a quitté le Wi-Fi : ordinateur déconnecté."); },
      couper: function (raison) { finTout(raison || "Ordinateur déconnecté."); },
      sessions: function () { return Object.keys(sessions).map(function (k) { return sessions[k]; }); },
      actif: function () { return actif; }, enLigne: function () { return actif && reseau; }
    };
  }
  /* Branchement Android : le pont natif « NBCanal » (CanalPont.java) transmet les requêtes de
     l'ordinateur à window.canalNatif ; les changements de réseau arrivent par window.canalReseau. */
  function android(canal, surReseau) {
    var NBC = racine.NBCanal || null;
    racine.canalNatif = function (id, chemin, corps) {
      var b = null; try { b = JSON.parse(corps); } catch (e) { }
      Promise.resolve().then(function () { return canal.traiter(chemin, b); }).then(function (r) { return r; }, function () { return { err: "hors ligne" }; })
        .then(function (r) { try { NBC.repondre(id, JSON.stringify(r == null ? { err: "vide" } : r)); } catch (e) { } });
    };
    racine.canalReseau = function (up) { if (surReseau) surReseau(!!up); };
    var crochets = function (ip) { return ip && ip.indexOf(":") >= 0 ? "[" + ip + "]" : (ip || ""); };
    return {
      disponible: !!(NBC && NBC.demarrer),
      demarrer: function (port) { if (!NBC) throw new Error("Accès depuis l'ordinateur indisponible dans cette version."); var ip = NBC.demarrer(port || 8790); if (!ip) { var why = ""; try { why = NBC.erreur(); } catch (e) { } throw new Error("Le serveur n'a pas pu démarrer" + (why ? " (" + why + ")" : "") + ". Vérifie que le téléphone est sur le Wi-Fi ou partage sa connexion."); } return crochets(ip); },
      arreter: function () { try { if (NBC) NBC.arreter(); } catch (e) { } },
      adresse: function () { try { return NBC ? crochets(NBC.adresse()) : ""; } catch (e) { return ""; } }
    };
  }
  racine.CanalTelephone = { version: "0.1.1", creer: creer, android: android };
})(typeof window !== "undefined" ? window : globalThis);
