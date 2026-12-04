# Formato dos dados (`tut_data.json`)

A app lê os horários de `app/src/main/assets/tut_data.json`. Também é possível importar um
ficheiro novo diretamente no telemóvel (**Linhas › Dados › Importar horários**), sem recompilar.

```json
{
  "version": "2027-01",
  "source": "Horários oficiais TUT, janeiro 2027",
  "isSample": false,
  "stops": [
    { "id": "TERM", "name": "Terminal Rodoviário", "lat": 39.0925, "lon": -9.2615 }
  ],
  "lines": [
    {
      "id": "L1", "shortName": "1", "name": "Circular Centro", "color": "#E53935",
      "patterns": [
        {
          "id": "L1-ida", "headsign": "Circular",
          "stops": [ { "stop": "TERM", "offset": 0 }, { "stop": "P25A", "offset": 3 } ],
          "schedules": [
            { "days": ["WEEKDAY"], "departures": ["07:00", "07:20", "08:05"] },
            { "days": ["SATURDAY"], "every": { "from": "08:00", "to": "14:00", "minutes": 40 } },
            { "days": ["SUNDAY", "HOLIDAY"], "departures": ["10:00"] }
          ]
        }
      ]
    }
  ]
}
```

* **stops** – paragens com coordenadas GPS (graus decimais). Obter no Google Maps / OpenStreetMap.
* **patterns** – um percurso (sentido) de uma linha: a sequência de paragens e `offset`, os minutos
  desde a primeira paragem. Se uma linha tiver variantes (ex.: "via Catefica"), crie um padrão para cada.
* **shape** (opcional) – traçado do padrão, lista de `[lat, lon]`, para desenhar no mapa; cada paragem do
  padrão pode ter `shapeIdx`, o índice do ponto do traçado onde fica.
* **revision** (opcional, no topo) – número da revisão dos dados; um ficheiro descarregado só substitui
  o que vem dentro da app se a revisão não for menor.
* **schedules** – horas de partida **da primeira paragem** do padrão. Use `departures` (lista de horas)
  e/ou `every` (de X a Y a cada N minutos).
* **days** – `WEEKDAY` (dias úteis), `SATURDAY`, `SUNDAY`/`HOLIDAY` (domingos e feriados).
  Os feriados nacionais e o feriado municipal (11 de novembro) usam automaticamente o horário de domingo.

## A partir de GTFS

Se obtiver um feed GTFS (do operador, da Câmara ou do portal dados.gov.pt):

```bash
python3 tools/gtfs_to_tut.py feed.zip app/src/main/assets/tut_data.json
```

## Dados de exemplo

O ficheiro incluído é gerado por `tools/make_sample_data.py` e é **fictício** (os locais existem,
mas as coordenadas são aproximadas e as linhas/horários são inventados). A app mostra um aviso
enquanto `isSample` for `true`.
