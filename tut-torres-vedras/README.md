# TUT Torres Vedras – app Android

App para ajudar a andar nos autocarros dos Transportes Urbanos de Torres Vedras (TUT).

## O que faz

| Ecrã | Funções |
|---|---|
| **Perto** | Usa a localização atual para mostrar as paragens mais próximas, a distância a pé, as linhas e as próximas partidas ("daqui a X min"). A estrela guarda a paragem nos favoritos. |
| **Favoritos** | **Habituais** (um toque mostra os horários), **os meus sítios** (Casa, Escola, Trabalho… ligados a uma paragem e, se quiser, à localização real para contar o tempo a pé) e **paragens favoritas** com as próximas partidas. |
| **Linhas** | Percurso de cada linha e horário por paragem (dias úteis / sábado / domingo e feriado). Importar horários novos. |

O planeador encontra viagens diretas e com **um transbordo** (mínimo 3 min para mudar), inclui o
tempo a pé até à paragem e conhece os feriados nacionais e o municipal (11 de novembro).

> **Horários:** a app inclui os horários oficiais das linhas TUT 794 (Roxa – Catefica), 796 (Verde – Paúl),
> 797 (Vermelha – Sarge), 798 (Amarela – Serra da Vila) e 799 (Azul – Hilarião), tirados dos PDFs da
> Barraqueiro Oeste (https://barraqueiro-oeste.pt/horarios-em-pdf/) em 4 de dezembro de 2026. Fontes e
> notas em [docs/fontes/NOTAS_PESQUISA.md](docs/fontes/NOTAS_PESQUISA.md).
> **Paragens e percursos reais** (desde a versão 1.2): as 95 paragens das 5 linhas, a ordem por que o
> autocarro passa e o traçado pelas ruas vêm das relações de rota do OpenStreetMap (© contribuidores
> OpenStreetMap, ODbL; cópias em `docs/fontes/osm/`). As paragens com hora no PDF mantêm essa hora; nas
> outras a hora é calculada pela distância ao longo do percurso (`tools/osm_to_tut.py`). Quando os horários mudarem, gere um novo `tut_data.json` ([formato](docs/FORMATO_DADOS.md)) e
> importe-o em **Linhas › Dados**.

## Modo Rota (jogo)

Visual "cidade ao pôr do sol" (noite roxa, rosa e laranja neon, ciano), inspirado no ambiente dos jogos
de mundo aberto, com design próprio. Cada viagem pode ser uma **missão** (no mapa: destino › opção › ▶ Missão):

Tudo automático, sem botões (o GPS fica ligado durante a missão, no máximo de 10 em 10 s):

1. **Na paragem:** dentro da zona da paragem (60 m + imprecisão do GPS) → check-in (+XP se chegar antes).
2. **Entrou:** esteve na paragem nos últimos 5 min e passa a andar a velocidade de autocarro (≥ 18 km/h) em
   2 posições seguidas, perto do percurso da linha → regista a hora real de partida (+15 XP).
3. **Saiu:** depois de entrar, chega à zona da paragem de destino e fica parado/a pé (≤ 9 km/h) 40 s, ou
   afasta-se dela a pé → regista a hora real de chegada (+15 XP, +10 viagem verificada) e conclui a missão.
   Se o autocarro passar pela paragem sem parar, não conta.
4. Se o autocarro não aparecer, 10 min depois da hora, estando na paragem, surge **⚠️ O autocarro não passou** (+10 XP).

Sem GPS na paragem, no autocarro e no destino **não há pontos** (nem missão concluída): chegar ao destino a pé
ou concluir sem ter viajado não vale. Lógica em `core/.../RideDetector.kt`, com testes.
Em **Missões › Registos de horário** vê o atraso médio e a % a horas por linha, e pode **partilhar os
registos em CSV** (data, linha, viagem, paragem, hora do horário, hora real, atraso, GPS), por exemplo
para os professores ou para a Câmara avaliarem o cumprimento dos horários.

Há **níveis** (Novato → Passageiro → Explorador → … → Lenda de Torres Vedras), **séries** de dias úteis
seguidos, 17 **conquistas** (incluindo Repórter dos horários e Inspetor) e 3 **desafios semanais** que mudam todas as semanas.
Na primeira utilização a app pergunta o nome e (opcionalmente) a data de nascimento, guardados só no
telemóvel: no dia de anos aparece uma surpresa e as missões valem XP a dobrar.

## Classificação online e dados para decisão (2.6)

Em **Missões › 🏆 Classificação** o jogador entra com o **código de convite** que recebeu com a app (2.7), uma
**alcunha** e, se quiser, o **código da turma** (conta anónima: sem email nem password). Sem um código de convite
válido o servidor não cria o perfil nem aceita medições; os códigos ficam só no servidor (`supabase/005_convite.sql`). Vê a classificação da semana ou de sempre, de todos, da sua turma, e
turma contra turma (média por aluno). Até entrar, nada sai do telemóvel.

Depois de entrar, a app envia (quando há internet, até 7 dias depois da viagem) as **medições das viagens**:

* hora real de **chegada e partida do autocarro em cada paragem** do troço percorrido (o GPS é projetado no traçado
  da linha) → tempos reais entre paragens e tempo parado em cada paragem;
* entrada, saída e "o autocarro não passou" (hora do horário, hora real, linha, viagem, paragem);
* **lotação** indicada pelo passageiro depois de entrar ("Como vai o autocarro?": quase vazio / há lugares /
  só em pé / cheio, +5 XP).

Com isso a base de dados responde a: troços mais lentos do que o horário, atrasos por paragem e hora, entradas e
saídas por paragem, matriz origem‑destino e lotação por linha e hora. A app usa os atrasos habituais (quando já há
pelo menos 3 autocarros medidos nessa paragem e hora) para mostrar "costuma +3 min" nos próximos autocarros.

Privacidade: não se envia nome, contactos nem percursos a pé. As medições ficam sem ligação à conta ao fim de 90 dias
ou quando a conta é apagada (**Apagar conta online**). Detalhes em [`docs/DADOS.md`](docs/DADOS.md); esquema da base
de dados em `supabase/`.

## Mapa (ecrã principal)

A app abre no **mapa**, em **satélite** com nomes de ruas e localidades (🛰/🗺 alterna com o mapa de
ruas do OpenStreetMap). O mapa **fixa a sua posição** e segue-a; ao arrastar deixa de seguir e ◎ volta a fixar.

* **Tocar numa paragem ou em qualquer sítio do mapa** mostra as **3 opções mais rápidas** desde onde está
  (autocarro, com mudança se for preciso, ou só a pé). Num sítio sem paragem, procura as paragens até
  ~800 m desse ponto. Tocar numa opção desenha-a no mapa: autocarro pelas ruas com a cor da linha, a pé a
  tracejado.
* **⏰ Chegar às…** escolhe a hora a que quer chegar, **hoje ou amanhã**, para planear mais tarde: mostra
  as 3 opções que chegam a tempo e que deixam sair mais tarde.
* Em cada opção: **▶ Missão**, **🔔 Avisar para sair** (notificação 2 min antes) e **💾 Guardar como habitual**. Numa paragem: ☆ favorita
  e os próximos autocarros.
* **🚌 Autocarros:** os autocarros em circulação aparecem na **posição prevista pelo horário** (não é GPS;
  se vier atrasado a app não sabe). Tocar num mostra a próxima paragem.
* Barra de baixo: **Mapa · Missões · Mais** (lista de paragens perto, favoritos e habituais,
  linhas e definições).
* Imagens de satélite: Esri World Imagery (© Esri, Maxar, Earthstar Geographics).

* **A pé pelas ruas:** os tempos a pé e os tracejados no mapa seguem a rede de ruas, passeios e caminhos do
  OpenStreetMap (`assets/walk_graph.bin`, gerado com `tools/osm_walk_graph.py`), por isso uma paragem do outro
  lado de um campo ou de uma via rápida conta com o caminho real. Fora da rede usa linha reta × 1,3.
* **Mistura de autocarro e a pé:** o planeador considera as paragens até ~800 m (caminhar até uma paragem
  mais longe pode compensar), mudanças de autocarro a pé entre paragens até ~450 m, e diz quando ir
  **todo a pé** é tão rápido como o autocarro.
* **Seguimento GPS** (Linhas › Seguimento GPS): desligado, tempo real (1 s) ou a cada 5/15/30/60 s. Com a app
  aberta atualiza a posição; durante uma missão continua com o ecrã desligado (serviço com notificação), faz o
  check-in sozinho na paragem e conclui a missão ao chegar.

## Atualizações

A app consulta `version.json` no repositório de distribuição (`nelsonma/tut-modo-rota`, só com o APK, os horários
e esse ficheiro) ao abrir (e em Linhas › Procurar atualizações):
* **horários novos** são descarregados e aplicados logo, sem instalar nada;
* **app nova** (desde a 2.3): o APK descarrega-se sozinho em segundo plano e a app instala-o ela própria
  (PackageInstaller), sem browser nem ficheiros. Na 1.ª vez o Android pede para autorizar "instalar apps desta
  origem" e uma confirmação; depois disso, no Android 12+, as atualizações instalam-se sem perguntar quando se sai
  da app (nunca durante uma missão). O progresso mantém-se (a chave de assinatura é sempre a mesma).

Link permanente para instalar/partilhar:
`https://raw.githubusercontent.com/nelsonma/tut-modo-rota/main/TUT-Modo-Rota.apk`

Publicar uma versão: `DIST_REPO=<clone de tut-modo-rota> tools/publish_apk.sh "notas"` (sobe a versão, compila e copia
os ficheiros), depois commit e push no repositório de distribuição. A pasta `dist/` deste repositório fica congelada
na versão-ponte 2.8, que leva quem tem versões antigas a passar a procurar atualizações no repositório novo.

## Sugestões inteligentes

A app regista (só no telemóvel) cada consulta: dia da semana, hora, sítio onde estava, destino e tipo
(chegar até / próximo). Ao abrir a app, no **widget** e numa **notificação "saia agora"** sugere logo o
percurso provável, por exemplo: *"Costuma ir para Escola (segunda), para chegar às 14:00 → esteja na
paragem Paúl às 12:37"*. Pesa mais as consultas recentes, do mesmo dia da semana, à mesma hora e no mesmo
sítio; os habituais com hora marcada também contam. As notificações só aparecem com confiança suficiente
(pelo menos 3 consultas parecidas) e não usam localização em segundo plano. O histórico pode ser apagado
em **Linhas › Sugestões inteligentes**.

## Estrutura

```
core/   Lógica em Kotlin puro (sem Android), com testes
        Planner.kt          viagens: chegar até X, partir às Y, próximo, transbordos
        Assistant.kt        interpreta as perguntas e escreve as respostas
        TransitData.kt      lê o tut_data.json
        ServiceCalendar.kt  dias úteis / sábado / domingo e feriados
        Suggester.kt        sugestões a partir do histórico, hora, dia e localização
        Game.kt             missões, XP, níveis, séries, conquistas, desafios semanais
        RideDetector.kt     deteção automática de entrada/saída e hora de passagem em cada paragem
        WalkGraph.kt        percursos a pé pelas ruas (OpenStreetMap)
        Backend.kt          base de dados partilhada (Supabase): conta anónima, envio, classificação
app/    App Android (Kotlin + Jetpack Compose + Material 3)
supabase/  esquema da base de dados (migrações 001…004)
tools/  make_sample_data.py (dados de exemplo, usados nos testes), gtfs_to_tut.py (conversor GTFS)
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

* Horários escolares / de verão como tipos de dia adicionais.
