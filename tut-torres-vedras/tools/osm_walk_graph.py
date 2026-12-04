#!/usr/bin/env python3
"""Rede pedonal de Torres Vedras (ruas, passeios, caminhos) a partir do OpenStreetMap, para a app calcular
percursos a pé pelas ruas (em vez de linha reta).

Uso: osm_walk_graph.py <pasta_cache> app/src/main/assets/walk_graph.bin

Descarrega a zona das paragens (+ margem) da API do OSM em quadrados (guardados em <pasta_cache>, não vão para o
repositório), fica só com as vias por onde se pode andar a pé e escreve um grafo compacto:

  "TUTW" | u32 versão=1 | u32 N nós | N × (i32 lat·1e6, i32 lon·1e6) | u32 M arestas | M × (u32 a, u32 b, u16 metros·10?)

As arestas guardam o comprimento em decímetros (u16 -> máx. 6,5 km, longe de acontecer: os troços são partidos nos
nós do OSM) e já incluem penalização de vias sem passeio (ex.: estradas nacionais rápidas).
Os nós de grau 2 que estão em linha quase reta são removidos para poupar espaço.
"""
import json, math, os, struct, sys, time, urllib.request
import xml.etree.ElementTree as ET

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
cache, out = sys.argv[1], sys.argv[2]
os.makedirs(cache, exist_ok=True)

data = json.load(open(os.path.join(ROOT, "app/src/main/assets/tut_data.json")))
lats = [s["lat"] for s in data["stops"]]; lons = [s["lon"] for s in data["stops"]]
M = 0.009  # ~1 km de margem
S, N, W, E = min(lats) - M, max(lats) + M, min(lons) - M * 1.3, max(lons) + M * 1.3
STEP = 0.015

# vias pedonais e fator de "custo" (1 = normal; >1 = evitar)
WALK = {
    "footway": 1.0, "pedestrian": 1.0, "path": 1.05, "steps": 1.3, "living_street": 1.0, "residential": 1.0,
    "service": 1.05, "unclassified": 1.0, "tertiary": 1.0, "tertiary_link": 1.0, "secondary": 1.05,
    "secondary_link": 1.05, "primary": 1.1, "primary_link": 1.1, "track": 1.2, "cycleway": 1.1, "corridor": 1.0,
    "road": 1.1, "trunk": 1.8, "trunk_link": 1.6,
}

def tiles():
    la = S
    while la < N:
        lo = W
        while lo < E:
            yield round(lo, 4), round(la, 4), round(min(lo + STEP, E), 4), round(min(la + STEP, N), 4)
            lo += STEP
        la += STEP

nodes, ways = {}, {}
for bb in tiles():
    f = os.path.join(cache, "map_%s_%s_%s_%s.osm" % bb)
    if not os.path.exists(f):
        url = "https://api.openstreetmap.org/api/0.6/map?bbox=%s,%s,%s,%s" % bb
        for attempt in range(4):
            try:
                req = urllib.request.Request(url, headers={"User-Agent": "tut-modo-rota-tools/1.0"})
                body = urllib.request.urlopen(req, timeout=120).read()
                open(f, "wb").write(body); break
            except Exception as e:
                print("  falhou", bb, e, file=sys.stderr); time.sleep(5 * (attempt + 1))
        else:
            sys.exit("não foi possível descarregar " + url)
        time.sleep(1)
    root = ET.parse(f).getroot()
    for n in root.iter("node"):
        nodes[int(n.get("id"))] = (float(n.get("lat")), float(n.get("lon")))
    for w in root.iter("way"):
        tags = {t.get("k"): t.get("v") for t in w.iter("tag")}
        hw = tags.get("highway")
        if hw not in WALK: continue
        if tags.get("foot") in ("no", "private") or tags.get("access") in ("private", "no") and tags.get("foot") not in ("yes", "designated", "permissive"):
            continue
        if tags.get("area") == "yes" and hw != "pedestrian": continue
        cost = WALK[hw]
        if tags.get("sidewalk") in ("both", "left", "right", "separate") and hw in ("trunk", "trunk_link", "primary", "secondary"):
            cost = min(cost, 1.05)
        if tags.get("foot") in ("yes", "designated"): cost = min(cost, 1.05)
        ways[int(w.get("id"))] = ([int(x.get("ref")) for x in w.iter("nd")], cost)
print("nós OSM", len(nodes), "vias pedonais", len(ways))

def dist(a, b):
    (la1, lo1), (la2, lo2) = a, b
    x = math.radians(lo2 - lo1) * math.cos(math.radians((la1 + la2) / 2)); y = math.radians(la2 - la1)
    return 6371000 * math.hypot(x, y)

# arestas entre nós consecutivos
adj = {}
def add(a, b, c):
    if a == b: return
    adj.setdefault(a, {}); adj.setdefault(b, {})
    if b not in adj[a] or adj[a][b] > c: adj[a][b] = c; adj[b][a] = c
for refs, cost in ways.values():
    refs = [r for r in refs if r in nodes]
    for a, b in zip(refs, refs[1:]):
        add(a, b, dist(nodes[a], nodes[b]) * cost)

# só a maior componente ligada (descarta bocados soltos nos limites)
seen, best = set(), []
for s in adj:
    if s in seen: continue
    comp, stack = [], [s]; seen.add(s)
    while stack:
        u = stack.pop(); comp.append(u)
        for v in adj[u]:
            if v not in seen: seen.add(v); stack.append(v)
    if len(comp) > len(best): best = comp
keep = set(best)
adj = {u: {v: c for v, c in nb.items() if v in keep} for u, nb in adj.items() if u in keep}
print("componente principal", len(adj), "nós")

# remove nós de grau 2 quase alinhados (desvio < 3 m) mantendo o comprimento total da aresta
def offline(p, a, b):
    # distância de p ao segmento a-b, em metros (aprox. plana)
    k = math.cos(math.radians(p[0]))
    ax, ay, bx, by, px, py = a[1] * k, a[0], b[1] * k, b[0], p[1] * k, p[0]
    dx, dy = bx - ax, by - ay
    t = 0 if dx == dy == 0 else max(0, min(1, ((px - ax) * dx + (py - ay) * dy) / (dx * dx + dy * dy)))
    return math.hypot(px - ax - t * dx, py - ay - t * dy) * 111320
changed = True
while changed:
    changed = False
    for u in list(adj):
        nb = adj.get(u)
        if nb is None or len(nb) != 2: continue
        a, b = list(nb)
        if b in adj[a]: continue  # evitar arestas paralelas
        if offline(nodes[u], nodes[a], nodes[b]) > 3: continue
        c = nb[a] + nb[b]
        if c >= 6500: continue
        del adj[a][u]; del adj[b][u]; del adj[u]
        adj[a][b] = c; adj[b][a] = c
        changed = True
print("depois de simplificar", len(adj), "nós")

ids = sorted(adj); idx = {u: i for i, u in enumerate(ids)}
edges = [(idx[u], idx[v], c) for u in ids for v, c in adj[u].items() if idx[u] < idx[v]]
with open(out, "wb") as fo:
    fo.write(b"TUTW" + struct.pack("<II", 1, len(ids)))
    for u in ids:
        la, lo = nodes[u]; fo.write(struct.pack("<ii", round(la * 1e6), round(lo * 1e6)))
    fo.write(struct.pack("<I", len(edges)))
    for a, b, c in edges:
        fo.write(struct.pack("<IIH", a, b, min(65535, round(c * 10))))
print("escrito", out, os.path.getsize(out), "bytes;", len(ids), "nós,", len(edges), "arestas; bbox", S, W, N, E)
