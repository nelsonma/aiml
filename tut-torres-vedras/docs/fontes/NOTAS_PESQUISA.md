# TUT – Transportes Urbanos de Torres Vedras: research notes (updated 2026-12-04)

## UPDATE (v1.2): real stops and routes from OpenStreetMap
- The OSM API (api.openstreetmap.org) was reachable even though the Overpass mirrors were not. OSM has full
  PTv2 route relations for every TUT line, operator Barraqueiro Oeste, network TUT:
  794 via Arneiros 21018000, 794 via Catefica 21018001, 796 11484122, 797 18611889, 798 18612047,
  799 18612006. Copies are in `docs/fontes/osm/rel_<id>.osm`, fetched with `/api/0.6/relation/<id>/full`.
- Their stop sequences match the stop lists printed in the PDFs.
- `tools/osm_to_tut.py docs/fontes/horarios_pdf.json docs/fontes/osm <out>` builds `tut_data.json`:
  - Platforms with the same name within 180 m become one stop; the terminal platforms of all lines are one stop.
  - The old timing-point ids (TERM, ESMT, …) are kept, so saved favourites still work.
  - PDF offsets are kept exactly. The other stops are interpolated by distance along the route.
  - A simplified route shape is added for the map.
  - Result: 95 stops, all with `approx` false.
- Timing points that are not OSM stop names were matched as follows:
  - "João Pereira" → Bombas da Galp (EN8).
  - "Sarge, Quinta V. d'Amor" → Casal Figueiras (the loop's far end).
  - "Humberto Delgado" → Loja do Cidadão.
  - "Paúl" (796) → Paúl, R. Luís de Camões.
- The approximate-coordinates notes below are superseded.

## Summary
- Official timetables: **FOUND and converted.** The source is the operator's current PDFs (Barraqueiro Oeste).
- `tut_data.json`: 5 lines (794, 796, 797, 798, 799), 6 patterns, 29 stops, 151 trips. `"isSample": false`.
- **Stop coordinates are NOT from OSM. They are rough manual estimates.** Overpass (overpass-api.de)
  was still unreachable even after access was granted: the TLS connection was reset each time
  ("ws_closed_mid_exchange", curl error 35), over ~10 attempts across several minutes. Every stop
  carries `"approx": true`, an extra key that the app ignores because it uses ignoreUnknownKeys.
  Errors could be several hundred metres, possibly ~1 km in outlying villages. **Replace them
  before relying on "nearby stops".**

## Sources (all downloaded 2026-12-04)
- Operator PDF index: https://barraqueiro-oeste.pt/horarios-em-pdf/
  - https://barraqueiro-oeste.pt/wp-content/uploads/2026/10/794.pdf – "794_Catefica - Torres Vedras – TUT - Linha Roxa", **in force since 05 Jan 2026**
  - https://barraqueiro-oeste.pt/wp-content/uploads/2026/10/795.pdf – "795_Praia Azul – Vimeiro – TUT Praia 2026", seasonal **01 Jul–06 Sep 2026 only** (expired; NOT in JSON)
  - https://barraqueiro-oeste.pt/wp-content/uploads/2026/10/796.pdf – "796_Paúl - Torres Vedras – TUT - Linha Verde", **in force since 07 Feb 2026**
  - https://barraqueiro-oeste.pt/wp-content/uploads/2026/10/797.pdf – "797_Sarge - Torres Vedras – TUT - Linha Vermelha", **in force since 01 Jul 2026**
  - https://barraqueiro-oeste.pt/wp-content/uploads/2026/10/798.pdf – "798_Serra da Vila - Torres Vedras – TUT - Linha Amarela", **in force since 07 Feb 2026**
  - https://barraqueiro-oeste.pt/wp-content/uploads/2026/10/799.pdf – "799_Hilarião - Torres Vedras – TUT - Linha Azul", **in force since 07 Feb 2026**
  - All PDF files were created 9 Nov 2026 (PDF metadata). Local copies and pdftotext output are in `dl/`.
- The old FileGet.aspx?FileId=8044/8468/8469 links from search results now return 404 (the site was rebuilt in WordPress).
- Municipality: https://www.cm-tvedras.pt/mobilidade/transportes-publicos says the TUT has "5 percursos:
  linhas azul, amarela, verde, vermelha e branca" and links to the operator.
- Linha Branca news (26 Jun 2025): https://www.cm-tvedras.pt/artigos/detalhes/entrada-em-funcionamento-de-nova-linha-do-tut
  describes Terminal Rodoviário – Catefica, serving EB São Gonçalo, ES Madeira Torres, Fundição de Dois Portos
  parking, EN8 and Catefica. It also links a PDF that was not downloaded:
  http://www.cm-tvedras.pt/assets/upload/paginas/2025/06/26/tut-linha-branca/tut-linha-branca.pdf
  **Interpretation (inferred, high confidence):** the current operator line **794 "Linha Roxa"** (Terminal –
  Catefica, some trips via Arneiros/Louriceira/Orjariça) is the former **Linha Branca**, renamed or extended.
  The municipal page still says "branca". The JSON uses the operator's current name, "Linha Roxa".
- mobilidade-tvedras.pt returned HTTP 500. The moodle.apvm.net copies were not needed.

## What the timetables contain / how it was converted
- Every line is a **loop from Terminal TVD back to Terminal TVD**. Each pattern starts and ends at the
  stop TERM, and the headsign says "circular, volta ao Terminal".
- Each PDF has a table of timing points ("Localidades"). Those are the stops in the JSON. Each PDF also lists
  the full stop sequence (e.g. GNR, Tribunal, Casa Benfica…) without times. **Those intermediate
  stops are NOT in the JSON.** They could be added once OSM or official positions are available, but
  their offsets would have to be interpolated.
- Times were parsed from `pdftotext -layout` by script (`scripts/parse.py`, `scripts/build.py`,
  `scripts/assemble.py`). The 794 table was also checked by eye against the rendered PDF.
  **Offsets are perfectly constant within each pattern for every trip and every day type.**
  Nothing was averaged: the JSON reproduces every cell of the PDFs exactly.
- Day types: each PDF has only "Dias úteis" and "Sábados, Domingos e Feriados". The weekend list
  is therefore used for SATURDAY + SUNDAY + HOLIDAY alike.
- No school-period vs. holiday-period variants appear in these PDFs. One timetable applies all year.
- The app's own Kotlin parser loaded the file (run on a copy of the project in `check_proj/`, nothing under
  /home/user/aiml was changed) with this result: stops=29, lines=5, trips=151. Per line and day type
  (weekday/sat/sun): 794 15/6/6, 796 14/6/6, 797 14/6/6, 798 14/6/6, 799 30/8/8. These counts match the PDFs.

| Line | Pattern (offset in min) | Weekday | Sat/Sun/Hol |
|---|---|---|---|
| 794 Roxa (ex-Branca) | via Arneiros: Terminal 0, Esc. São Gonçalo 3, Pq. Cor. Vítor Alves 4, Pq. Acral 6, João Pereira 8, Arneiros 13, Louriceira 17, Orjariça 18, Rot. Uvas-Catefica 20, Rot. Quinta Prior 21, Esc. Madeira Torres 27, Terminal 30 | 07:00 08:10 12:00 14:00 19:00 | 08:00 13:00 19:00 |
| 794 | direct: … João Pereira 8, Catefica 10, Quinta Prior 11, Madeira Torres 17, Terminal 20 | 07:40 09:00 10:00 11:00 13:00 15:00 16:00 17:00 18:00 20:00 | 10:00 16:00 17:00 |
| 796 Verde | Terminal 0, Varatojo 5, Chagas 15, Paúl 17, Matos Velhos 20, Forte S. Vicente 25, Mercado 30, Terminal 35 | 06:50 07:35 08:20, then hourly at :20 from 09:20 to 19:20 | 08:00 10:00 13:00 16:00 18:00 20:00 |
| 797 Vermelha | Terminal 0, Física 3, SCUT 8, Sarge (Q. Vale d'Amor) 18, Varandas de Arenes 23, Arena Shopping 28, Humberto Delgado 34, Terminal 40 | 06:45 07:30, then hourly at :20 from 08:20 to 19:20 | 08:00 10:00 12:00 14:00 16:00 18:00 |
| 798 Amarela | Terminal 0, Centro de Saúde 10, Barro 15, Serra da Vila 20, Barro 25, Centro de Saúde 30, CAERO 31, Terminal 40 | 06:45 07:30, then hourly at :15 from 08:15 to 19:15 | 07:00 09:00 12:00 15:00 17:00 19:00 |
| 799 Azul | Terminal 0, Humberto Delgado 5, Arena 10, Hilarião 16, Arena 22, Graça 31, Terminal 40 | every 30 min, 06:00–20:30 | 07:00 09:00 11:00 13:00 15:00 17:00 19:00 20:00 |

Colours: 794 #8E24AA (purple/roxa), 796 #43A047, 797 #E53935, 798 #FDD835, 799 #1E88E5.
Fares: the 795 PDF gives a single ticket of €1.30 and a day ticket of €2.80 (2026), and accepts Passe M / M-LX. The municipal page says the Passe M is free within Torres Vedras.
Contact Center: 261 910 380.

## Verified vs. uncertain
- VERIFIED (official PDFs): line numbers, colour names, timing points, all departure times, offsets, day types, validity dates.
- INFERRED: 794 Roxa is the former Linha Branca. The stop names in the JSON are lightly normalised; for example,
  "Fisíca" in the PDF is written "Física", and "Arena" (799) and "Arena Shopping" (797) are treated as the same stop.
  The 799 "Arena" visited twice (outbound and back) is modelled as the same stop.
- UNCERTAIN / APPROXIMATE: **all 29 coordinates** (manual estimates). TERM is assumed to be the Terminal Rodoviário at
  Expotorres (the municipal page says the terminal moved there in 2014).
- MISSING: OSM coordinates; the intermediate (untimed) stops; the 795 summer beach line (seasonal, expired);
  any GTFS (none found).

## Next steps
1. Get coordinates from OSM when Overpass becomes reachable, e.g.
   `rel(39.04,-9.36,39.16,-9.18)[type=route][route=bus][ref~"^79[4-9]$"]; >>; out;`, or
   `node[highway=bus_stop](39.04,-9.32,39.14,-9.20)`, and match them by name. Then drop `"approx"`.
2. Check again about 1 Jan 2027 for new PDFs at barraqueiro-oeste.pt/horarios-em-pdf/.
