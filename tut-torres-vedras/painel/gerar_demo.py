#!/usr/bin/env python3
"""Dados de DEMONSTRAÇÃO (simulados) para o Painel TUT Modo Rota, e o ficheiro de referência da rede.

Uso: gerar_demo.py <tut_data.json> <pasta_saida>

A rede (linhas, paragens, traçados, horários) é a real, lida de tut_data.json. Tudo o resto é INVENTADO por este
script com números aleatórios de semente fixa, só para mostrar como fica o painel antes de haver viagens medidas:
  - cada troço demora o tempo do horário mais um ruído pequeno; alguns troços "quentes" (escolhidos ao acaso)
    perdem 50 a 160 s nas horas de ponta dos dias úteis (8h, 17h, 18h);
  - o atraso em cada paragem é a soma das perdas dos troços anteriores;
  - a procura por paragem segue pesos aleatórios muito desiguais (cerca de 1 em 6 paragens quase sem uso);
  - a lotação é mais alta às 8h e às 17-18h e baixa a meio do dia e à noite;
  - a atividade diária cresce ao longo de 8 semanas, como num piloto que vai ganhando utilizadores.
Nenhum destes números descreve o serviço real.
"""
import json, math, os, random, sys
from datetime import date, timedelta

src, out = sys.argv[1], sys.argv[2]
os.makedirs(out, exist_ok=True)
d = json.load(open(src))
rnd = random.Random(20261204)
CODE = open(__file__, encoding="utf-8").read()
END = date(2026, 12, 4)
DAYS = ["WEEKDAY", "SATURDAY", "SUNDAY"]
N_DAYS = {"WEEKDAY": 40, "SATURDAY": 8, "SUNDAY": 8}      # dias de cada tipo em 8 semanas

def minutes(t): h, m = t.split(":"); return int(h) * 60 + int(m)

# ---------------------------------------------------------------- rede (real)
def simplify(pts, step):
    return [[round(a, 5), round(b, 5)] for i, (a, b) in enumerate(pts) if i % step == 0 or i == len(pts) - 1]
rede = {
    "stops": [{"id": s["id"], "name": s["name"], "lat": round(s["lat"], 5), "lon": round(s["lon"], 5)} for s in d["stops"]],
    "lines": [{"id": l["id"], "num": l["shortName"], "name": l["name"], "color": l["color"],
               "patterns": [{"id": p["id"], "stops": [s["stop"] for s in p["stops"]], "shape": simplify(p.get("shape", []), 2)}
                            for p in l["patterns"]]} for l in d["lines"]],
}
json.dump(rede, open(os.path.join(out, "rede.json"), "w"), ensure_ascii=False, separators=(",", ":"))

# ---------------------------------------------------------------- simulação
stop_ids = [s["id"] for s in d["stops"]]
weight = {s: rnd.lognormvariate(0, 1.1) for s in stop_ids}
for s in rnd.sample(stop_ids, len(stop_ids) // 6): weight[s] *= 0.03          # paragens quase sem uso
if "TERM" in weight: weight["TERM"] = max(weight.values()) * 2.5               # terminal rodoviário
adoption = 0.35                                                                # parte dos autocarros com alguém da app

trocos, atrasos, paragens, lot, od_count, diario = [], [], {}, {}, {}, {}
def peak(day, hour): return day == "WEEKDAY" and hour in (8, 17, 18)

for line in d["lines"]:
    for p in line["patterns"]:
        stops = p["stops"]
        hot = set(rnd.sample(range(len(stops) - 1), max(2, (len(stops) - 1) // 9)))
        base = [rnd.gauss(4, 9) for _ in stops[:-1]]
        for sch in p["schedules"]:
            for day in DAYS:
                if day not in sch["days"] and not (day == "SUNDAY" and "HOLIDAY" in sch["days"]): continue
                per_hour = {}
                for dep in sch["departures"]: per_hour.setdefault(minutes(dep) // 60, []).append(minutes(dep))
                for hour0, deps in per_hour.items():
                    seen = max(1, round(len(deps) * N_DAYS[day] * adoption * rnd.uniform(0.6, 1.1)))
                    delay = rnd.uniform(0, 45)
                    for i in range(len(stops) - 1):
                        a, b = stops[i], stops[i + 1]
                        hour = (deps[0] + a["offset"]) // 60
                        sched = max(0, (b["offset"] - a["offset"]) * 60)
                        loss = base[i] + rnd.gauss(0, 6) + (rnd.uniform(50, 160) if i in hot and peak(day, hour) else 0) \
                               + (rnd.uniform(10, 40) if i in hot and day == "WEEKDAY" else 0)
                        real = max(20, sched + loss + (25 if sched == 0 else 0))
                        trocos.append({"line_id": line["id"], "from_stop": a["stop"], "to_stop": b["stop"], "day_type": day,
                                       "hour": hour, "buses": seen, "sched_sec": sched, "median_sec": round(real),
                                       "p85_sec": round(real * rnd.uniform(1.15, 1.45)), "dwell_sec": round(rnd.uniform(4, 30))})
                        # paragem de partida do troço
                        on_time = round(seen * max(0.05, min(1, 1 - max(0, delay - 90) / 400)))
                        atrasos.append({"line_id": line["id"], "stop_id": a["stop"], "day_type": day, "hour": hour, "buses": seen,
                                        "delay_sum_sec": round(delay * seen), "median_delay_sec": round(delay * 0.9), "on_time": on_time})
                        w = weight[a["stop"]]
                        k = (line["id"], a["stop"], day, hour)
                        e = paragens.setdefault(k, {"boardings": 0, "alightings": 0, "no_shows": 0, "passes": 0, "stopped": 0})
                        mult = (2.2 if peak(day, hour) else 1.0) * (0.35 if day != "WEEKDAY" else 1)
                        e["boardings"] += sum(1 for _ in range(seen) if rnd.random() < min(0.9, 0.16 * w * mult))
                        e["alightings"] += sum(1 for _ in range(seen) if rnd.random() < min(0.9, 0.15 * w * mult))
                        e["no_shows"] += 1 if rnd.random() < 0.004 * seen else 0
                        e["passes"] += seen
                        e["stopped"] += sum(1 for _ in range(seen) if rnd.random() < min(0.97, 0.12 + 0.5 * w * mult))
                        delay = max(-60, delay + loss)
                    # lotação: uma resposta em cada ~2 viagens
                    hour = hour0
                    for _ in range(max(1, seen // 2)):
                        mean = 3.1 if peak(day, hour) else (1.4 if hour in (10, 11, 14, 15, 20, 21) else 2.1)
                        if day != "WEEKDAY": mean -= 0.5
                        level = min(4, max(1, round(rnd.gauss(mean, 0.8))))
                        lot[(line["id"], day, hour, level)] = lot.get((line["id"], day, hour, level), 0) + 1
                    # origem-destino
                    for _ in range(seen):
                        i = rnd.choices(range(len(stops) - 1), [weight[s["stop"]] for s in stops[:-1]])[0]
                        j = rnd.choices(range(i + 1, len(stops)), [weight[s["stop"]] for s in stops[i + 1:]])[0]
                        if stops[i]["stop"] == stops[j]["stop"]: continue      # linhas circulares: não é uma viagem
                        k = (line["id"], stops[i]["stop"], stops[j]["stop"], day, (deps[0] + stops[i]["offset"]) // 60)
                        od_count[k] = od_count.get(k, 0) + 1

    # atividade por dia (cresce ao longo de 8 semanas)
    per_day = sum(len(s["departures"]) for p in line["patterns"] for s in p["schedules"] if "WEEKDAY" in s["days"])
    for n in range(56):
        day = END - timedelta(days=55 - n)
        kind = "SUNDAY" if day.weekday() == 6 else "SATURDAY" if day.weekday() == 5 else "WEEKDAY"
        ramp = 0.25 + 0.75 * n / 55
        rides = round(per_day * ramp * (1.0 if kind == "WEEKDAY" else 0.25) * rnd.uniform(0.7, 1.2) * 0.9)
        if rides: diario[(day.isoformat(), line["id"], kind)] = {
            "rides": rides, "riders": max(1, round(rides * 0.62)), "boardings": rides, "no_shows": 1 if rnd.random() < 0.05 else 0}

def write(name, rows):
    meta = [{"label": "gerar_demo.py", "value": CODE, "type": "code", "lang": "python"},
            {"label": "Entrada", "value": "tut_data.json (rede e horários reais)"},
            {"label": "Aviso", "value": "Dados simulados: não descrevem o serviço real."}]
    json.dump({"rows": rows, "meta": meta}, open(os.path.join(out, name), "w"), ensure_ascii=False, separators=(",", ":"))
    print(name, len(rows), "linhas", os.path.getsize(os.path.join(out, name)) // 1024, "KB")

write("demo_trocos.json", trocos)
write("demo_atrasos.json", atrasos)
write("demo_paragens.json", [dict(zip(("line_id", "stop_id", "day_type", "hour"), k), **v) for k, v in paragens.items()])
write("demo_lotacao.json", [dict(zip(("line_id", "day_type", "hour", "level"), k), answers=v) for k, v in sorted(lot.items())])
write("demo_od.json", sorted([dict(zip(("line_id", "from_stop", "to_stop", "day_type", "hour"), k), trips=v) for k, v in od_count.items()],
                             key=lambda r: -r["trips"])[:1500])
write("demo_diario.json", [dict(zip(("service_day", "line_id", "day_type"), k), **v) for k, v in sorted(diario.items())])
write("demo_resumo.json", [{"participants": 48, "groups": 3}])
print("rede.json", os.path.getsize(os.path.join(out, "rede.json")) // 1024, "KB")
