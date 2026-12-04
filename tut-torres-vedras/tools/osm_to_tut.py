#!/usr/bin/env python3
"""Rebuild tut_data.json with real stop positions and routes from OpenStreetMap.

Input:
  - the current tut_data.json (official PDF timetables: timing points, offsets, schedules)
  - OSM route relations of the TUT lines, downloaded with
      curl https://api.openstreetmap.org/api/0.6/relation/<id>/full -o rel_<id>.osm
Output:
  - tut_data.json where every stop of every route (in OSM order) is present with its
    real position, the official timing points keep their PDF offsets, the other stops
    get offsets interpolated by distance along the real route, and each pattern has
    a simplified "shape" for drawing on the map.

Usage: osm_to_tut.py docs/fontes/horarios_pdf.json docs/fontes/osm app/src/main/assets/tut_data.json
(horarios_pdf.json = timing points only, as read from the PDFs; the output must not be fed back in)
"""
import json, math, re, sys, unicodedata
import xml.etree.ElementTree as ET

# OSM relation per pattern id of the current data
PATTERN_REL = {
    "794-1": 21018000, "794-2": 21018001,
    "796-1": 11484122, "797-1": 18611889, "798-1": 18612047, "799-1": 18612006,
}

# Old timing-point stop id -> (OSM node of the platform used for it, display name).
# Ids are kept so favourites, routines and history saved in the app keep working.
TIMING = {
    "TERM": (None, "Terminal Rodoviário"),
    "ESGON": (12474429650, "Escola São Gonçalo"),
    "PQVALV": (13958102585, "Parque Coronel Vítor Alves"),
    "ACRAL": (12487407224, "Acral"),
    "JPEREIRA": (13931570354, "João Pereira (Bombas da Galp, EN8)"),
    "ARNEIROS": (13958102573, "Arneiros"),
    "LOURIC": (13958102578, "Louriceira (R. Principal x R. do Cerrado)"),
    "ORJARICA": (13958102569, "Orjariça"),
    "CATEFICA": (13958102572, "Catefica (Rotunda das Uvas)"),
    "QPRIOR": (13958102580, "Rotunda da Quinta do Prior"),
    "ESMT": (12476177770, "Escola Secundária Madeira Torres"),
    "VARAT": (12487407217, "Varatojo (R. Liberdade, n.º 16)"),
    "CHAGAS": (7797522961, "Paúl – Chagas"),
    "PAUL": (6181645762, "Paúl – R. Luís de Camões"),
    "MATOSV": (7797522960, "Matos Velhos"),
    "FORTE": (7797522962, "Forte de São Vicente"),
    "MERCADO": (7797522965, "Mercado Municipal"),
    "FISICA": (9577497736, "Física"),
    "SCUT": (7797522964, "SCUT (R. Heitor Bernardes Botado)"),
    "SARGE": (13967130021, "Sarge – Quinta Vale d'Amor (Casal Figueiras)"),
    "VARENES": (12474429626, "Varandas de Arenes"),
    "ARENA": (9577461493, "Arena Shopping"),
    "HDELG": (12476177792, "Av. Humberto Delgado (Loja do Cidadão)"),
    "CSAUDE": (12476177789, "Centro de Saúde"),
    "BARRO": (4575486099, "Barro (Escola Primária)"),
    "SERRAV": (12487407220, "Serra da Vila (Escola Primária)"),
    "CAERO": (3008430793, "CAERO / Cenfim"),
    "HILAR": (12474429614, "Hilarião (R. Evaristo Silva)"),
    "GRACA": (12474429645, "Graça (Praça 25 de Abril)"),
}

# Which occurrence of a timing stop in the OSM sequence a PDF timing point is
# (loops pass some stops twice): pattern -> list of (stop id, occurrence index)
# in PDF order. Default occurrence is the next one after the previous timing point.
NAME_FIX = {
    "Fisica": "Física", "Santos Bernades": "Santos Bernardes",
    "Caero, Cenfim": "CAERO / Cenfim", "Apeci": "APECI", "Clinica": "Clínica", "n.°": "n.º",
    "EN 9 - Choupal - Junto ao Cruz. Rua das Linhas de Torres (Choupal)": "Choupal (EN9, cruz. R. Linhas de Torres)",
    "EN 8, Vale Terminus, Cruz. C/ Vale Terminus": "Vale Terminus (EN8)",
    "Sarge, EN 115-2, Lar": "Sarge, Lar (EN115-2)",
    "Sarge, EN 115-2, X Ordasqueira": "Sarge, cruz. Ordasqueira (EN115-2)",
    "Sarge, EN 115-2, Quinta Sol": "Sarge, Quinta do Sol (EN115-2)",
    "Casal Figueiras, EN 115-2": "Casal Figueiras (EN115-2)",
}
# platforms with the same name that are really different stops: OSM node -> name
NODE_NAME = {
    3634268456: "Paúl, R. Rio do Vale (poente)",
    7797522968: "Paúl, R. Rio do Vale (nascente)", 3634268455: "Paúl, R. Rio do Vale (nascente)",
}
SKIP_NODES = {12516358072}  # unnamed platform, not in the official stop list
GROUP_M = 180  # platforms with the same name closer than this are one stop


def hav(a, b):
    R = 6371000.0
    la1, lo1, la2, lo2 = map(math.radians, (a[0], a[1], b[0], b[1]))
    h = math.sin((la2 - la1) / 2) ** 2 + math.cos(la1) * math.cos(la2) * math.sin((lo2 - lo1) / 2) ** 2
    return 2 * R * math.asin(math.sqrt(h))


def norm(s):
    s = unicodedata.normalize("NFD", s.lower())
    return "".join(c for c in s if unicodedata.category(c) != "Mn")


def slug(s):
    return re.sub(r"[^A-Z0-9]+", "", norm(s).upper())[:10] or "STOP"


def fix_name(n):
    for a, b in NAME_FIX.items():
        n = n.replace(a, b) if a in n else n
    return n


def load_rel(path, rid):
    root = ET.parse(path).getroot()
    nodes = {int(n.get("id")): (float(n.get("lat")), float(n.get("lon")),
                                {t.get("k"): t.get("v") for t in n.findall("tag")}) for n in root.iter("node")}
    ways = {int(w.get("id")): [int(nd.get("ref")) for nd in w.findall("nd")] for w in root.iter("way")}
    rel = next(r for r in root.iter("relation") if r.get("id") == str(rid))
    platforms, wayseq = [], []
    for m in rel.findall("member"):
        if m.get("type") == "node" and m.get("role", "").startswith("platform"):
            platforms.append(int(m.get("ref")))
        elif m.get("type") == "way" and m.get("role", "") in ("", "forward", "backward"):
            wayseq.append(int(m.get("ref")))
    # chain ways into one polyline
    line = []
    for i, wid in enumerate(wayseq):
        pts = ways[wid]
        if not line:
            if i + 1 < len(wayseq):
                nxt = ways[wayseq[i + 1]]
                if pts[0] in (nxt[0], nxt[-1]):
                    pts = pts[::-1]
            line = list(pts)
            continue
        if pts[0] == line[-1]:
            line += pts[1:]
        elif pts[-1] == line[-1]:
            line += pts[::-1][1:]
        else:  # gap: join to the nearer end
            a, b = nodes[pts[0]], nodes[pts[-1]]
            end = nodes[line[-1]]
            if hav(end, b) < hav(end, a):
                pts = pts[::-1]
            line += pts
    poly = [(nodes[n][0], nodes[n][1]) for n in line]
    return nodes, platforms, poly


def along(poly, cum, p, start_idx):
    """Distance along the polyline of the projection of p, searching forward from start_idx."""
    best = (1e18, start_idx, 0.0)
    for i in range(start_idx, len(poly) - 1):
        a, b = poly[i], poly[i + 1]
        # local planar projection
        kx = math.cos(math.radians(a[0])) * 111320.0
        ky = 110540.0
        ax, ay = 0.0, 0.0
        bx, by = (b[1] - a[1]) * kx, (b[0] - a[0]) * ky
        px, py = (p[1] - a[1]) * kx, (p[0] - a[0]) * ky
        L2 = bx * bx + by * by
        t = 0.0 if L2 == 0 else max(0.0, min(1.0, (px * bx + py * by) / L2))
        d = math.hypot(px - t * bx, py - t * by)
        if d < best[0] - 1e-6:
            best = (d, i, t)
        # take the first good match: once the route moves away from it, stop
        # (out-and-back roads would otherwise match the way back)
        if best[0] < 35 and d > best[0] + 80:
            break
    d, i, t = best
    return cum[i] + t * (cum[i + 1] - cum[i]), i


def simplify(poly, tol=6.0):
    """Douglas-Peucker in metres."""
    if len(poly) < 3:
        return poly
    kx = math.cos(math.radians(poly[0][0])) * 111320.0
    ky = 110540.0
    pts = [(p[1] * kx, p[0] * ky) for p in poly]
    keep = [False] * len(poly)
    keep[0] = keep[-1] = True
    stack = [(0, len(poly) - 1)]
    while stack:
        s, e = stack.pop()
        ax, ay = pts[s]
        bx, by = pts[e]
        dx, dy = bx - ax, by - ay
        L = math.hypot(dx, dy)
        idx, dmax = -1, tol
        for i in range(s + 1, e):
            px, py = pts[i]
            d = abs(dy * px - dx * py + bx * ay - by * ax) / L if L else math.hypot(px - ax, py - ay)
            if d > dmax:
                idx, dmax = i, d
        if idx >= 0:
            keep[idx] = True
            stack += [(s, idx), (idx, e)]
    return [p for p, k in zip(poly, keep) if k]


def main(cur_path, rel_dir, out_path):
    cur = json.load(open(cur_path, encoding="utf-8"))
    rels = {pid: load_rel(f"{rel_dir}/rel_{rid}.osm", rid) for pid, rid in PATTERN_REL.items()}
    allnodes = {}
    for nodes, _, _ in rels.values():
        allnodes.update(nodes)

    # ---- group platforms into stops
    used = set()
    for _, plats, _ in rels.values():
        used.update(p for p in plats if p not in SKIP_NODES)
    node_to_stop, stops = {}, {}
    timing_node = {nid: sid for sid, (nid, _) in TIMING.items() if nid}
    # terminal: all TUT terminal platforms
    term = [n for n in used if "Terminal" in (allnodes[n][2].get("name") or "")]
    groups = [("TERM", term)]
    rest = sorted(n for n in used if n not in term)
    assigned = set(term)
    for n in rest:
        if n in assigned:
            continue
        name = NODE_NAME.get(n) or allnodes[n][2].get("name") or ""
        g = [n]
        assigned.add(n)
        for m in rest:
            if m in assigned:
                continue
            if (NODE_NAME.get(m) or allnodes[m][2].get("name") or "") == name and any(
                    hav(allnodes[m][:2], allnodes[x][:2]) <= GROUP_M for x in g):
                g.append(m)
                assigned.add(m)
        groups.append((None, g))
    taken_ids = set()
    for sid, g in groups:
        if sid is None:
            hits = [timing_node[x] for x in g if x in timing_node]
            sid = hits[0] if hits else None
        lat = sum(allnodes[x][0] for x in g) / len(g)
        lon = sum(allnodes[x][1] for x in g) / len(g)
        if sid in TIMING:
            name = TIMING[sid][1]
        else:
            name = fix_name(NODE_NAME.get(g[0]) or allnodes[g[0]][2].get("name") or "Paragem")
        if sid is None:
            base = slug(name)
            sid, k = base, 2
            while sid in taken_ids or sid in TIMING:
                sid, k = f"{base}{k}", k + 1
        taken_ids.add(sid)
        stops[sid] = {"id": sid, "name": name, "lat": round(lat, 6), "lon": round(lon, 6), "osm": sorted(g)}
        for x in g:
            node_to_stop[x] = sid
    # same display name for different stops: add the street/position hint
    by_name = {}
    for s in stops.values():
        by_name.setdefault(s["name"], []).append(s)
    for name, ss in by_name.items():
        if len(ss) > 1:
            ss.sort(key=lambda s: (s["lat"], s["lon"]))
            for i, s in enumerate(ss):
                s["name"] = f"{name} ({i + 1})"

    # ---- patterns
    lines_out = []
    for line in cur["lines"]:
        pats = []
        for p in line["patterns"]:
            nodes, plats, poly = rels[p["id"]]
            cum = [0.0]
            for a, b in zip(poly, poly[1:]):
                cum.append(cum[-1] + hav(a, b))
            seq = [x for x in plats if x not in SKIP_NODES]
            # distance along the route for every platform, in order
            dist, idx = [], 0
            for x in seq:
                d, idx = along(poly, cum, allnodes[x][:2], idx)
                dist.append(d)
            dist[-1] = max(dist[-1], cum[-1]) if seq[-1] == seq[0] else dist[-1]
            sids = [node_to_stop[x] for x in seq]
            # anchor PDF timing points onto the sequence, in order
            anchors, j = {}, 0
            for ps in p["stops"]:
                sid, off = ps["stop"], ps["offset"]
                k = j
                while k < len(sids) and sids[k] != sid:
                    k += 1
                if k == len(sids):
                    raise SystemExit(f"{p['id']}: timing point {sid} not found after index {j} in {sids}")
                anchors[k] = off
                j = k + 1
            # last stop of a loop = terminal at the final offset
            ks = sorted(anchors)
            offs = []
            for i in range(len(sids)):
                if i in anchors:
                    offs.append(anchors[i]); continue
                a = max((k for k in ks if k < i), default=None)
                b = min((k for k in ks if k > i), default=None)
                if a is None or b is None:
                    raise SystemExit(f"{p['id']}: stop {sids[i]} outside timing points")
                span = dist[b] - dist[a]
                f = 0.5 if span <= 0 else (dist[i] - dist[a]) / span
                f = min(1.0, max(0.0, f))
                offs.append(anchors[a] + f * (anchors[b] - anchors[a]))
            # integer minutes, non-decreasing
            ints, last = [], 0
            for o in offs:
                v = max(last, int(round(o)))
                ints.append(v); last = v
            stops_out = []
            for sid, o in zip(sids, ints):
                if stops_out and stops_out[-1]["stop"] == sid:
                    continue  # two platforms of the same stop in a row
                stops_out.append({"stop": sid, "offset": o})
            simp = simplify(poly)
            scum = [0.0]
            for a, b in zip(simp, simp[1:]):
                scum.append(scum[-1] + hav(a, b))
            si = 0
            for so in stops_out:
                st = stops[so["stop"]]
                _, i = along(simp, scum, (st["lat"], st["lon"]), si)
                if i + 1 < len(simp) and hav(simp[i + 1], (st["lat"], st["lon"])) < hav(simp[i], (st["lat"], st["lon"])):
                    i += 1
                si = max(si, i)
                so["shapeIdx"] = si
            stops_out[-1]["shapeIdx"] = len(simp) - 1 if stops_out[-1]["stop"] == stops_out[0]["stop"] else stops_out[-1]["shapeIdx"]
            shape = [[round(a, 5), round(b, 5)] for a, b in simp]
            pats.append({**{k: v for k, v in p.items() if k != "stops"}, "stops": stops_out, "shape": shape})
        lines_out.append({**line, "patterns": pats})

    out = {
        "version": cur["version"].split(" (")[0] + " (horários: PDFs Barraqueiro Oeste; paragens e percursos: OpenStreetMap)",
        "source": ("Horários oficiais TUT (PDF Barraqueiro Oeste, https://barraqueiro-oeste.pt/horarios-em-pdf/). "
                   "Paragens, ordem e traçado dos percursos: OpenStreetMap (© contribuidores OpenStreetMap, ODbL), "
                   "relações " + ", ".join(str(r) for r in PATTERN_REL.values()) + ". "
                   "Horas das paragens sem hora no PDF calculadas pela distância ao longo do percurso."),
        "isSample": False,
        "revision": cur.get("revision", 1) + 1,
        "stops": [{k: v for k, v in s.items() if k != "osm"} for s in sorted(stops.values(), key=lambda s: s["name"])],
        "lines": lines_out,
    }
    json.dump(out, open(out_path, "w", encoding="utf-8"), ensure_ascii=False, indent=1)
    print(len(out["stops"]), "stops")
    for l in lines_out:
        for p in l["patterns"]:
            print(p["id"], len(p["stops"]), "stops,", len(p["shape"]), "shape pts")


if __name__ == "__main__":
    main(*sys.argv[1:4])
