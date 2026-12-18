/* Essais du canal hors Android : node tests/essais.js */
"use strict";
const fs = require("fs"), path = require("path"), vm = require("vm");
const R = p => fs.readFileSync(path.join(__dirname, "..", p), "utf8");
globalThis.window = globalThis; globalThis.self = globalThis;
vm.runInThisContext(R("canal/lib/nacl-fast.min.js"));
vm.runInThisContext(R("canal/canal-commun.js")); vm.runInThisContext(R("canal/canal-telephone.js")); vm.runInThisContext(R("canal/canal-ordinateur.js"));
const C = CanalCommun; let ok = 0, ko = 0;
const t = (nom, v, info) => { if (v) { ok++; console.log("  ✓ " + nom); } else { ko++; console.log("  ✗ " + nom + (info ? " — " + info : "")); } };
const dort = ms => new Promise(r => setTimeout(r, ms));

(async () => {
  console.log("Chaînes de clés");
  const rac = nacl.randomBytes(32), A = new C.Session(rac.slice(), "pc"), B = new C.Session(rac.slice(), "tel");
  const m1 = A.chiffrer({ op: "x", v: 1 }), m2 = A.chiffrer({ op: "x", v: 2 }), m3 = A.chiffrer({ op: "x", v: 3 });
  t("message ouvert", (B.ouvrir(m1) || {}).v === 1);
  t("désordre accepté (3 avant 2)", (B.ouvrir(m3) || {}).v === 3 && (B.ouvrir(m2) || {}).v === 2);
  t("rejeu refusé", B.ouvrir(m2) === null && B.ouvrir(m1) === null);
  // plusieurs messages en retard : chacun garde sa clé (bogue des clés partagées, corrigé en 0.2.0)
  const r5 = A.chiffrer({ v: 5 }), r6 = A.chiffrer({ v: 6 }), r7 = A.chiffrer({ v: 7 }), r8 = A.chiffrer({ v: 8 });
  t("trois messages en retard, ouverts dans n'importe quel ordre", (B.ouvrir(r8) || {}).v === 8 && (B.ouvrir(r6) || {}).v === 6 && (B.ouvrir(r5) || {}).v === 5 && (B.ouvrir(r7) || {}).v === 7);
  const r9 = A.chiffrer({ v: 9 }), r10 = A.chiffrer({ v: 10 }), r11 = A.chiffrer({ v: 11 });
  t("un essai raté n'efface pas les clés en attente", (B.ouvrir(r11) || {}).v === 11 && B.ouvrir(r8) === null && (B.ouvrir(r9) || {}).v === 9 && (B.ouvrir(r10) || {}).v === 10);
  const m4 = A.chiffrer({ v: 4 }); const faux = { ...m4, box: m4.box.slice(0, -4) + "AAAA" };
  t("message altéré refusé sans dégât", B.ouvrir(faux) === null && (B.ouvrir(m4) || {}).v === 4);
  const r1 = B.chiffrer({ d: 1 }); t("réponse ouverte", (A.ouvrir(r1) || {}).d === 1);
  const k1 = A.envoi.ck.slice(); A.chiffrer({}); t("clé changée à chaque message", A.envoi.ck.some((x, i) => x !== k1[i]));
  // renouvellement
  const kpa = nacl.box.keyPair(), kpb = nacl.box.keyPair();
  const avant = B.chiffrer({ d: "avant" });
  B.basculer(nacl.box.before(kpa.publicKey, kpb.secretKey), A.nEnvoi + 1); A.basculer(nacl.box.before(kpb.publicKey, kpa.secretKey), B.nEnvoi + 1);
  t("après renouvellement : échange", (B.ouvrir(A.chiffrer({ v: 9 })) || {}).v === 9 && (A.ouvrir(B.chiffrer({ d: 8 })) || {}).d === 8);
  t("message en route avant renouvellement accepté", (A.ouvrir(avant) || {}).d === "avant");
  t("code à 6 chiffres", /^\d{6}$/.test(C.code6(rac, kpa.publicKey, kpb.publicKey)));

  console.log("Poignée de main complète");
  const fichiers = { "a.txt": "bonjour" }; let confirmer = true, evts = [];
  const tel = CanalTelephone.creer({
    confirmer: async () => confirmer, etat: (e, i) => evts.push(e + (i.raison ? ":" + i.raison : "")),
    appel: async (op, a) => { if (op === "somme") return a.x + a.y; throw new Error("inconnu"); },
    appelSync: (op, a) => op === "somme" ? a.x + a.y : null,
    revisions: () => ({ a: fichiers.rev || 0 }), silence: 6000,
    fichier: (c, debut, taille) => { const b = Buffer.from(c === "www/index.html" ? "<html>" + "é".repeat(1000000) + "</html>" : "x"); return { t: b.length, b: b.subarray(debut, debut + taille).toString("base64") }; },
    pont: { objet: () => ({ lire: p => fichiers[p] || "", ecrire: (p, v) => { fichiers[p] = v; return true; }, cacher: () => "x" }), methodes: ["lire", "ecrire"], apres: (m) => { if (m === "ecrire") fichiers.rev = (fichiers.rev || 0) + 1; } }
  });
  tel.demarrer();
  let qr = "", code = "", connecte = false, coupe = "", revs = [], perdre = 0;
  const pc = CanalOrdinateur.creer({
    transport: async (ch, c) => JSON.parse(JSON.stringify(await tel.traiter(ch, JSON.parse(JSON.stringify(c))))),
    transportSync: (ch, c) => { if (perdre > 0) { perdre--; throw new Error("délai dépassé"); } return JSON.parse(JSON.stringify(tel.traiterSync(ch, JSON.parse(JSON.stringify(c))))); },
    surQR: x => { qr = x; }, surCode: c => { code = c; }, surConnecte: () => { connecte = true; }, surCoupe: r => { coupe = r; }, surRevision: r => revs.push(r)
  });
  await pc.demarrer();
  t("QR affiché", /^MCW1\./.test(qr));
  t("QR étranger refusé", !(await tel.appairer("MCW1.AAAAAAAAAAAAAAAAAAAAAA." + "B".repeat(43))).ok);
  const pa = await tel.appairer(qr); await dort(2300);
  t("même code des deux côtés", code && code === tel.sessions()[0].code, code);
  await dort(2100);
  t("connecté après confirmation", connecte && pc.etat() === "app");
  t("appel asynchrone", await pc.appel("somme", { x: 2, y: 3 }) === 5);
  t("pont synchrone (lecture)", pc.appelSync("_pont", { m: "lire", args: ["a.txt"] }) === "bonjour");
  let refuse = false; try { pc.appelSync("_pont", { m: "cacher", args: [] }); } catch (e) { refuse = /refusée/.test(e.message); }
  t("méthode hors liste refusée", refuse);
  pc.appelSync("_pont", { m: "ecrire", args: ["a.txt", "salut"] });
  t("écriture arrivée sur le téléphone", fichiers["a.txt"] === "salut");

  console.log("Gros contenus et fichiers de l'application");
  // envoi : 700 000 caractères en morceaux de 120 000 (aucune requête de plus de 256 Ko)
  const gros = "Z".repeat(700000), id = "essai1"; let tailleMax = 0;
  for (let i = 0, n = Math.ceil(gros.length / 120000); i < n; i++) { const m = { id, i, n, d: gros.slice(i * 120000, (i + 1) * 120000) }; tailleMax = Math.max(tailleMax, JSON.stringify(m).length); pc.appelSync("_morceau", m); }
  pc.appelSync("_pont", { m: "ecrire", args: ["gros.txt", { __morceaux: id }] });
  t("gros envoi reçu entier", fichiers["gros.txt"] === gros && tailleMax < 200000);
  let manque = false; try { pc.appelSync("_pont", { m: "ecrire", args: ["x", { __morceaux: "absent" }] }); } catch (e) { manque = /manquants/.test(e.message); }
  t("morceaux manquants refusés", manque);
  // réception : une réponse de plus de 900 000 caractères arrive en plusieurs suites
  fichiers["lourd.txt"] = "Q".repeat(2000000);
  let r = pc.appelSync("_pont", { m: "lire", args: ["lourd.txt"] });
  let tout = r && r.__morceaux ? [r.premier].concat(Array.from({ length: r.n - 1 }, (_, i) => pc.appelSync("_suite", { id: r.__morceaux, i: i + 1 }))).join("") : r;
  t("grosse réponse découpée puis recollée", r && r.__morceaux && r.n === 3 && tout === fichiers["lourd.txt"]);
  // fichiers de l'application
  const parts = []; let debut = 0, total = 1; while (debut < total) { const f = await pc.appel("_fichier", { chemin: "www/index.html", debut }); total = f.t; const b = Buffer.from(f.b, "base64"); parts.push(b); debut += b.length; }
  t("page de l'appli reçue par le canal, en morceaux", Buffer.concat(parts).toString() === "<html>" + "é".repeat(1000000) + "</html>" && parts.length > 2);
  let interdit = 0; for (const c of ["../secret.json", "www/../donnees/operations.json", "donnees/operations.json", "www/x.exe"]) { try { await pc.appel("_fichier", { chemin: c }); } catch (e) { if (/refusé/.test(e.message)) interdit++; } }
  t("fichiers hors de l'appli refusés", interdit === 4);

  console.log("Appareil, durée, historique");
  await pc.appel("_appareil", { ua: "Mozilla/5.0 (Windows NT 10.0; Win64; x64) Chrome/131.0 Safari/537.36", ecran: "1920×1080", langue: "fr-FR", pirate: "<script>" });
  const ap = tel.sessions()[0].appareil || {};
  t("l'ordinateur s'est décrit (champs connus seulement)", ap.ecran === "1920×1080" && !("pirate" in ap) && CanalTelephone.historique.decrire(ap) === "Chrome 131 · Windows 10/11");
  t("sans limite : pas de temps restant", (await pc.appel("_ping")).reste === null);
  tel.prolonger(1); const p1 = await pc.appel("_ping");
  t("durée : temps restant donné au ping", p1.reste > 50 && p1.reste <= 60, p1.reste);
  await dort(2300); t("prévenu deux minutes avant la fin", evts.some(e => e === "bientot"), evts.join(","));
  tel.prolonger(0); t("prolonger sans limite", (await pc.appel("_ping")).reste === null);
  const h = CanalTelephone.historique, vieux = { debut: Date.now() - 200 * 86400000, fin: Date.now() - 200 * 86400000 }, recent = h.entree(tel.sessions()[0], "essai");
  t("historique : six mois gardés, le reste purgé", h.purger([vieux, recent]).length === 1 && recent.accepte && recent.appareil.ecran === "1920×1080");
  await dort(2200); await dort(2200);
  t("révision signalée à l'ordinateur", revs.length >= 1, JSON.stringify(revs));
  // appels en parallèle : asynchrone en route + synchrone
  const enRoute = pc.appel("somme", { x: 1, y: 1 }); const s2 = pc.appelSync("_pont", { m: "lire", args: ["a.txt"] });
  t("asynchrone et synchrone mêlés", (await enRoute) === 2 && s2 === "salut");
  pc.renouvelerMaintenant();
  t("renouvellement des clés", tel.sessions()[0].crypto.renouv === 1 && pc.infos().renouv === 1);
  t("échanges après renouvellement", await pc.appel("somme", { x: 4, y: 4 }) === 8 && pc.appelSync("_pont", { m: "lire", args: ["a.txt"] }) === "salut");
  console.log("Coupures");
  tel.reseau(false); await dort(4500);
  t("Wi-Fi quitté : session close des deux côtés", !tel.sessions().length && /répond plus|Wi-Fi/.test(coupe), coupe);
  tel.reseau(true); await dort(2500);
  confirmer = false; await tel.appairer(qr); await dort(300);
  t("code refusé : pas de connexion", !tel.sessions().length);
  // 0.4.0 : arrêt depuis le téléphone → l'ordinateur coupe tout de suite (réponse « session close »)
  confirmer = true; connecte = false; qr = ""; pc.couper(""); coupe = "";
  for (let i = 0; i < 30 && !qr; i++) await dort(100);
  await tel.appairer(qr); await dort(3500);
  t("reconnecté", connecte && pc.etat() === "app");
  const t0 = Date.now(); tel.arreter();
  while (!coupe && Date.now() - t0 < 6000) await dort(50);
  t("arrêt par le téléphone : ordinateur coupé en moins de 2 s", !!coupe && Date.now() - t0 < 2000, (Date.now() - t0) + " ms · " + coupe);
  // 0.4.0 : un appel synchrone sans réponse ne coupe pas tout seul
  tel.demarrer(); connecte = false; qr = ""; pc.couper(""); coupe = "";
  for (let i = 0; i < 40 && !qr; i++) await dort(200);
  await tel.appairer(qr); await dort(3500);
  const vraiSync = pc.__ts;
  t("reconnecté (2)", connecte && pc.etat() === "app");
  perdre = 1; let echec = false; try { pc.appelSync("_pont", { m: "lire", args: ["a.txt"] }); } catch (e) { echec = true; }
  await dort(2000);
  t("un appel sans réponse échoue, la connexion reste", echec && pc.etat() === "app" && !coupe, pc.etat() + " " + coupe);
  t("et l'appel suivant passe", pc.appelSync("_pont", { m: "lire", args: ["a.txt"] }) === "salut");
  tel.arreter(0); process.exit(ko ? 1 : 0);
})().then(() => {}, e => { console.log("ERREUR", e); process.exit(1); }).finally(() => console.log(`\n${ok} réussis, ${ko} échoués`));
