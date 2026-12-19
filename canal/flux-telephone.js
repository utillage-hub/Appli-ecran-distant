/* =====================================================================
   Image en direct — côté téléphone
   FluxTelephone.creer(options) → flux, à donner à CanalTelephone.creer({ flux: flux, … })
     options.natif          { fluxRegler(epoque, cleB64, jetonsJSON), fluxArreter(), fluxMesures() }
                            (défaut : NBCanal)
     options.surSpectateurs(n)   combien d'ordinateurs regardent : à afficher en permanence
     options.renouvellement (5 min)
   Une clé de flux pour tous les ordinateurs, distincte des clés de messages : l'image n'est encodée et
   chiffrée qu'une fois. Elle change à chaque arrivée, à chaque départ et toutes les 5 minutes.
   ===================================================================== */
(function (racine) {
  "use strict";
  var C = racine.CanalCommun;
  function creer(opt) {
    opt = opt || {}; var natif = opt.natif || racine.NBCanal, RENOUV = opt.renouvellement || 300000;
    var cle = null, epoque = 0, jetons = {}, depuis = 0, minuteur = null;
    function regler() {
      var L = Object.keys(jetons); C.zero(cle); cle = null;
      if (!L.length) { if (minuteur) { clearInterval(minuteur); minuteur = null; } natif.fluxArreter(); }
      else { cle = nacl.randomBytes(32); epoque++; depuis = Date.now(); natif.fluxRegler(epoque, C.b64(cle), JSON.stringify(L.map(function (k) { return jetons[k]; }))); if (!minuteur) minuteur = setInterval(function () { if (Date.now() - depuis > RENOUV) regler(); }, 5000); }
      try { if (opt.surSpectateurs) opt.surSpectateurs(L.length); } catch (e) { }
    }
    return {
      /* Opération « _flux » du canal, déjà déchiffrée et d'une session confirmée : { a: "ouvrir" | "cle" | "fermer" | "mesures" }. */
      op: function (a, s) {
        var q = a && a.a;
        if (q === "ouvrir") { if (!jetons[s.sid]) { jetons[s.sid] = C.b64(nacl.randomBytes(16)); regler(); } }
        else if (q === "fermer") { if (jetons[s.sid]) { delete jetons[s.sid]; regler(); } return { ok: 1 }; }
        else if (!jetons[s.sid]) throw new Error("flux fermé");
        else if (q === "mesures") { var m = null; try { m = JSON.parse(natif.fluxMesures()); } catch (e) { } return m; }
        else if (q !== "cle") throw new Error("requête");
        return { epoque: epoque, cle: C.b64(cle), jeton: jetons[s.sid], regardent: Object.keys(jetons).length };
      },
      sessionFinie: function (s) { if (jetons[s.sid]) { delete jetons[s.sid]; regler(); } },
      arreter: function () { jetons = {}; regler(); },
      regardent: function () { return Object.keys(jetons).length; }
    };
  }
  racine.FluxTelephone = { creer: creer };
})(typeof window !== "undefined" ? window : globalThis);
