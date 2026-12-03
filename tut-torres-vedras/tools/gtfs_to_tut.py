#!/usr/bin/env python3
"""Converte um feed GTFS (zip) para o formato tut_data.json usado pela app.

Uso:  python3 tools/gtfs_to_tut.py feed_gtfs.zip saida.json [--route-prefix TUT]

- Agrupa viagens com a mesma sequência de paragens e os mesmos tempos relativos num "padrão".
- Usa calendar.txt para decidir o tipo de dia (útil / sábado / domingo-feriado).
  Serviços que só correm em datas de calendar_dates.txt são ignorados.
"""
import csv, io, json, sys, zipfile
from collections import defaultdict

def read(z, name):
    if name not in z.namelist():
        return []
    with z.open(name) as fh:
        return list(csv.DictReader(io.TextIOWrapper(fh, encoding="utf-8-sig")))

def to_min(t):
    h, m, *_ = t.split(":")
    return int(h) * 60 + int(m)

def hhmm(m):
    return f"{m // 60:02d}:{m % 60:02d}"

def main(src, dst, prefix=None):
    z = zipfile.ZipFile(src)
    routes = {r["route_id"]: r for r in read(z, "routes.txt")}
    if prefix:
        routes = {k: v for k, v in routes.items()
                  if (v.get("route_short_name", "") + v.get("route_long_name", "") + k).upper().find(prefix.upper()) >= 0}
    days = {}
    for c in read(z, "calendar.txt"):
        d = []
        if any(c[x] == "1" for x in ("monday", "tuesday", "wednesday", "thursday", "friday")): d.append("WEEKDAY")
        if c["saturday"] == "1": d.append("SATURDAY")
        if c["sunday"] == "1": d.append("SUNDAY")
        days[c["service_id"]] = d
    trips = {t["trip_id"]: t for t in read(z, "trips.txt") if t["route_id"] in routes and t["service_id"] in days}
    st = defaultdict(list)
    for r in read(z, "stop_times.txt"):
        if r["trip_id"] in trips and r.get("departure_time"):
            st[r["trip_id"]].append((int(r["stop_sequence"]), r["stop_id"], to_min(r["departure_time"] or r["arrival_time"])))
    used_stops = set()
    patterns = defaultdict(lambda: defaultdict(set))  # (route, headsign, seq) -> day -> starts
    for tid, rows in st.items():
        rows.sort()
        start = rows[0][2]
        seq = tuple((s, m - start) for _, s, m in rows)
        used_stops.update(s for s, _ in seq)
        t = trips[tid]
        key = (t["route_id"], t.get("trip_headsign") or routes[t["route_id"]].get("route_long_name", ""), seq)
        for d in days[t["service_id"]]:
            patterns[key][d].add(start)
    lines = {}
    for i, ((rid, head, seq), bydays) in enumerate(sorted(patterns.items(), key=lambda kv: kv[0][:2])):
        r = routes[rid]
        line = lines.setdefault(rid, {
            "id": rid, "shortName": r.get("route_short_name") or rid,
            "name": r.get("route_long_name") or r.get("route_short_name") or rid,
            "color": "#" + (r.get("route_color") or "1565C0"), "patterns": []})
        line["patterns"].append({
            "id": f"{rid}-{i}", "headsign": head,
            "stops": [{"stop": s, "offset": o} for s, o in seq],
            "schedules": [{"days": [d], "departures": [hhmm(x) for x in sorted(v)]} for d, v in sorted(bydays.items())],
        })
    stops = [{"id": s["stop_id"], "name": s["stop_name"], "lat": float(s["stop_lat"]), "lon": float(s["stop_lon"])}
             for s in read(z, "stops.txt") if s["stop_id"] in used_stops]
    feed = {"version": "gtfs", "source": f"Convertido de {src}", "isSample": False, "stops": stops, "lines": list(lines.values())}
    with open(dst, "w", encoding="utf-8") as fh:
        json.dump(feed, fh, ensure_ascii=False, indent=1)
    print(f"{len(stops)} paragens, {len(lines)} linhas -> {dst}")

if __name__ == "__main__":
    args = sys.argv[1:]
    prefix = None
    if "--route-prefix" in args:
        i = args.index("--route-prefix"); prefix = args[i + 1]; del args[i:i + 2]
    if len(args) != 2:
        sys.exit(__doc__)
    main(args[0], args[1], prefix)
