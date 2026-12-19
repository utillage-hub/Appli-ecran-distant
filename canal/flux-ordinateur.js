/* =====================================================================
   Image en direct — côté ordinateur
   FluxOrdinateur.creer({ canal, dessiner(jpeg, w, h), pause(oui), surMesure(m), chercher? }) → { demarrer, arreter }
   Demande toujours « la suivante » : si le réseau est lent, des images sautent, il n'y a jamais de retard.
   Une image rejouée, plus ancienne ou altérée est refusée. Rien n'est gardé.
   ===================================================================== */
(function (racine) {
  "use strict";
  var C = racine.CanalCommun, MARQUE = new TextEncoder().encode("ecran-flux-1");
  /* Ouvre un paquet (Uint8Array). cles : { epoque: clé }. Rend null s'il est illisible, { inconnue: époque } si la clé manque. */
  function ouvrir(p, cles, apres) {
    if (p.length < 40 || p[0] !== 69 || p[1] !== 73 || p[2] !== 49) return null;
    var v = new DataView(p.buffer, p.byteOffset, p.length), e = v.getUint32(4), n = v.getUint32(8) * 4294967296 + v.getUint32(12); if (!cles[e]) return { inconnue: e };
    if (!(n > apres)) return null;
    var nonce = new Uint8Array(24); nonce.set(MARQUE); nonce.set(p.subarray(4, 16), 12);
    var c = nacl.secretbox.open(p.subarray(16), nonce, cles[e]); if (!c) return null;
    var w = new DataView(c.buffer, c.byteOffset, c.length); return { n: n, etat: p[3], w: w.getUint16(0), h: w.getUint16(2), t: w.getUint32(4), jpeg: c.subarray(8) };
  }
  function chercherHTTP(jeton, apres, signal) {
    return fetch("flux/" + jeton + "/" + apres, { cache: "no-store", credentials: "omit", signal: signal }).then(function (r) { if (r.status === 204) return null; if (!r.ok) throw new Error("HTTP " + r.status); return r.arrayBuffer().then(function (b) { return new Uint8Array(b); }); });
  }
  function creer(o) {
    var actif = false, cles = {}, jeton = "", n = 0, ctl = null, vus = 0, octets = 0, depuis = 0, altere = 0, sautees = 0, dernierT = 0;
    var chercher = o.chercher || chercherHTTP, dort = function (ms) { return new Promise(function (ok) { setTimeout(ok, ms); }); };
    async function prendreCle(a) { var r = await o.canal.appel("_flux", { a: a }); for (var k in cles) if (+k !== r.epoque) { C.zero(cles[k]); delete cles[k]; } cles[r.epoque] = C.unb64(r.cle); jeton = r.jeton; if (o.surRegardent) o.surRegardent(r.regardent); }
    async function boucle() {
      var rate = 0;
      while (actif) {
        try {
          ctl = typeof AbortController !== "undefined" ? new AbortController() : null; var p = await chercher(jeton, n, ctl ? ctl.signal : undefined); if (!actif) return; rate = 0; if (!p) continue;
          var im = ouvrir(p, cles, n); if (im && im.inconnue !== undefined) { await prendreCle("cle"); continue; }
          if (!im) { if (++altere > 5) { o.canal.couper("Images refusées : elles ne viennent pas du téléphone. Scanne à nouveau le QR code."); return; } await dort(200); continue; }
          altere = 0; if (n && im.n > n + 1) sautees += im.n - n - 1; n = im.n; vus++; octets += p.length; dernierT = im.t; o.pause(im.etat === 1);
          if (im.etat !== 1) { await o.dessiner(im.jpeg, im.w, im.h); o.canal.activite(); }   // le téléphone sert : ce n'est pas un ordinateur oublié
        } catch (e) {
          if (!actif) return; rate++;
          if (/HTTP 404/.test(e.message)) { try { await prendreCle("ouvrir"); continue; } catch (x) { /* le canal dira s'il est coupé */ } }
          await dort(Math.min(1500, 150 * rate));
        }
      }
    }
    return {
      demarrer: async function () { if (actif) return; actif = true; depuis = Date.now(); await prendreCle("ouvrir"); boucle(); },
      arreter: function () { actif = false; if (ctl) ctl.abort(); for (var k in cles) C.zero(cles[k]); cles = {}; jeton = ""; },
      /* Cadence réellement affichée depuis le dernier appel. */
      mesure: function () { var s = Math.max(.001, (Date.now() - depuis) / 1000), m = { ips: vus / s, ko: vus ? octets / vus / 1000 : 0, debit: octets * 8 / s / 1e6, sautees: sautees }; vus = octets = sautees = 0; depuis = Date.now(); return m; }
    };
  }
  racine.FluxOrdinateur = { creer: creer, ouvrir: ouvrir };
})(typeof window !== "undefined" ? window : globalThis);
