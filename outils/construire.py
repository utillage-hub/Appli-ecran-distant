#!/usr/bin/env python3
"""Fabrique les deux fichiers que les applications recopient :
   dist/canal-telephone.js    (tweetnacl + jsQR + canal commun + côté téléphone)
   dist/canal-ordinateur.html (page servie à l'ordinateur, tout en un)"""
import pathlib
R = pathlib.Path(__file__).resolve().parent.parent
V = (R / "VERSION").read_text().strip()
lib = lambda n: (R / "canal" / "lib" / n).read_text()
src = lambda n: (R / "canal" / n).read_text()
NACL, QR, JSQR = lib("nacl-fast.min.js"), lib("qrcode.js"), lib("jsQR.min.js")
for t in (NACL, QR, JSQR, src("canal-commun.js"), src("canal-telephone.js"), src("canal-ordinateur.js"), src("flux-telephone.js"), src("flux-ordinateur.js")):
    assert "</script" not in t.lower()
tel = f"/* Appli-ecran-distant · canal chiffré · côté téléphone · VERSION_CANAL {V}\n   tweetnacl (domaine public), jsQR (Apache-2.0) inclus */\n" + "\n".join([NACL, JSQR, src("canal-commun.js"), src("canal-telephone.js"), src("flux-telephone.js")]) + f"\nwindow.VERSION_CANAL = {V!r};\n"
(R / "dist" / "canal-telephone.js").write_text(tel)
page = (R / "web" / "ordinateur.html").read_text()
page = page.replace("/*__NACL__*/", NACL).replace("/*__QR__*/", QR).replace("/*__CANAL_COMMUN__*/", src("canal-commun.js")).replace("/*__CANAL_ORDINATEUR__*/", src("canal-ordinateur.js")).replace("/*__FLUX_ORDINATEUR__*/", src("flux-ordinateur.js"))
page = page.replace("<title>", f"<!-- Appli-ecran-distant · canal chiffré · page de l'ordinateur · VERSION_CANAL {V} · tweetnacl (domaine public), qrcode-generator (MIT) -->\n<title>", 1)
(R / "dist" / "canal-ordinateur.html").write_text(page)
print("dist/canal-telephone.js", len(tel), "· dist/canal-ordinateur.html", len(page), "· version", V)
