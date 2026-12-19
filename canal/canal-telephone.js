/* =====================================================================
   Canal chiffré — côté téléphone
   CanalTelephone.creer(options) → canal
     options.appel(op, args, session)   async : opérations de l'application hôte (obligatoire)
     options.confirmer(code, session)   async → true/false, ou {ok, duree} (minutes, 0 = sans limite) :
                                        demander à l'utilisateur de comparer le code à 6 chiffres
     options.etat(evt, info)            "session" (nouvelle, non confirmée), "connecte", "appareil"
                                        (l'ordinateur s'est décrit), "bientot" (info.reste en s),
                                        "fin" (info.raison), "renouvellement", "refus" (info.raison, info.ip)
     options.inactif()                  minutes d'inactivité tolérées côté ordinateur (défaut 5)
     options.revisions()                objet {nom: numéro} renvoyé à chaque ping (synchronisation)
     options.pont                       { objet: () => pont natif, methodes: [...noms synchrones],
                                          asynchrones: { nom: { rappel: "onNative", id: 0 } },
                                          apres(nom, args) } — appels de pont venus de l'ordinateur
     options.hote(session)              ce que l'ordinateur doit charger : { page, titre, pont: { nom,
                                        methodes, asynchrones, telecharger } } (voir web/ordinateur.html)
     options.fichier(chemin, debut, taille) → {t, b} : un morceau (base64) d'un fichier de l'application
                                        (défaut : NBCanal.lireFichier sur Android) — le code de l'appli
                                        passe ainsi par le canal chiffré, jamais en clair
     options.flux                       image en direct (voir flux-telephone.js) : opération « _flux »
     options.silence (10 s), options.dureeQR (2 min), options.max (1 session)
   Requêtes de l'ordinateur : canal.traiter(chemin, corps) → réponse JSON
     hello {sid, ua} · poll {sid} · rpc {sid, n, nonce, box}
   Opérations réservées : _ping, _cle, _fin, _pont, _hote, _fichier, _morceau, _suite, _appareil, _flux
   ===================================================================== */
(function (racine) {
  "use strict";
  var C = racine.CanalCommun;
  var SID = /^[A-Za-z0-9_-]{22}$/, QR = /^MCW1\.([A-Za-z0-9_-]{22})\.([A-Za-z0-9_-]{43})$/;
  /* Gros contenus : découpés en morceaux chiffrés, chacun avec sa clé (le serveur refuse les requêtes
     de plus de 256 Ko). Entrée (ordinateur → téléphone) : _morceau ; sortie : _suite. */
  var MORCEAU = 900000, MAX_ENTREE = 64e6, MAX_IDS = 8, FICHIER = 786432;   // 0.4.0 : morceaux de fichier 4 fois plus gros, 4 fois moins d'allers-retours
  var CHEMIN_OK = /^www\/(?!.*\.\.)(?!.*\/\/)[A-Za-z0-9_\-\/.]+\.(html|js|css|png|svg|woff2?|ttf|webp|jpe?g|json)$/;

  function creer(opt) {
    opt = opt || {};
    var SILENCE = opt.silence || 10000, DQR = opt.dureeQR || 120000, MAX = opt.max || 1;
    var actif = false, reseau = true, enAttente = {}, sessions = {}, minuteur = null, finis = {};   // finis : sessions closes, pour le dire tout de suite à l'ordinateur
    var etat = function (e, i) { try { if (opt.etat) opt.etat(e, i || {}); } catch (x) { } };

    function fin(sid, raison) {
      var s = sessions[sid]; if (!s) return; delete sessions[sid]; finis[sid] = { t: Date.now(), r: String(raison || "").slice(0, 160) };
      s.crypto.effacer(); s.entree = {}; s.sortie = {}; s.fini = true; if (opt.flux) try { opt.flux.sessionFinie(s); } catch (e) { } etat("fin", { session: s, raison: raison || "" });
    }
    function finTout(raison) { Object.keys(sessions).forEach(function (k) { fin(k, raison); }); }
    function tic() {
      var t = Date.now();
      Object.keys(enAttente).forEach(function (k) { if (t - enAttente[k].t > DQR) delete enAttente[k]; });
      Object.keys(finis).forEach(function (k) { if (t - finis[k].t > 60000) delete finis[k]; });
      Object.keys(sessions).forEach(function (k) {
        var x = sessions[k]; if (!x) return;
        if (t - x.dernier > SILENCE) return fin(k, "L'ordinateur ne répond plus (veille, page fermée ou Wi-Fi).");
        if (x.ok && x.finA) {
          if (t >= x.finA) return fin(k, "Durée de connexion écoulée.");
          if (x.finA - t <= 120000 && !x.prevenu) { x.prevenu = true; etat("bientot", { session: x, reste: Math.round((x.finA - t) / 1000) }); }
        }
      });
    }

    /* Remplace les arguments {__morceaux: id} par le texte reçu en morceaux, et découpe une grosse réponse. */
    function assembler(s, args) {
      return args.map(function (x) {
        if (!x || typeof x !== "object" || typeof x.__morceaux !== "string") return x;
        var e = s.entree[x.__morceaux]; delete s.entree[x.__morceaux];
        if (!e || e.recus !== e.n) throw new Error("morceaux manquants");
        s.entreeTaille -= e.taille; var t = e.p.join(""); e.p = null; return t;
      });
    }
    function decouper(s, r) {
      if (typeof r !== "string" || r.length <= MORCEAU) return r;
      var ids = Object.keys(s.sortie); if (ids.length >= MAX_IDS) delete s.sortie[ids[0]];
      var id = Math.random().toString(36).slice(2), n = Math.ceil(r.length / MORCEAU);
      s.sortie[id] = { r: r, n: n, t: Date.now() };
      return { __morceaux: id, n: n, premier: r.slice(0, MORCEAU) };
    }
    function morceauRecu(s, a) {
      a = a || {}; var id = String(a.id || ""), i = +a.i, n = +a.n, d = a.d;
      if (!/^[a-z0-9]{4,24}$/.test(id) || !(n >= 1 && n <= 4096) || !(i >= 0 && i < n) || typeof d !== "string") throw new Error("morceau invalide");
      var e = s.entree[id];
      if (!e) { if (Object.keys(s.entree).length >= MAX_IDS) throw new Error("trop d'envois en cours"); e = s.entree[id] = { n: n, p: new Array(n), recus: 0, taille: 0 }; }
      if (e.n !== n || e.p[i] != null) throw new Error("morceau en double");
      if (s.entreeTaille + d.length > MAX_ENTREE) { delete s.entree[id]; throw new Error("envoi trop gros"); }
      e.p[i] = d; e.recus++; e.taille += d.length; s.entreeTaille += d.length;
      return { ok: e.recus };
    }
    function suite(s, a) {
      var o = s.sortie[a && a.id]; if (!o) throw new Error("suite inconnue");
      var i = +a.i; if (!(i >= 1 && i < o.n)) throw new Error("suite invalide");
      var d = o.r.slice(i * MORCEAU, (i + 1) * MORCEAU); if (i === o.n - 1) delete s.sortie[a.id]; return d;
    }
    function fichier(a) {
      var c = String((a && a.chemin) || "").replace(/^\/+/, ""), debut = Math.max(0, +(a && a.debut) || 0);
      if (!CHEMIN_OK.test(c)) throw new Error("fichier refusé");
      var f = opt.fichier || (racine.NBCanal && racine.NBCanal.lireFichier ? function (ch, de, ta) { return JSON.parse(racine.NBCanal.lireFichier(ch, de, ta) || "null"); } : null);
      if (!f) throw new Error("fichiers indisponibles");
      var r = f(c, debut, FICHIER); if (!r || typeof r.b !== "string") throw new Error("fichier introuvable"); return { t: +r.t || 0, b: r.b };
    }

    /* Ce que l'ordinateur dit de lui-même (chiffré) : seulement des champs connus, texte court. */
    function appareil(a) {
      a = a && typeof a === "object" ? a : {}; var o = {}, txt = function (v, n) { return String(v == null ? "" : v).replace(/[\u0000-\u001f<>]/g, "").slice(0, n || 80); };
      ["ua", "plateforme", "langue", "fuseau", "ecran", "fenetre", "dpr", "coeurs", "memoire", "tactile"].forEach(function (k) { if (a[k] != null && a[k] !== "") o[k] = txt(a[k], k === "ua" ? 240 : 80); });
      return o;
    }

    async function pont(a, s) {
      var p = opt.pont, nom = a && a.m, args = assembler(s, (a && a.args) || []);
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

    async function traiter(chemin, b, ip) {
      b = b && typeof b === "object" ? b : {}; var t = Date.now(), sidOk = typeof b.sid === "string" && SID.test(b.sid);
      if (sidOk && finis[b.sid]) return { err: "session close" + (finis[b.sid].r ? " : " + finis[b.sid].r : "") };
      if (!actif || !reseau) return { err: "hors ligne" };
      if (chemin === "hello") {
        if (!sidOk) return { err: "requête" };
        var L = Object.keys(enAttente); if (L.length >= 5) { L.sort(function (x, y) { return enAttente[x].t - enAttente[y].t; }); delete enAttente[L[0]]; }
        enAttente[b.sid] = { t: t, ua: String(b.ua || "").slice(0, 40), ip: String(ip || "").slice(0, 60) }; return { ok: 1 };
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
        if (m.op === "_ping") d = { state: s.ok ? "ok" : "confirm", inactif: opt.inactif ? opt.inactif() : 5, rev: s.ok && opt.revisions ? opt.revisions() : null, renouv: s.crypto.renouv, reste: s.ok && s.finA ? Math.max(0, Math.round((s.finA - Date.now()) / 1000)) : null };
        else if (m.op === "_cle") {
          var pc = C.unb64(m.a && m.a.pub); if (pc.length !== 32) throw new Error("clé invalide");
          var kp = nacl.box.keyPair(); bascule = { dh: nacl.box.before(pc, kp.secretKey), n: m.n }; C.zero(kp.secretKey);
          d = { pub: C.b64(kp.publicKey) };
        } else if (m.op === "_fin") { setTimeout(function () { fin(s.sid, "L'ordinateur s'est déconnecté."); }, 0); d = { ok: 1 }; }
        else if (!s.ok) err = "attente";
        else if (m.op === "_pont") d = decouper(s, await pont(m.a, s));
        else if (m.op === "_morceau") d = morceauRecu(s, m.a);
        else if (m.op === "_suite") d = suite(s, m.a);
        else if (m.op === "_fichier") d = fichier(m.a);
        else if (m.op === "_appareil") { s.appareil = appareil(m.a); etat("appareil", { session: s }); d = { ok: 1 }; }
        else if (m.op === "_flux") { if (!opt.flux) throw new Error("image en direct indisponible"); d = opt.flux.op(m.a, s); }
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
      b = b && typeof b === "object" ? b : {};
      if (typeof b.sid === "string" && finis[b.sid]) return { err: "session close" + (finis[b.sid].r ? " : " + finis[b.sid].r : "") };
      if (!actif || !reseau) return { err: "hors ligne" };
      var s = typeof b.sid === "string" && SID.test(b.sid) && sessions[b.sid]; if (!s) return { err: "session" };
      var m = s.crypto.ouvrir(b);
      if (!m) { if (++s.mauvais >= 3) fin(s.sid, "Connexion coupée : messages invalides reçus."); return { err: "session" }; }
      s.dernier = Date.now(); var d = null, err = "", bascule = null;
      try {
        if (m.op === "_ping") d = { state: s.ok ? "ok" : "confirm", inactif: opt.inactif ? opt.inactif() : 5, rev: s.ok && opt.revisions ? opt.revisions() : null, renouv: s.crypto.renouv, reste: s.ok && s.finA ? Math.max(0, Math.round((s.finA - Date.now()) / 1000)) : null };
        else if (m.op === "_cle") { var pc = C.unb64(m.a && m.a.pub); if (pc.length !== 32) throw new Error("clé invalide"); var kp = nacl.box.keyPair(); bascule = { dh: nacl.box.before(pc, kp.secretKey), n: m.n }; C.zero(kp.secretKey); d = { pub: C.b64(kp.publicKey) }; }
        else if (!s.ok) err = "attente";
        else if (m.op === "_pont") { var p = opt.pont, nom = m.a && m.a.m, obj = p && p.objet(), ar = assembler(s, m.a.args || []); if (!obj || (p.methodes || []).indexOf(nom) < 0) throw new Error("méthode refusée"); d = obj[nom].apply(obj, ar); if (d === undefined) d = null; if (p.apres) try { p.apres(nom, ar); } catch (e) { } d = decouper(s, d); }
        else if (m.op === "_morceau") d = morceauRecu(s, m.a);
        else if (m.op === "_suite") d = suite(s, m.a);
        else if (m.op === "_fichier") d = fichier(m.a);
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
      if (!enAttente[r[1]]) { etat("refus", { raison: "QR code étranger ou expiré" }); return { ok: false, raison: "Ce QR code ne vient pas de ce téléphone ou a expiré : recharge la page sur l'ordinateur." }; }
      var ua = enAttente[r[1]].ua, ipc = enAttente[r[1]].ip; delete enAttente[r[1]];
      var ks = Object.keys(sessions); if (ks.length >= MAX) fin(ks[0], "Ancienne connexion remplacée.");
      var pc = C.unb64(r[2]), kp = nacl.box.keyPair(), cle = nacl.box.before(pc, kp.secretKey); C.zero(kp.secretKey);
      var s = { sid: r[1], pub: kp.publicKey, ua: ua, ip: ipc, appareil: null, finA: 0, duree: 0, entree: {}, entreeTaille: 0, sortie: {}, ok: false, mauvais: 0, nOps: 0, dernier: Date.now(), debut: Date.now(), code: C.code6(cle, pc, kp.publicKey), crypto: new C.Session(cle, "tel") };
      sessions[s.sid] = s; etat("session", { session: s });
      var oui = false; try { oui = await opt.confirmer(s.code, s); } catch (e) { oui = false; }
      if (!sessions[s.sid]) return { ok: false, raison: "Connexion interrompue." };
      var rep = oui && typeof oui === "object" ? oui : { ok: !!oui, duree: 0 };
      if (!rep.ok) { etat("refus", { raison: "Code refusé sur le téléphone", ip: s.ip, ua: s.ua }); fin(s.sid, "Connexion refusée."); return { ok: false, raison: "Connexion refusée." }; }
      s.ok = true; s.dernier = Date.now(); s.duree = +rep.duree || 0; s.finA = s.duree > 0 ? Date.now() + s.duree * 60000 : 0;
      etat("connecte", { session: s }); return { ok: true, session: s };
    }

    return {
      traiter: traiter, traiterSync: traiterSync, appairer: appairer,
      demarrer: function () { actif = true; reseau = true; enAttente = {}; if (!minuteur) minuteur = setInterval(tic, 2000); },
      arreter: function (raison) { finTout(raison || "Accès depuis l'ordinateur arrêté."); actif = false; enAttente = {}; if (minuteur) { clearInterval(minuteur); minuteur = null; } },
      reseau: function (up) { reseau = !!up; if (!up) finTout("Le téléphone a quitté le Wi-Fi : ordinateur déconnecté."); },
      couper: function (raison) { finTout(raison || "Ordinateur déconnecté."); },
      prolonger: function (minutes) { var n = 0; Object.keys(sessions).forEach(function (k) { var x = sessions[k]; if (x.ok) { x.finA = minutes > 0 ? Math.max(x.finA || Date.now(), Date.now()) + minutes * 60000 : 0; x.duree = minutes > 0 ? (x.duree || 0) + minutes : 0; x.prevenu = false; n++; } }); return n; },
      sessions: function () { return Object.keys(sessions).map(function (k) { return sessions[k]; }); },
      actif: function () { return actif; }, enLigne: function () { return actif && reseau; }
    };
  }
  /* Branchement Android : le pont natif « NBCanal » (CanalPont.java) transmet les requêtes de
     l'ordinateur à window.canalNatif ; les changements de réseau arrivent par window.canalReseau. */
  function android(canal, surReseau) {
    var NBC = racine.NBCanal || null;
    racine.canalNatif = function (id, chemin, corps, ip) {
      var b = null; try { b = JSON.parse(corps); } catch (e) { }
      Promise.resolve().then(function () { return canal.traiter(chemin, b, ip); }).then(function (r) { return r; }, function () { return { err: "hors ligne" }; })
        .then(function (r) { try { NBC.repondre(id, JSON.stringify(r == null ? { err: "vide" } : r)); } catch (e) { } });
    };
    racine.canalReseau = function (up) { if (surReseau) surReseau(!!up); };
    var arretPrevu = null;
    var crochets = function (ip) { return ip && ip.indexOf(":") >= 0 && ip.charAt(0) !== "[" ? "[" + ip + "]" : (ip || ""); };
    return {
      disponible: !!(NBC && NBC.demarrer),
      demarrer: function (port) { if (arretPrevu) { clearTimeout(arretPrevu); arretPrevu = null; } if (!NBC) throw new Error("Accès depuis l'ordinateur indisponible dans cette version."); var ip = NBC.demarrer(port || 8790); if (!ip) { var why = ""; try { why = NBC.erreur(); } catch (e) { } throw new Error("Le serveur n'a pas pu démarrer" + (why ? " (" + why + ")" : "") + ". Vérifie que le téléphone est sur le Wi-Fi ou partage sa connexion."); } return crochets(ip); },
      demarrerSur: function (port, secret, ip) { if (arretPrevu) { clearTimeout(arretPrevu); arretPrevu = null; try { if (NBC) NBC.arreter(); } catch (e) { } } if (!NBC || !NBC.demarrerSur) return this.demarrer(port); var r = NBC.demarrerSur(port || 8790, secret || "", ip || ""); if (!r) { var why = ""; try { why = NBC.erreur(); } catch (e) { } throw new Error("Le serveur n'a pas pu démarrer" + (why ? " (" + why + ")" : "") + ". Vérifie que le téléphone est sur le Wi-Fi ou partage sa connexion."); } return crochets(r); },
      adresses: function () { try { return NBC && NBC.adresses ? JSON.parse(NBC.adresses()).map(function (a) { a.ip = crochets(a.ip); return a; }) : []; } catch (e) { return []; } },
      reseauNom: function () { try { return NBC && NBC.reseauNom ? NBC.reseauNom() : ""; } catch (e) { return ""; } },
      notifier: function (titre, texte) { try { if (NBC && NBC.notifier) NBC.notifier(titre, texte); } catch (e) { } },
      retirerNotification: function () { try { if (NBC && NBC.retirerNotification) NBC.retirerNotification(); } catch (e) { } },
      // 0.4.0 : le serveur reste ouvert 2,5 s de plus pour répondre « session close » à l'ordinateur,
      // qui se déconnecte aussitôt au lieu d'attendre deux pings sans réponse
      arreter: function (delai) {
        try { if (NBC && NBC.retirerNotification) NBC.retirerNotification(); } catch (e) { }
        if (arretPrevu) clearTimeout(arretPrevu);
        var go = function () { arretPrevu = null; try { if (NBC) NBC.arreter(); } catch (e) { } };
        if (delai === 0) go(); else arretPrevu = setTimeout(go, delai || 2500);
      },
      adresse: function () { try { return NBC ? crochets(NBC.adresse()) : ""; } catch (e) { return ""; } }
    };
  }
  /* ---------- Historique des connexions : format commun, l'application le range où elle veut ---------- */
  var historique = {
    /* Une ligne d'historique à partir d'une session terminée (ou d'un refus). */
    entree: function (s, raison, extra) {
      s = s || {}; var o = { debut: s.debut || Date.now(), fin: Date.now(), raison: raison || "", accepte: !!s.ok, ip: s.ip || "", ua: s.ua || "", appareil: s.appareil || null, duree: s.duree || 0, nOps: s.nOps || 0 };
      for (var k in (extra || {})) o[k] = extra[k];
      return o;
    },
    /* Ne garde que les lignes plus récentes que « mois » (6 par défaut), les plus récentes d'abord. */
    purger: function (liste, mois) { var lim = Date.now() - (mois || 6) * 30.44 * 86400000; return (liste || []).filter(function (e) { return e && (e.fin || e.debut) >= lim; }).sort(function (a, b) { return (b.debut || 0) - (a.debut || 0); }); },
    /* « Chrome 131 · Windows 10/11 » à partir de ce que l'ordinateur a envoyé. */
    decrire: function (a, ua) {
      a = a || {}; ua = String(a.ua || ua || ""); var m;
      var nav = (m = /Edg\/(\d+)/.exec(ua)) ? "Edge " + m[1] : (m = /OPR\/(\d+)/.exec(ua)) ? "Opera " + m[1] : (m = /Firefox\/(\d+)/.exec(ua)) ? "Firefox " + m[1] : (m = /Chrome\/(\d+)/.exec(ua)) ? "Chrome " + m[1] : (m = /Version\/(\d+).*Safari/.exec(ua)) ? "Safari " + m[1] : "";
      var sys = /Windows NT 10/.test(ua) ? "Windows 10/11" : /Windows NT 6\.3/.test(ua) ? "Windows 8.1" : /Windows NT 6\.1/.test(ua) ? "Windows 7" : /Windows/.test(ua) ? "Windows" : /CrOS/.test(ua) ? "ChromeOS" : (m = /Android ([\d.]+)/.exec(ua)) ? "Android " + m[1] : /iPhone|iPad/.test(ua) ? "iOS" : /Mac OS X/.test(ua) ? "macOS" : /Linux/.test(ua) ? "Linux" : (a.plateforme || "");
      return [nav, sys].filter(Boolean).join(" · ") || "Appareil inconnu";
    }
  };
  racine.CanalTelephone = { version: "0.5.0", creer: creer, android: android, historique: historique };
})(typeof window !== "undefined" ? window : globalThis);
