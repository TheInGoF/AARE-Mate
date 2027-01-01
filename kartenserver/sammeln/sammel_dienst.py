#!/usr/bin/env python3
# SPDX-FileCopyrightText: 2026 Ingo Fredersdorf
# SPDX-License-Identifier: AGPL-3.0-or-later
"""Sammelstelle des Kartenservers: Ladebewertungen, gefahrenes Tempo und Schild-Korrekturen von Mate.

Navi L-003 / E-010: Ladebewertungen anonym auf dem eigenen Server; E-013: Schild-Korrekturen (L-027) über
dieselbe Schnittstelle. Läuft hinter dem Tor (Geräte-Token prüft das Tor), speichert aber nichts über das
Gerät: kein Token, keine Adresse, nur den Tag (keine Uhrzeit) und den Ort des Laders bzw. Schilds auf
4 Nachkommastellen (etwa 11 m - ein Lader ist ein öffentlicher Ort, eine Fahrt lässt sich daraus nicht lesen).
L-083/L-085: vom gefahrenen Tempo bleiben je Abschnitt (von Kreuzung zu Kreuzung, je Richtung) die Fahrzeiten der letzten
20 Fahrten, ohne Tag, ohne Uhrzeit und ohne Gerät. Gerechnet wird ohne die schnellsten und die langsamsten 10 %,
mindestens aber ohne je eine.

Schnittstelle (hinter dem Tor unter /sammeln/...):
  POST /bewertung  {"lat","lon","kw","netz"?,"sterne"?:1-5,"leistung"?:1-3,"preis"?:1-3,"funktion"?:1-2,"kennung"?}
                   (wie Mate fragt: Leistung 1 wie angegeben, 2 gedrosselt, 3 sehr langsam; Preis 1 günstig,
                   2 angemessen, 3 teuer; Funktion 1 ja, 2 nein; mindestens eins davon)
  GET  /bewertungen            je Lader: Anzahl, Mittel der Sterne, Leistung, Preis, Anteil "funktioniert"
  POST /schild     {"lat","lon","alt":km/h,"neu":km/h,"richtung"?:Grad,"weg"?:OSM-Weg,"kennung"?}
                   (-1 kein Limit, alt 0 auf der Karte nicht bekannt; neu = alt mit Kennung nimmt die Meldung zurück)
  GET  /schilder               alle Meldungen, offene zuerst, darin neueste zuerst
  POST /tempo      {"stuecke":[{"weg":OSM-Weg,"linie":[[lat,lon],…],"limit":km/h,"m":Meter,"teile":[Sekunden,…]},…]}
                   (je Abschnitt von Kreuzung zu Kreuzung die Zeiten seiner gleich langen Teile)
  POST /zeiten     {"wege":[OSM-Weg,…]} -> {"abschnitte":[[weg,lat1,lon1,lat2,lon2,Sekunden,Fahrten],…]}: die berechnete
                   Fahrzeit der Abschnitte dieser Wege, ab 3 Fahrten (für die Ankunftszeit in Mate)
  GET  /gesund                 Lebenszeichen
Webseite (Navi L-028) auf SEITE_PORT (8001, im Compose 8096), Benutzer admin / ADMIN_PASS:
  GET  /                       drei Karten: Ladestationen, gefahrenes Tempo, Schild-Korrekturen
  GET  /daten/bewertungen, /daten/schilder   dieselben Listen für die Seite
  GET  /daten/tempo            Anzahl und Rahmen; mit ?kasten=Süd,West,Nord,Ost die Abschnitte darin
  POST /daten/stand            {"id","stand":"neu"|"erledigt"|"verworfen"}: eine Schild-Meldung abhaken
Nur Standardbibliothek (python:3.12-alpine), Daten in /daten/sammeln.db.
"""
import datetime
import json
import os
import sqlite3
import threading
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer

DB = os.environ.get("DB", "/daten/sammeln.db")
PORT = int(os.environ.get("PORT", "8000"))
SEITE_PORT = int(os.environ.get("SEITE_PORT", "8001"))
ADMIN_PASS = os.environ.get("ADMIN_PASS", "")
MAX_BODY = 4096
# ein Schub gefahrener Abschnitte (L-083) ist größer als eine Bewertung
MAX_TEMPO = 256 * 1024
_lock = threading.Lock()


def verbindung():
    c = sqlite3.connect(DB)
    c.execute("""CREATE TABLE IF NOT EXISTS bewertung (
        lat REAL, lon REAL, kw INTEGER, netz TEXT, sterne INTEGER,
        leistung INTEGER, preis INTEGER, funktion INTEGER, tag TEXT, kennung TEXT UNIQUE)""")
    c.execute("""CREATE TABLE IF NOT EXISTS schild (
        lat REAL, lon REAL, alt INTEGER, neu INTEGER, richtung INTEGER, weg INTEGER, tag TEXT,
        stand TEXT DEFAULT 'neu', kennung TEXT)""")
    # eine Datenbank von vorher kennt die Kennung noch nicht
    if "kennung" not in [z[1] for z in c.execute("PRAGMA table_info(schild)")]:
        c.execute("ALTER TABLE schild ADD COLUMN kennung TEXT")
    c.execute("CREATE UNIQUE INDEX IF NOT EXISTS schild_kennung ON schild (kennung)")
    c.execute("""CREATE TABLE IF NOT EXISTS abschnitt (
        weg INTEGER, lat1 REAL, lon1 REAL, lat2 REAL, lon2 REAL, linie TEXT, grenze INTEGER, meter REAL,
        fahrten TEXT, anzahl INTEGER, PRIMARY KEY (weg, lat1, lon1, lat2, lon2))""")
    return c


def heute():
    return datetime.date.today().isoformat()


def ort(d):
    """Breite und Länge aus der Anfrage, gerundet; ValueError, wenn sie fehlen oder unsinnig sind."""
    lat, lon = float(d["lat"]), float(d["lon"])
    if not (-90 <= lat <= 90 and -180 <= lon <= 180):
        raise ValueError("ort")
    return round(lat, 4), round(lon, 4)


def note(d, k, hoechstens):
    """Eine Stufe 1..[hoechstens], None wo sie fehlt (0 = nicht angegeben, wie in Mate)."""
    v = d.get(k)
    if v is None or v == 0:
        return None
    v = int(v)
    if not 1 <= v <= hoechstens:
        raise ValueError(k)
    return v


def bewertung_speichern(d):
    lat, lon = ort(d)
    kw = int(d.get("kw") or 0)
    netz = (str(d.get("netz") or "")[:40]) or None
    noten = (note(d, "sterne", 5), note(d, "leistung", 3), note(d, "preis", 3), note(d, "funktion", 2))
    if all(n is None for n in noten):
        raise ValueError("leer")
    # die Kennung einer Bewertung (zufällig je Ladevorgang, ohne Bezug zum Gerät): eine spätere Änderung ersetzt sie
    kennung = str(d.get("kennung") or "")[:40] or None
    zeile = (lat, lon, kw, netz) + noten + (heute(), kennung)
    with _lock, verbindung() as c:
        c.execute("INSERT OR REPLACE INTO bewertung VALUES (?,?,?,?,?,?,?,?,?,?)", zeile)


def bewertungen():
    with _lock, verbindung() as c:
        rows = c.execute("""SELECT lat, lon, MAX(kw), MAX(netz), COUNT(*), AVG(sterne), AVG(leistung), AVG(preis),
            AVG(CASE funktion WHEN 1 THEN 1.0 WHEN 2 THEN 0.0 END), MAX(tag) FROM bewertung GROUP BY lat, lon ORDER BY COUNT(*) DESC""").fetchall()
    r1 = lambda v: None if v is None else round(v, 1)
    return [{"lat": a, "lon": b, "kw": kw, "netz": n, "anzahl": cnt, "sterne": r1(s), "leistung": r1(l),
             "preis": r1(p), "funktioniert": None if f is None else round(f, 2), "zuletzt": t} for a, b, kw, n, cnt, s, l, p, f, t in rows]


def grenzwert(v, k):
    """Ein Tempolimit in km/h; -1: kein Limit (Zeichen 282), 0: auf der Karte nicht bekannt."""
    v = int(v)
    if not -1 <= v <= 200:
        raise ValueError(k)
    return v


def schild_speichern(d):
    """Ein Schild, das auf der Karte falsch ist (L-027). Die Kennung (zufällig je Meldung) ersetzt die frühere Fassung;
    neu = alt nimmt die Meldung zurück."""
    lat, lon = ort(d)
    alt, neu = grenzwert(d["alt"], "tempo"), grenzwert(d["neu"], "tempo")
    kennung = str(d.get("kennung") or "")[:40] or None
    if alt == neu and kennung:
        with _lock, verbindung() as c:
            c.execute("DELETE FROM schild WHERE kennung = ? AND stand = 'neu'", (kennung,))
        return
    if alt == neu or neu == 0:
        raise ValueError("tempo")
    richtung = d.get("richtung")
    richtung = None if richtung is None else int(richtung) % 360
    weg = int(d.get("weg") or 0) or None
    with _lock, verbindung() as c:
        c.execute("INSERT OR REPLACE INTO schild (lat, lon, alt, neu, richtung, weg, tag, kennung) VALUES (?,?,?,?,?,?,?,?)",
                  (lat, lon, alt, neu, richtung, weg, heute(), kennung))


def schilder():
    with _lock, verbindung() as c:
        rows = c.execute("SELECT rowid, lat, lon, alt, neu, richtung, weg, tag, stand FROM schild ORDER BY stand != 'neu', rowid DESC").fetchall()
    return [{"id": i, "lat": a, "lon": b, "alt": al, "neu": n, "richtung": r, "weg": w, "tag": t, "stand": s}
            for i, a, b, al, n, r, w, t, s in rows]


def stand_setzen(d):
    """Eine Meldung geprüft: in OSM erledigt, verworfen oder wieder offen."""
    if d["stand"] not in ("neu", "erledigt", "verworfen"):
        raise ValueError("stand")
    with _lock, verbindung() as c:
        if c.execute("UPDATE schild SET stand = ? WHERE rowid = ?", (d["stand"], int(d["id"]))).rowcount != 1:
            raise ValueError("id")


# so viele Fahrten merkt sich ein Abschnitt: danach verdrängt jede neue die älteste (Baustelle vorbei, neues Limit)
GEDAECHTNIS = 20
# der Anteil, der oben und unten wegfällt, und ab wie vielen Fahrten die Zeit für die Ankunft in Mate zählt
WEG_ANTEIL = 0.1
AB_FAHRTEN = 3


def mittel(werte):
    """Das Mittel ohne die schnellsten und die langsamsten 10 %, ab drei Fahrten mindestens ohne je eine: sonst zöge ein
    einziger Stau es bei wenigen Fahrten weit weg. Geht der Anteil nicht auf, zählen die äußersten zum Teil."""
    n = len(werte)
    rand = max(1, n * WEG_ANTEIL) if n >= AB_FAHRTEN else 0
    summe = 0.0
    for i, v in enumerate(sorted(werte)):
        summe += v * max(0.0, min(i + 1, n - rand) - max(i, rand))
    return summe / (n - 2 * rand)


def tempo_speichern(d):
    """Gefahrene Abschnitte (L-083): je Abschnitt Weg, Linie, Limit, Länge und die Zeiten seiner gleich langen Teile - kein Tag,
    kein Gerät. Ganz oder gar nicht, damit ein zweiter Versuch nichts doppelt zählt."""
    neu = []
    for t in d["stuecke"]:
        linie = [(round(float(a), 5), round(float(b), 5)) for a, b in t["linie"]]
        meter, teile = float(t["m"]), [round(float(v), 2) for v in t["teile"]]
        if not 2 <= len(linie) <= 3000 or any(not (-90 <= a <= 90 and -180 <= b <= 180) for a, b in linie):
            raise ValueError("linie")
        # schneller als 360 km/h war niemand
        if not 0 < meter <= 100000 or not 1 <= len(teile) <= 600 or any(not meter / len(teile) / 100 <= v <= 3600 for v in teile):
            raise ValueError("fahrt")
        neu.append(((int(t["weg"]),) + linie[0] + linie[-1], json.dumps(linie, separators=(",", ":")), grenzwert(t["limit"], "limit"), meter, teile))
    if not neu:
        raise ValueError("leer")
    with _lock, verbindung() as c:
        for schluessel, linie, grenze, meter, teile in neu:
            z = c.execute("SELECT fahrten, anzahl FROM abschnitt WHERE weg=? AND lat1=? AND lon1=? AND lat2=? AND lon2=?", schluessel).fetchone()
            # anders unterteilt als vorher: die Straße ist auf der Karte neu, die alten Zeiten passen nicht mehr
            alte = [f for f in json.loads(z[0]) if len(f) == len(teile)] if z else []
            c.execute("INSERT OR REPLACE INTO abschnitt VALUES (?,?,?,?,?,?,?,?,?,?)", schluessel + (linie, grenze, meter,
                      json.dumps((alte + [teile])[-GEDAECHTNIS:], separators=(",", ":")), z[1] + 1 if alte else 1))


def tempo(kasten):
    """Die Abschnitte im Kartenausschnitt (Süd, West, Nord, Ost), höchstens 4000, mit der berechneten Fahrzeit."""
    s, w, n, o = kasten
    with _lock, verbindung() as c:
        rows = c.execute("""SELECT linie, grenze, meter, fahrten, anzahl, weg FROM abschnitt
            WHERE MAX(lat1, lat2) >= ? AND MIN(lat1, lat2) <= ? AND MAX(lon1, lon2) >= ? AND MIN(lon1, lon2) <= ?
            ORDER BY anzahl DESC LIMIT 4000""", (s, n, w, o)).fetchall()
    aus = []
    for l, g, m, fahrten, z, weg in rows:
        f = json.loads(fahrten)
        ganz = [sum(t) for t in f]
        aus.append({"linie": json.loads(l), "limit": g, "m": round(m), "s": round(mittel(ganz), 1), "von": round(min(ganz), 1), "bis": round(max(ganz), 1),
                    "teile": [round(mittel(t), 2) for t in zip(*f)], "anzahl": z, "zaehlt": len(f) >= AB_FAHRTEN, "weg": weg})
    return aus


def tempo_rahmen():
    """Wo überhaupt Abschnitte liegen und wie viele, für den ersten Blick auf die Karte."""
    with _lock, verbindung() as c:
        z = c.execute("SELECT COUNT(*), MIN(lat1), MIN(lon1), MAX(lat1), MAX(lon1) FROM abschnitt").fetchone()
    return {"anzahl": z[0], "rahmen": None if not z[0] else [[z[1], z[2]], [z[3], z[4]]]}


def zeiten(d):
    """Die berechneten Fahrzeiten der Abschnitte auf den Wegen einer Route (L-085), ab drei Fahrten."""
    wege = sorted({int(w) for w in d["wege"]})
    if not 1 <= len(wege) <= 20000:
        raise ValueError("wege")
    aus = []
    with _lock, verbindung() as c:
        for i in range(0, len(wege), 500):
            teil = wege[i:i + 500]
            for *ort_, fahrten in c.execute("SELECT weg, lat1, lon1, lat2, lon2, fahrten FROM abschnitt WHERE weg IN (%s)" % ",".join("?" * len(teil)), teil):
                f = json.loads(fahrten)
                if len(f) >= AB_FAHRTEN:
                    aus.append(ort_ + [round(mittel([sum(t) for t in f]), 1), len(f)])
    return {"abschnitte": aus}


SEITE = """<!DOCTYPE html>
<html lang="de"><head><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1">
<title>Mate – Sammelstelle</title>
<link rel="stylesheet" href="https://unpkg.com/leaflet@1.9.4/dist/leaflet.css">
<script src="https://unpkg.com/leaflet@1.9.4/dist/leaflet.js"></script>
<style>
 body{margin:0;font:15px system-ui,sans-serif;background:#0d1117;color:#f0f6fc;display:flex;flex-direction:column;height:100vh}
 header{display:flex;flex-wrap:wrap;gap:8px;align-items:center;padding:10px 16px;background:#161b22;border-bottom:1px solid #30363d}
 header b{color:#1de9b6;margin-right:12px}
 button,a.t{background:#21262d;color:#f0f6fc;border:1px solid #30363d;border-radius:10px;padding:8px 14px;cursor:pointer;font:inherit;text-decoration:none}
 button.an{background:#0e3b36;border-color:#1de9b6}
 main{flex:1;display:flex;min-height:0}
 #karte{flex:1;min-height:0}
 #liste{width:340px;overflow:auto;background:#161b22;border-left:1px solid #30363d}
 @media(max-width:800px){main{flex-direction:column}#liste{width:auto;height:42%;border-left:0;border-top:1px solid #30363d}}
 .e{padding:10px 14px;border-bottom:1px solid #30363d;cursor:pointer}.e:hover{background:#21262d}
 .k{color:#8b949e;font-size:13px}
 .weg{opacity:.55}
 .tun{display:flex;flex-wrap:wrap;gap:6px;margin-top:8px}.tun button,.tun a.t{padding:5px 10px;font-size:13px;border-radius:8px}
 .leg{background:#161b22e6;color:#f0f6fc;padding:10px 12px;border-radius:10px;border:1px solid #30363d;width:250px}
 .leg div.v{height:12px;border-radius:6px;margin-bottom:4px}.leg div.z{display:flex;justify-content:space-between;font-size:12px}
 .tipp{background:#161b22;color:#f0f6fc;border:1px solid #30363d;border-radius:10px;padding:8px 12px;font:14px/1.45 system-ui,sans-serif;box-shadow:0 4px 16px #0008}.tipp::before{display:none}
 .pf{color:#fff;font-size:22px;line-height:22px;text-align:center;text-shadow:0 0 3px #000,0 0 3px #000}
</style></head><body>
<header><b>Mate · Sammelstelle</b><button id="b_bewertungen">Ladestationen</button><button id="b_tempo">Gefahrenes Tempo</button><button id="b_schilder">Schild-Korrekturen</button><span id="n" class="k"></span></header>
<main><div id="karte"></div><div id="liste"></div></main>
<script>
const karte=L.map('karte',{preferCanvas:true}).setView([51.2,10.4],6);
L.tileLayer('https://tile.openstreetmap.org/{z}/{x}/{y}.png',{maxZoom:19,attribution:'© OpenStreetMap'}).addTo(karte);
const grund=L.layerGroup().addTo(karte), ebene=L.layerGroup().addTo(karte), liste=document.getElementById('liste'), zahl=document.getElementById('n');
const hole=async w=>(await fetch(location.origin+'/daten/'+w,{credentials:'same-origin'})).json();
const farbe=s=>s==null?'#8b949e':s>=4?'#1de9b6':s>=3?'#e3b341':'#f85149';
const stufe=(n,v,t)=>v==null?'':' · '+n+' '+(t[Math.round(v)-1]||'');
const tag=d=>d?d.split('-').reverse().join('.'):'';
const txt=s=>String(s??'').replace(/[&<>"]/g,c=>({'&':'&amp;','<':'&lt;','>':'&gt;','"':'&quot;'}[c]));
const limit=v=>v===-1?'kein Limit':v===0?'unbekannt':v+' km/h';
const eintrag=(kopf,zeile,klick)=>{const e=document.createElement('div'); e.className='e'; e.innerHTML='<div>'+kopf+'</div><div class="k">'+zeile+'</div>';
  e.onclick=klick; liste.appendChild(e); return e;};
let art='';

function bewertungen(daten){
  zahl.textContent=daten.length+' Lader'; const punkte=[];
  for(const d of daten){
    const f=farbe(d.sterne), kopf=(txt(d.netz)||'Lader')+' · '+d.kw+' kW';
    const zeile=(d.sterne!=null?d.sterne+' ★ · ':'')+d.anzahl+(d.anzahl==1?' Bewertung':' Bewertungen')+stufe('Leistung',d.leistung,['wie angegeben','gedrosselt','sehr langsam'])+
      stufe('Preis',d.preis,['günstig','angemessen','teuer'])+(d.funktioniert!=null?' · funktioniert '+Math.round(d.funktioniert*100)+' %':'')+' · zuletzt '+tag(d.zuletzt);
    const m=L.circleMarker([d.lat,d.lon],{radius:8,color:f,fillColor:f,fillOpacity:.8}).bindPopup('<b>'+kopf+'</b><br>'+zeile).addTo(ebene);
    punkte.push([d.lat,d.lon]); eintrag(kopf,zeile,()=>{karte.setView([d.lat,d.lon],15);m.openPopup();});
  }
  return punkte;
}

// Schild-Korrekturen: prüfen, in OpenStreetMap selbst ändern oder als Hinweis melden, abhaken
function schilder(daten){
  const offen=daten.filter(d=>d.stand==='neu').length;
  zahl.textContent=offen+' offen, '+(daten.length-offen)+' geprüft'; const punkte=[];
  for(const d of daten){
    const neu=d.stand==='neu', f=neu?'#e3b341':'#8b949e', kopf=limit(d.alt)+' → '+limit(d.neu), ort=d.lat+'/'+d.lon;
    const zeile=tag(d.tag)+(neu?'':' · '+txt(d.stand))+(d.weg?' · OSM-Weg '+d.weg:'');
    const m=L.circleMarker([d.lat,d.lon],{radius:9,color:f,fillColor:f,fillOpacity:.8}).bindPopup('<b>'+kopf+'</b><br>'+zeile).addTo(ebene);
    // die Fahrtrichtung: das Schild gilt ab hier in diese Richtung
    if(d.richtung!=null) L.marker([d.lat,d.lon],{interactive:false,icon:L.divIcon({className:'',iconSize:[22,22],iconAnchor:[11,11],html:'<div class="pf" style="transform:rotate('+d.richtung+'deg)">↑</div>'})}).addTo(ebene);
    punkte.push([d.lat,d.lon]);
    const e=eintrag(kopf,zeile,()=>{karte.setView([d.lat,d.lon],18);m.openPopup();}); if(!neu) e.classList.add('weg');
    const tun=document.createElement('div'); tun.className='tun'; tun.onclick=x=>x.stopPropagation(); e.appendChild(tun);
    const link=(t,u)=>{const a=document.createElement('a'); a.className='t'; a.textContent=t; a.href=u; a.target='_blank'; a.rel='noopener'; tun.appendChild(a);};
    const knopf=(t,s)=>{const k=document.createElement('button'); k.textContent=t; tun.appendChild(k);
      k.onclick=async()=>{const r=await fetch(location.origin+'/daten/stand',{method:'POST',credentials:'same-origin',headers:{'Content-Type':'application/json'},body:JSON.stringify({id:d.id,stand:s})});
        if(r.ok) lade('schilder',true);};};
    if(neu){
      link('In OSM bearbeiten','https://www.openstreetmap.org/edit?'+(d.weg?'way='+d.weg:'')+'#map=18/'+ort);
      link('Hinweis an OSM','https://www.openstreetmap.org/note/new#map=18/'+ort);
      knopf('erledigt','erledigt'); knopf('verwerfen','verworfen');
    }else knopf('wieder offen','neu');
  }
  return punkte;
}

// Gefahrenes Tempo: Anteil am Limit als Farbe, fließend zwischen den Teilen; jede Richtung auf ihrer Straßenseite.
// Die Maus zeigt den Abschnitt von Kreuzung zu Kreuzung mit seiner berechneten Fahrzeit
const STUFEN=[[.35,[248,81,73]],[.65,[240,136,62]],[.92,[46,204,113]],[1.04,[46,204,113]],[1.11,[150,140,235]],[1.18,[255,79,195]]];
const mix=r=>{let i=1; while(i<STUFEN.length-1&&r>STUFEN[i][0]) i++; const [a,f]=STUFEN[i-1],[b,g]=STUFEN[i], t=Math.min(1,Math.max(0,(r-a)/(b-a)));
  return 'rgb('+f.map((v,k)=>Math.round(v+(g[k]-v)*t)).join(',')+')';};
// ohne Limit gegen die Richtgeschwindigkeit 130
const anteil=(kmh,limit)=>limit===0?null:kmh/(limit===-1?130:limit);
const dauer=s=>s<90?Math.round(s)+' s':Math.floor(Math.round(s)/60)+':'+String(Math.round(s)%60).padStart(2,'0')+' min';
const strecke=m=>m<1000?m+' m':(m/1000).toFixed(1).replace('.',',')+' km';
const fahrten=n=>n+(n===1?' Fahrt':' Fahrten');
const wohin=l=>{const a=l[0],b=l[l.length-1],w=Math.atan2((b[1]-a[1])*Math.cos(a[0]*Math.PI/180),b[0]-a[0])*180/Math.PI;
  return ['Norden','Nordosten','Osten','Südosten','Süden','Südwesten','Westen','Nordwesten'][Math.round((w+360)/45)%8];};
const sagt=d=>'<b>'+dauer(d.s)+'</b> von Kreuzung zu Kreuzung<br>'+strecke(d.m)+' Richtung '+wohin(d.linie)+' · Ø '+Math.round(d.kmh)+' km/h<br>Limit: '+limit(d.limit)+
  (d.limit>0?' (das wären '+dauer(d.m/d.limit*3.6)+')':'')+'<br>'+fahrten(d.anzahl)+(d.anzahl>1?', zwischen '+dauer(d.von)+' und '+dauer(d.bis):'')+
  '<br><span style="opacity:.7">'+(d.zaehlt?'ohne die schnellsten und langsamsten 10 %<br>zählt für die Ankunft':'zählt ab 3 Fahrten für die Ankunft')+'</span>';
// ein Abschnitt in seine gleich langen Teile zerlegt, jeder mit seinem Tempo
function zerlegt(d){
  const c=Math.cos(d.linie[0][0]*Math.PI/180), m=[0];
  for(let i=1;i<d.linie.length;i++) m.push(m[i-1]+Math.hypot(d.linie[i][0]-d.linie[i-1][0],(d.linie[i][1]-d.linie[i-1][1])*c));
  const ganz=m[m.length-1], n=d.teile.length;
  const wo=x=>{let i=1; while(i<m.length-1&&m[i]<x) i++; const t=Math.min(1,Math.max(0,(x-m[i-1])/((m[i]-m[i-1])||1))); return [0,1].map(k=>d.linie[i-1][k]+(d.linie[i][k]-d.linie[i-1][k])*t);};
  return d.teile.map((s,j)=>{const von=ganz*j/n,bis=ganz*(j+1)/n; return {weg:d.weg,r:anteil(d.m/n/s*3.6,d.limit),
    linie:[wo(von)].concat(d.linie.filter((x,i)=>m[i]>von&&m[i]<bis),[wo(bis)])};});
}
const PX=5; let hell=null;
async function tempo(){
  const b=karte.getBounds().pad(.1);
  const daten=await hole('tempo?kasten='+[b.getSouth(),b.getWest(),b.getNorth(),b.getEast()].map(v=>v.toFixed(4)).join(','));
  if(art!=='tempo') return;
  grund.clearLayers(); ebene.clearLayers(); liste.innerHTML=''; hell=null;
  zahl.textContent=daten.length+(daten.length===1?' Abschnitt':' Abschnitte')+' im Ausschnitt';
  const teile=[], k=p=>p[0].toFixed(5)+','+p[1].toFixed(5), ab=new Map(), an=new Map();
  for(const d of daten){ d.kmh=d.m/d.s*3.6; d.r=anteil(d.kmh,d.limit); teile.push(...zerlegt(d)); }
  for(const d of teile){ d.a=k(d.linie[0]); d.e=k(d.linie[d.linie.length-1]);
    if(!ab.has(d.a)) ab.set(d.a,[]); ab.get(d.a).push(d); if(!an.has(d.e)) an.set(d.e,[]); an.get(d.e).push(d); }
  // am Übergang das Mittel mit dem Stück davor bzw. danach (auf demselben Weg, sonst nur wenn es das einzige ist)
  const rand=(d,nach)=>{const l=((nach?ab.get(d.e):an.get(d.a))||[]).filter(x=>x!==d&&x.r!=null&&(nach?x.e!==d.a:x.a!==d.e)); const g=l.filter(x=>x.weg===d.weg);
    const x=g.length?g[0]:l.length===1?l[0]:null; return x?(d.r+x.r)/2:d.r;};
  const breit=karte.getZoom()>=14?7:karte.getZoom()>=11?5:3, rechts=karte.getZoom()>=14?PX:karte.getZoom()>=11?3:1.5;
  // nach rechts versetzt, in Fahrtrichtung gesehen
  const versetzt=l=>{const p=l.map(x=>karte.latLngToLayerPoint(x)); return p.map((x,i)=>{const u=p[Math.max(0,i-1)],v=p[Math.min(p.length-1,i+1)],dx=v.x-u.x,dy=v.y-u.y,l=Math.hypot(dx,dy)||1;
    return L.point(x.x-dy/l*rechts,x.y+dx/l*rechts);});};
  const zurueck=q=>q.map(x=>karte.layerPointToLatLng(x));
  const farbig=[];
  for(const d of teile){
    const q=versetzt(d.linie), len=[0];
    for(let i=1;i<q.length;i++) len.push(len[i-1]+q[i].distanceTo(q[i-1]));
    const ganz=len[len.length-1]; if(ganz<.5) continue;
    const wo=m=>{let i=1; while(i<len.length-1&&len[i]<m) i++; const t=(m-len[i-1])/((len[i]-len[i-1])||1); return L.point(q[i-1].x+(q[i].x-q[i-1].x)*t,q[i-1].y+(q[i].y-q[i-1].y)*t);};
    const r0=d.r==null?null:rand(d,false), r1=d.r==null?null:rand(d,true), n=d.r==null?1:Math.min(12,Math.max(1,Math.ceil(ganz/8)));
    L.polyline(zurueck(q),{color:'#0d1117',weight:breit+3,lineCap:'round',opacity:.45,interactive:false}).addTo(grund);
    for(let j=0;j<n;j++){
      const m0=ganz*j/n,m1=ganz*(j+1)/n,t=(j+.5)/n, r=d.r==null?null:t<.5?r0+(d.r-r0)*t*2:d.r+(r1-d.r)*(t*2-1);
      farbig.push(L.polyline(zurueck([wo(m0)].concat(q.filter((x,i)=>len[i]>m0&&len[i]<m1),[wo(m1)])),{color:r==null?'#8b949e':mix(r),weight:breit,lineCap:'round',interactive:false}));
    }
  }
  // erst alle dunklen Ränder, dann die Farben, zuletzt unsichtbar je Abschnitt, was die Maus trifft
  for(const z of farbig) z.addTo(ebene);
  for(const d of daten){
    const linie=zurueck(versetzt(d.linie)), zeig=an=>{ if(hell) grund.removeLayer(hell); hell=an?L.polyline(linie,{color:'#0d1117',weight:breit+12,lineCap:'butt',interactive:false}).addTo(grund):null; if(hell) hell.bringToBack(); };
    d.zeig=zeig;
    L.polyline(linie,{weight:breit+5,opacity:0}).bindTooltip(sagt(d),{sticky:true,className:'tipp'}).bindPopup(sagt(d)).on('mouseover',()=>zeig(true)).on('mouseout',()=>zeig(false)).addTo(ebene);
  }
  const lahm=daten.filter(d=>d.r!=null&&d.r<.65).sort((a,b)=>a.r-b.r).slice(0,40);
  liste.innerHTML='<div class="e" style="cursor:default"><div>'+(daten.length?'Hier geht es am langsamsten voran':'Hier ist noch nichts gesammelt')+'</div><div class="k">Zeige mit der Maus auf eine Straße (am Handy: tippe darauf): berechnete Fahrzeit von Kreuzung zu Kreuzung, mit Ampeln und Stau, ohne die schnellsten und langsamsten 10 % der Fahrten (mindestens je eine). Ohne Limit zählt die Richtgeschwindigkeit 130.</div></div>';
  for(const d of lahm){ const e=eintrag(dauer(d.s)+' für '+strecke(d.m),'Ø '+Math.round(d.kmh)+' km/h bei '+limit(d.limit)+' · '+fahrten(d.anzahl),()=>karte.setView(d.linie[0],16));
    e.onmouseenter=()=>d.zeig(true); e.onmouseleave=()=>d.zeig(false); }
}
const legende=L.control({position:'bottomleft'});
legende.onAdd=()=>{const d=L.DomUtil.create('div','leg'); d.innerHTML='<div class="v" style="background:linear-gradient(90deg,'+STUFEN.map(s=>s[0]).map(r=>mix(r)+' '+Math.round((r-.35)/.83*100)+'%').join(',')+')"></div><div class="z"><span>langsam</span><span style="margin-left:72px">am Limit</span><span>darüber</span></div>'; return d;};
karte.on('moveend',()=>{if(art==='tempo') tempo();});

async function lade(neu,bleib){
  art=neu; for(const a of ['bewertungen','tempo','schilder']) document.getElementById('b_'+a).className=a===art?'an':'';
  grund.clearLayers(); ebene.clearLayers(); liste.innerHTML=''; zahl.textContent=''; karte.closePopup();
  if(art==='tempo') legende.addTo(karte); else legende.remove();
  const daten=await hole(art); if(art!==neu) return;
  if(art==='tempo'){ if(daten.rahmen) karte.fitBounds(daten.rahmen,{maxZoom:14,padding:[30,30]}); return tempo(); }
  ebene.clearLayers(); liste.innerHTML='';
  const punkte=art==='schilder'?schilder(daten):bewertungen(daten);
  if(punkte.length&&!bleib) karte.fitBounds(punkte,{maxZoom:13,padding:[30,30]});
}
for(const a of ['bewertungen','tempo','schilder']) document.getElementById('b_'+a).onclick=()=>lade(a);
lade('bewertungen');
</script></body></html>"""


class Seite(BaseHTTPRequestHandler):
    """Die Webseite (L-028), mit Passwort: ansehen und Schild-Meldungen abhaken; Annehmen geht nur über das Tor."""
    server_version = "sammeln-seite"

    def senden(self, code, body, typ):
        self.send_response(code)
        self.send_header("Content-Type", typ)
        self.send_header("Content-Length", str(len(body)))
        self.end_headers()
        self.wfile.write(body)

    def erlaubt(self):
        import base64
        kopf = self.headers.get("Authorization", "")
        if ADMIN_PASS and kopf.startswith("Basic "):
            try:
                benutzer, _, pw = base64.b64decode(kopf[6:]).decode().partition(":")
                if benutzer == "admin" and pw == ADMIN_PASS:
                    return True
            except ValueError:
                pass
        self.send_response(401)
        self.send_header("WWW-Authenticate", 'Basic realm="Sammelstelle"')
        self.send_header("Content-Length", "0")
        self.end_headers()
        return False

    def do_GET(self):
        if not self.erlaubt():
            return
        pfad = self.path.split("?")[0]
        if pfad == "/":
            return self.senden(200, SEITE.encode(), "text/html; charset=utf-8")
        if pfad == "/favicon.ico":
            return self.senden(204, b"", "image/x-icon")
        if pfad == "/daten/bewertungen":
            return self.senden(200, json.dumps(bewertungen(), ensure_ascii=False).encode(), "application/json; charset=utf-8")
        if pfad == "/daten/schilder":
            return self.senden(200, json.dumps(schilder(), ensure_ascii=False).encode(), "application/json; charset=utf-8")
        if pfad == "/daten/tempo":
            try:
                kasten = [float(v) for v in self.path.partition("?")[2].removeprefix("kasten=").split(",")] if "?" in self.path else None
                daten = tempo_rahmen() if kasten is None else tempo(kasten)
            except ValueError:
                return self.senden(400, b"", "text/plain")
            return self.senden(200, json.dumps(daten, separators=(",", ":")).encode(), "application/json; charset=utf-8")
        self.senden(404, b"", "text/plain")

    def do_POST(self):
        """Nur der Stand einer Schild-Meldung. Nur als JSON: das kann eine fremde Seite nicht heimlich schicken."""
        if not self.erlaubt():
            return
        n = int(self.headers.get("Content-Length") or 0)
        if self.path != "/daten/stand" or self.headers.get("Content-Type") != "application/json" or not 0 < n <= MAX_BODY:
            return self.senden(400, b"", "text/plain")
        try:
            stand_setzen(json.loads(self.rfile.read(n)))
        except (ValueError, KeyError, TypeError):
            return self.senden(400, b"", "text/plain")
        self.senden(200, b"{}", "application/json; charset=utf-8")

    def log_message(self, fmt, *args):
        pass

class Handler(BaseHTTPRequestHandler):
    server_version = "sammeln"

    def antwort(self, code, daten):
        body = json.dumps(daten, ensure_ascii=False).encode()
        self.send_response(code)
        self.send_header("Content-Type", "application/json; charset=utf-8")
        self.send_header("Content-Length", str(len(body)))
        self.end_headers()
        self.wfile.write(body)

    def do_GET(self):
        pfad = self.path.split("?")[0]
        if pfad == "/gesund":
            return self.antwort(200, {"ok": True})
        if pfad == "/bewertungen":
            return self.antwort(200, bewertungen())
        if pfad == "/schilder":
            return self.antwort(200, schilder())
        self.antwort(404, {"fehler": "unbekannt"})

    def do_POST(self):
        pfad = self.path.split("?")[0]
        n = int(self.headers.get("Content-Length") or 0)
        hoechstens = MAX_TEMPO if pfad in ("/tempo", "/zeiten") else MAX_BODY
        if n <= 0 or n > hoechstens:
            return self.antwort(413 if n > hoechstens else 400, {"fehler": "groesse"})
        try:
            d = json.loads(self.rfile.read(n))
            if not isinstance(d, dict):
                raise ValueError("json")
            if pfad == "/bewertung":
                bewertung_speichern(d)
            elif pfad == "/schild":
                schild_speichern(d)
            elif pfad == "/tempo":
                tempo_speichern(d)
            elif pfad == "/zeiten":
                return self.antwort(200, zeiten(d))
            else:
                return self.antwort(404, {"fehler": "unbekannt"})
        except (ValueError, KeyError, TypeError) as e:
            return self.antwort(400, {"fehler": str(e)})
        self.antwort(201, {"ok": True})

    def log_message(self, fmt, *args):
        # nur Weg und Ergebnis, keine Adressen (das Tor steht davor, die Adresse wäre ohnehin das Tor)
        print("%s %s" % (self.command, args[1] if len(args) > 1 else ""), flush=True)


if __name__ == "__main__":
    os.makedirs(os.path.dirname(DB) or ".", exist_ok=True)
    verbindung().close()
    print("sammeln: Port %d, Seite %d%s, Daten %s" % (PORT, SEITE_PORT, "" if ADMIN_PASS else " (ohne ADMIN_PASS gesperrt)", DB), flush=True)
    threading.Thread(target=ThreadingHTTPServer(("", SEITE_PORT), Seite).serve_forever, daemon=True).start()
    ThreadingHTTPServer(("", PORT), Handler).serve_forever()
