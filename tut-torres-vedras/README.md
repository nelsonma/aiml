# TUT Torres Vedras – app Android

App para ajudar a andar nos autocarros dos Transportes Urbanos de Torres Vedras (TUT).

## O que faz

| Ecrã | Funções |
|---|---|
| **Perto** | Usa a localização atual para mostrar as paragens mais próximas, a distância a pé, as linhas e as próximas partidas ("daqui a X min"). A estrela guarda a paragem nos favoritos. |
| **Perguntar** | Responde a perguntas em português, por exemplo:<br>• *"Tenho de estar na escola às 14h"*: diz a que horas tem de estar na paragem, com **duas alternativas mais cedo**<br>• *"Para casa, quando passa o próximo?"*<br>• *"Do Castelo para o Varatojo às 9:30"*<br>Também tem um formulário (de / para / próximo, chegar até, partir às). Qualquer resposta pode ser **guardada como habitual**. |
| **Favoritos** | **Habituais** (um toque mostra os horários), **os meus sítios** (Casa, Escola, Trabalho… ligados a uma paragem e, se quiser, à localização real para contar o tempo a pé) e **paragens favoritas** com as próximas partidas. |
| **Linhas** | Percurso de cada linha e horário por paragem (dias úteis / sábado / domingo e feriado). Importar horários novos. |

O planeador encontra viagens diretas e com **um transbordo** (mínimo 3 min para mudar), inclui o
tempo a pé até à paragem e conhece os feriados nacionais e o municipal (11 de novembro).

> ⚠️ **Os horários incluídos são de exemplo.** Não encontrei um feed público (GTFS) dos TUT.
> Para usar a sério é preciso introduzir as paragens e os horários oficiais. Ver
> [docs/FORMATO_DADOS.md](docs/FORMATO_DADOS.md).

## Estrutura

```
core/   Lógica em Kotlin puro (sem Android), com testes
        Planner.kt          viagens: chegar até X, partir às Y, próximo, transbordos
        Assistant.kt        interpreta as perguntas e escreve as respostas
        TransitData.kt      lê o tut_data.json
        ServiceCalendar.kt  dias úteis / sábado / domingo e feriados
app/    App Android (Kotlin + Jetpack Compose + Material 3)
tools/  make_sample_data.py (dados de exemplo), gtfs_to_tut.py (conversor GTFS)
```

## Compilar

Requisitos: Android Studio (ou Android SDK + JDK 17).

```bash
./gradlew :app:assembleDebug        # APK em app/build/outputs/apk/debug/
./gradlew :core:test                # testes da lógica
CORE_ONLY=1 ./gradlew :core:test    # testes sem Android SDK
```

Ou abra a pasta `tut-torres-vedras` no Android Studio e carregue em ▶.
O GitHub Actions (`.github/workflows/tut-android.yml`) corre os testes e gera o APK em cada push.

Sem Google Play Services: a localização usa o `LocationManager` do Android. minSdk 26 (Android 8).

## Próximos passos possíveis

* Carregar os horários oficiais (e manter atualizados por download).
* Notificação "saia agora" para os habituais; widget no ecrã inicial.
* Mapa com as paragens; transbordos a pé entre paragens próximas.
* Horários escolares / de verão como tipos de dia adicionais.
