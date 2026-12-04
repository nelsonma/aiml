#!/usr/bin/env python3
"""Gera app/src/main/assets/tut_data.json com dados DE EXEMPLO (fictícios).

Os nomes dos locais existem em Torres Vedras, mas as coordenadas são aproximadas e as
linhas/horários são inventados. Substitua pelos dados oficiais (ver docs/FORMATO_DADOS.md).
"""
import json, pathlib

stops = [
    ("TERM", "Terminal Rodoviário", 39.0925, -9.2615),
    ("CP", "Estação Ferroviária", 39.0948, -9.2648),
    ("P25A", "Praça 25 de Abril", 39.0911, -9.2592),
    ("CAST", "Castelo", 39.0933, -9.2575),
    ("MERC", "Mercado Municipal", 39.0900, -9.2620),
    ("HOSP", "Hospital", 39.0858, -9.2640),
    ("ESHN", "Escola Secundária Henriques Nogueira", 39.0960, -9.2555),
    ("ESMT", "Escola Secundária Madeira Torres", 39.0835, -9.2690),
    ("ARENA", "Arena Shopping", 39.1000, -9.2665),
    ("FORTE", "Forte de São Vicente", 39.1010, -9.2560),
    ("SPED", "São Pedro", 39.0975, -9.2500),
    ("VARA", "Varatojo", 39.0985, -9.2410),
    ("CHOUP", "Choupal", 39.0890, -9.2540),
    ("ARNE", "Arneiros", 39.0790, -9.2560),
    ("CATE", "Catefica", 39.0820, -9.2470),
    ("PISC", "Piscinas Municipais", 39.0870, -9.2700),
    ("EXPO", "Expotorres", 39.0815, -9.2620),
]

def pattern(pid, headsign, seq, schedules):
    return {"id": pid, "headsign": headsign,
            "stops": [{"stop": s, "offset": o} for s, o in seq],
            "schedules": schedules}

def rev(seq):
    total = seq[-1][1]
    return [(s, total - o) for s, o in reversed(seq)]

def sched(weekday, saturday=None, sunday=None):
    out = [{"days": ["WEEKDAY"], "every": weekday}]
    if saturday: out.append({"days": ["SATURDAY"], "every": saturday})
    if sunday: out.append({"days": ["SUNDAY", "HOLIDAY"], "every": sunday})
    return out

def f(a, b, m): return {"from": a, "to": b, "minutes": m}

l1 = [("TERM", 0), ("P25A", 3), ("CAST", 5), ("FORTE", 9), ("ESHN", 12), ("SPED", 15), ("CHOUP", 20), ("MERC", 24), ("TERM", 27)]
l2 = [("TERM", 0), ("MERC", 2), ("HOSP", 6), ("ESMT", 10), ("PISC", 13), ("EXPO", 17)]
l3 = [("CP", 0), ("TERM", 3), ("P25A", 6), ("ESHN", 10), ("SPED", 13), ("VARA", 18)]
l4 = [("TERM", 0), ("MERC", 2), ("CHOUP", 6), ("ARNE", 11), ("CATE", 15)]
l5 = [("CP", 0), ("ARENA", 4), ("FORTE", 8), ("ESHN", 11), ("CAST", 14), ("P25A", 16), ("HOSP", 21), ("ESMT", 25)]

lines = [
    {"id": "L1", "shortName": "1", "name": "Circular Centro (exemplo)", "color": "#E53935",
     "patterns": [pattern("L1-c", "Circular", l1, sched(f("07:00", "20:00", 20), f("08:00", "14:00", 40)))]},
    {"id": "L2", "shortName": "2", "name": "Terminal – Expotorres (exemplo)", "color": "#1E88E5",
     "patterns": [pattern("L2-ida", "Expotorres", l2, sched(f("07:10", "19:40", 30), f("08:10", "13:10", 60))),
                  pattern("L2-volta", "Terminal", rev(l2), sched(f("07:30", "20:00", 30), f("08:30", "13:30", 60)))]},
    {"id": "L3", "shortName": "3", "name": "Estação – Varatojo (exemplo)", "color": "#43A047",
     "patterns": [pattern("L3-ida", "Varatojo", l3, sched(f("07:05", "19:35", 30), f("08:05", "13:05", 60), f("09:05", "12:05", 120))),
                  pattern("L3-volta", "Estação", rev(l3), sched(f("07:25", "19:55", 30), f("08:25", "13:25", 60), f("09:25", "12:25", 120)))]},
    {"id": "L4", "shortName": "4", "name": "Terminal – Catefica (exemplo)", "color": "#FB8C00",
     "patterns": [pattern("L4-ida", "Catefica", l4, sched(f("07:15", "19:15", 45), f("09:15", "12:15", 90))),
                  pattern("L4-volta", "Terminal", rev(l4), sched(f("07:35", "19:35", 45), f("09:35", "12:35", 90)))]},
    {"id": "L5", "shortName": "5", "name": "Estação – Madeira Torres (exemplo)", "color": "#8E24AA",
     "patterns": [pattern("L5-ida", "Madeira Torres", l5, sched(f("07:20", "19:20", 40))),
                  pattern("L5-volta", "Estação", rev(l5), sched(f("07:45", "19:45", 40)))]},
]

feed = {
    "version": "exemplo-2026-12",
    "source": "Dados de exemplo gerados por tools/make_sample_data.py – NÃO são os horários oficiais TUT.",
    "isSample": True,
    "stops": [{"id": i, "name": n, "lat": la, "lon": lo} for i, n, la, lo in stops],
    "lines": lines,
}
out = pathlib.Path(__file__).resolve().parent.parent / "core/src/test/resources/sample_data.json"
out.write_text(json.dumps(feed, ensure_ascii=False, indent=1))
print("escrito", out)
