# Estado do projeto (para retomar o trabalho)

Atualizado em 2026-12-05 (fim da sessão), versão **2.13 (código 22)** publicada.

## Fecho da sessão de 2026-12-05 — ler primeiro

**O que ficou feito hoje** (tudo publicado e com commit; nada a meio):
| Versão | O quê |
|---|---|
| 2.10 / 2.10.1 | Tempo real experimental (a 2.10 não abria; corrigida na 2.10.1; teste de arranque obrigatório) |
| 2.11 | Ida e volta, modo "Sair às…", atraso pela hora de horário oficial (`sched`) |
| 2.12 | Autocarros parados entre voltas visíveis no Terminal ("797 · sai 14:00"); confirmado num ecrã real pelo utilizador ("está OK") |
| 2.13 | Folga de 3 min na hora de sair (`BOARD_MARGIN_MIN`, provisória) |

**O que está a correr sozinho no servidor (Supabase):**
* Tarefa pg_cron `tut-rt-amostra` (um tique por minuto, 05–21 h UTC; função `rt_sample_tick`): amostragem do tempo
  real, uma paragem por linha (794 ESMT, 797 ARENA, 798 ESGON, 799 GRACA). Acaba sozinha em **2026-12-19**
  (`rt_settings.sample_until`). Parar já: `update public.rt_settings set sample_until = null;`
  Desligar o tempo real todo (app incluída): `update public.rt_settings set enabled = false;`
* Tarefa `tut-rt-limpeza` (03:30): limpa o histórico do cron com mais de 2 dias.
* Estado às 14:48 de 5/12: 132 tiques, todos bem; 37 pedidos ao motor oficial desde as 12:36, nenhum falhado.

**Análises agendadas (disparam nesta mesma sessão do Claude; se a sessão for arquivada podem não chegar):**
* 5/12 às 21:55 — resumo do 1.º dia; 9/12 às 21:55 — padrão dos dias úteis; 19/12 às 22:00 — relatório final e
  pergunta se é para prolongar/retirar a amostragem e que folga usar.
* O que cada uma deve responder: que veículos aparecem em direto e em que linhas/voltas; quando aparece e desaparece
  o "em direto"; episódios de posição congelada / previsão = "agora"; atraso medido pela posição GPS contra o horário
  versus a previsão oficial; **quanto adiantam** (pior caso, percentil 5, por linha e zona da volta) → valor da folga.
* Se for preciso refazer noutra sessão: ler `rt_fetches` e `rt_observations` (só SELECT) e comparar cada posição com
  a paragem mais próxima do percurso em `app/src/main/assets/tut_data.json` (hora de horário aí vs. `observed_at`).

**O que se viu no sábado 5/12 (primeiros dados, poucos):**
| Volta | Veículo | O que aconteceu |
|---|---|---|
| 799 das 09:00 | 264 | +5 min no Arena (amostra manual das 09:11) |
| 799 das 11:00 | — | sem localização (só horas de horário) |
| 797 das 12:00 | 264 | 2–4 min atrasado à saída; às 12:29 a posição congelou em Jardins de Arenes e as previsões passaram a "agora" em todas as paragens, até a volta sair da lista às 12:40 |
| 799 das 13:00 | 264 | parado ~3 min no Matadouro; +9 min no Hilarião, +13 em Salinas; posição congelada desde as 13:31 até sair da lista (~13:42) |
| 797 das 14:00 | 343 | saiu 2–3 min atrasado, em Sarge ia **3–4 min adiantado**; previsão Arena 14:25–14:28 (horário 14:28), coerente com o GPS; uma leitura isolada "agora" às 14:18 |
* Há pelo menos dois veículos com localizador (264 e 343) e mudam de linha entre voltas (264: 799 → 797 → 799).
* A previsão "agora" não é previsão: o servidor não a dá à app (fica só em `rt_observations`) e a app ignora-a.
* Por saber: se o congelamento (duas vezes, ~30 min depois da partida) é do aparelho do 264 ou do sistema; se a
  794 e a 798 alguma vez aparecem em direto; quanto adiantam nos dias úteis. A amostragem só vê o autocarro até ele
  passar a paragem amostrada (fica sem dados dos últimos ~10 min de cada volta).

**Decisões do utilizador hoje:**
* Tempo real: pedidos saem do Supabase, nunca dos telemóveis; serve para o piloto e para medir atrasos.
* "Nada pior do que mandar uma pessoa para a paragem e o autocarro já ter passado": a folga tem de sair das medições.
* Antecipar a hora de sair quando o tempo real mostra o autocarro adiantado: **fica para depois** (ver "Depois").
* Pontos/XP: não é prioridade enquanto se testa. Não é preciso atualizar a app por causa do filtro do servidor.
* Tratar o utilizador por **tu** (em português); os textos da app continuam formais ("Saia às…").

**Perguntas em aberto (sem resposta; não mexer sem perguntar):** manter "Feito por Cernio Labs" no README da
distribuição; trocar a chave que assina o APK; quando tornar o `aiml` privado; autorização formal da Barraqueiro
Oeste / Card4B para o tempo real (necessária antes de alargar para lá do piloto); painel para a Câmara.

**Para retomar numa sessão nova:** repositórios `nelsonma/aiml` (ramo `claude/torres-vedras-transport-app-hkxf9y`,
pasta `tut-torres-vedras`) e `nelsonma/tut-modo-rota` (ramo `main`, só distribuição; precisa de `add_repo` com
`access: push`). Testes: `CORE_ONLY=1 ./gradlew -q :core:test` (82) e `./gradlew -q :app:testDebugUnitTest` (4).
Publicar: ver "Distribuição". Servidor: conector Supabase (`mcp__Supabase__*`), projeto `mvovfrnsyusavxezpfbo`.
A conta de teste temporária "teste-rt" foi apagada; não há contas de teste no servidor.

## Publicado
* **2.13 (código 22)** em `nelsonma/tut-modo-rota`: **folga de 3 min na hora de sair** (`BOARD_MARGIN_MIN` em
  `Model.kt`), porque o autocarro pode passar adiantado (a 797 das 14:00 de 5/12 ia 3 a 4 min adiantada em Sarge) e
  antes a app mandava sair à hora exata (zero folga). `Journey.leaveAt` = hora recomendada (com folga),
  `Journey.lastLeave` = limite. Para sair agora ainda aparecem as opções à justa ("Sair já!"); para horas combinadas
  ("Sair às…", volta, amanhã) só as que têm a folga inteira (`MapTrip.plan(planned = true)`).
  **O valor 3 é provisório**: é para acertar com as medições (quanto adiantam, por linha/paragem), ver amostragem.
* **2.12 (código 21)** em `nelsonma/tut-modo-rota`: autocarros parados entre voltas ficam à vista no mapa, no sítio de
  onde vão sair (o Terminal), com fundo branco e "797 · sai 14:00"; vários no mesmo sítio ficam em coluna.
  É pelo horário (`BusPositions.waiting`): cada volta é atribuída ao autocarro da linha que ficou livre há mais tempo.
  A app ignora previsões "passa agora" (ver "Tempo real: amostragem automática").
* **2.11 (código 20)** em `nelsonma/tut-modo-rota`: **ida e volta** e "Sair às…" (ver "2.11 — ida e volta"); atraso em
  direto calculado pela hora de horário oficial quando o servidor a conhece.
* **2.10.1 (código 19)** em `nelsonma/tut-modo-rota`: tempo real experimental (ver "2.10 — tempo real experimental").
  **A 2.10 (código 18) não abria**: a corrotina do tempo real era lançada no `init` do `TutViewModel` e corria logo
  (Dispatchers.Main.immediate) antes de `liveKick` estar criado (estava declarado mais abaixo) → NullPointerException.
  Corrigido declarando esse estado antes do `init` e protegendo o ciclo com try/catch. Quem ficou com a 2.10 tem de
  instalar o APK da 2.10.1 por cima à mão (a app não abre para se atualizar sozinha).
* **Teste de arranque** (`app/src/test/java/pt/tut/app/StartupTest.kt`, Robolectric): cria o `TutViewModel` e abre a
  `MainActivity` numa JVM e falha se alguma corrotina rebentar. Verificado: falha na 2.10 com esse erro e passa na
  2.10.1. `tools/publish_apk.sh` corre-o antes de compilar o APK (`:app:testDebugUnitTest`). As bibliotecas do
  Robolectric vêm do espelho da Google do Maven Central (o original devolve 429 nos ficheiros grandes).
* **2.9 (código 17)** em `nelsonma/tut-modo-rota`: no painel de viagem do mapa (`ui/MapScreen.kt`) há um botão
  **✓ OK** (ou "✓ OK · começar missão") depois de escolher a opção; o título com ✕ e o OK ficam fixos e só o meio
  faz scroll; com OK (sem missão: a pé, amanhã) o painel encolhe para uma barra (`ChosenBar`) com "Outras opções" /
  "Terminar"; os painéis sobre o mapa são meio transparentes (`glassCard()`, alfa 0,72) para se ver o percurso por trás.
  Não testado em telemóvel por mim: se a transparência não chegar, a alternativa falada foi dividir o ecrã em dois.
* **2.8 (código 15)** em `nelsonma/tut-modo-rota` (assinatura "Cernio Labs" em Linhas › Dados e no aviso de nova versão): mapa satélite, percursos a pé pelas ruas (`walk_graph.bin`), missões com
  deteção automática de entrada/saída (`core/.../RideDetector.kt`), atualizações instaladas pela própria app
  (`AppUpdater.kt`).
* Publicar: ver "Distribuição" abaixo (já não é em `dist/`).

## Tempo real e dados oficiais da Barraqueiro Oeste (investigado em 2026-12-05)

* **PAROU (parou.pt)** não tem GPS próprio: o servidor deles (`/api/transit/veiculos`) agrega os feeds abertos dos
  operadores (ex.: Carris Metropolitana, GTFS-RT). Para os TUT só tem horário ("Programado"), num feed feito à mão
  com paragens do OSM, como o nosso.
* **GTFS da Barraqueiro Oeste: não existe publicado.** Nada no site deles nem no Ponto de Acesso Nacional do IMT
  (`nap-portugal.imt-ip.pt`, 87 conjuntos de dados, nenhum da Barraqueiro Oeste / Torres Vedras / Oeste).
* **Motor de horários oficial** (Card4B): `https://myinfo.4cloud.pt/IP/MotorBusca/BarraqueiroOeste/`. A página traz
  889 paragens (código, nome, coordenadas, linhas) e as 5 linhas TUT (chaves `56086|GOING` 794, `56088` 796,
  `56090` 797, `56092` 798, `56094` 799). Tem "Próximos Horários" com "Autocarro no momento": método
  `Search.aspx/GetNextSchedules(pageUniqueId, origin, destination, lineKey)`, atualizado de 15 em 15 s, que devolve
  código e lat/lon do veículo. **Confirmado em 2026-12-05 às 09:11 (sábado): a 799 veio com posição em direto**
  (veículo "264", `MarkETA(this,'264',39.093925,-9.253149)`, botões `btnStoptimeETA`) e horas previstas em vez das
  do horário (Arena Shopping 09:15/09:27 em vez de 09:10/09:22). Sem autocarro a caminho só vêm horas programadas
  (botões desativados); de noite devolve `null`. Parâmetros usados: `origin` = id da zona do `ddlOrigin`
  (4384 Torres Vedras/Terminal, 24654 Arena Shopping), `destination` "0", `lineKey` como acima.
  Não é API pública: usar na app só com autorização da Barraqueiro/Card4B (argumento para a Câmara: os dados existem).
* **Comparação das nossas 95 paragens com as oficiais** (mais próxima de qualquer linha): mediana 14 m; 66 a ≤ 30 m,
  11 entre 30 e 60 m, 6 entre 60 e 120 m, 12 a > 120 m. Das 12, 8 são da 796 (Horta Nova, São Vicente ×3, Choupal
  EN9, Forte, Paúl–Chagas, Paúl–Gavedra): no motor oficial a 796 tem a lista de paragens da 794 (erro deles), por
  isso não há oficial para comparar. As outras 4 a verificar no terreno: Av. Liberdade Junto Seat (360 m da oficial
  com o mesmo nome), Sarge – Quinta Vale d'Amor (368 m), Arneiros (280 m), Rua António Leal D'Ascenção (145 m).
  Nada foi alterado nos dados da app.

## Tempo real: amostragem automática e primeira descoberta (5/12/2026)

* O servidor passou a recolher sozinho o tempo real (pg_cron, `rt_sample_tick`, ver `supabase/008_tempo_real_amostra.sql`
  e `docs/DADOS.md`), até 19/12/2026, para perceber que autocarros aparecem em direto, quando, e quanto atrasam.
* **Descoberta (797, veículo 264, sábado 12:29–12:33):** o motor oficial perdeu o autocarro (posição parada em Jardins
  de Arenes durante minutos) e passou a mostrar a **hora atual** como previsão em todas as paragens, até nas já
  passadas. Antes disso (12:04–12:07) a posição e as previsões batiam certo (2 a 4 min de atraso).
  Por isso: o servidor já não dá à app previsões iguais à hora atual (ficam só em `rt_observations`, para estudo),
  e a app também as ignora (desde a 2.12; a 2.11 fica protegida pelo servidor).
* A posição GPS comparada com o horário parece ser melhor medida do atraso do que a previsão oficial — a confirmar
  com os dados da amostragem.

## 2.10 — tempo real experimental (feito em 2026-12-05)
Pedido do utilizador: durante o piloto, quando alguém cria uma missão para agora, saber logo o atraso; aplicar o
atraso ao resto dessa volta do autocarro (a volta seguinte volta ao horário, porque acerta no Terminal); guardar o
que se vê para estudar os atrasos; **os pedidos saem do Supabase, nunca dos telemóveis**.
* **Servidor** (`supabase/006_tempo_real.sql`, `007_tempo_real_rpc.sql`; migrações `tut_tempo_real`,
  `tut_tempo_real_rpc`…`rpc3`): função `public.rt_live(p_line, p_stop)` (só `authenticated` com perfil, ou seja,
  quem tem convite). Faz o que um browser faz: GET `Search.aspx` (sessão guardada 15 min em `rt_settings`) e POST
  `GetNextSchedules` com `origin = "zona_paragem"`, através da extensão `http` do Postgres. Cache de 20 s por
  (linha, paragem oficial), máximo 20 pedidos/min no total (`rt_settings`), um pedido de cada vez (advisory lock).
  `rt_parse(html)` lê a lista: botões com `MarkETA` são previsões em direto. Guarda `rt_fetches` (pedidos) e
  `rt_observations` (previsões: linha, paragem, hora prevista, veículo, lat/lon, `back`, `next_planned`). Não guarda
  quem pediu. `rt_stop_map` liga 103 pares (paragem nossa, linha) à paragem oficial (≤ 150 m; da 796 só Terminal e GNR).
  **Desligar:** `update public.rt_settings set enabled = false;`
* Uma Edge Function não serve: `myinfo.4cloud.pt` só aceita TLS 1.2 com cifras CBC, que o Deno recusa. A função
  `rt` que chegou a ser publicada foi substituída por um aviso 410; pode ser apagada no painel do Supabase.
* **Correspondência previsão → volta** (`core/RealTime.kt`, testes em `RealTimeTest.kt`): a lista oficial vem pela
  ordem do horário; cada previsão traz `next` (hora de horário seguinte) e `back` (posições antes dela). A app procura
  `next` nas nossas passagens dessa linha na paragem (tolerância 6 min) e recua `back`. Atraso = previsão − horário;
  fora de −5…+60 min é ignorado. Vale para a viagem toda até ela acabar (+ atraso); observações com mais de 50 min,
  ou que já eram passado quando foram vistas (acontece no Terminal depois da partida), não contam.
* **App**: `Backend.live`, `OnlineRepo.live`, `TutViewModel.live` (pergunta de 20 em 20 s pela paragem de entrada da
  missão desde 30 min antes até entrar, ou pela opção que está à vista no mapa; de 60 em 60 s só pelo que outros
  viram; só com a app aberta e depois de entrar na classificação). Mostra "📡 Em direto: passa às HH:MM (+N min)" na
  barra e no cartão da missão, nas opções de viagem e nos próximos autocarros; os autocarros no mapa andam com o
  atraso (ou no GPS do autocarro, se visto há menos de 75 s) e levam "+N" na etiqueta; "O autocarro não passou" só
  fica disponível 10 min depois da hora **com o atraso**.
* **Testado**: 77 testes do `core` (9 novos, com a amostra real das 09:11); `rt_live` chamada com conta temporária
  (resposta em ~1,5–3,5 s, cache a funcionar, anónimos recusados); `rt_parse` com o HTML real das 09:11.
  **Não testado**: uma previsão em direto de ponta a ponta (a volta das 11:00 da 799 não emitiu posição: às 11:02–
  11:20 o motor só deu horas de horário) nem a app num telemóvel.
* **Por saber** (atualizado no fim do dia, ver "Fecho da sessão"): a 797 e a 799 dão previsão; a 794 e a 798 ainda
  não foram vistas em direto; a 796 não é coberta (erro nos dados oficiais). Uso alargado precisa de autorização da Barraqueiro
  Oeste / Card4B.

## 2.11 — ida e volta (feito em 2026-12-05)
Pedido do utilizador: opção de ida e volta; a volta parte do sítio para onde se vai, regressa ao sítio de onde se
partiu e as opções são sugeridas pela hora a que se conta voltar (hora de partida).
* Painel de viagem do mapa (`ui/MapScreen.kt`, `TripPanel`): três modos, **Sair agora / ⏰ Sair às… / ⏰ Chegar às…**
  (`departAt`; `TutViewModel.planTrip(…, departAt)`). Com uma opção escolhida aparece **↩ Ida e volta**: mostra
  "Voltar às HH:MM" (por omissão 1 h depois de chegar, ao quarto de hora: `MapTrip.defaultReturn`) e as opções de
  regresso do destino até à posição atual (`TutViewModel.planReturn`), só para consulta.
* Com OK (missão, a pé ou amanhã) a volta fica guardada no telemóvel (`PlannedReturn` em `UserStore`, chave
  `planned_return`: dia, hora, nome do destino, coordenadas do ponto de partida). No dia, sem missão ativa nem painel
  aberto, o mapa mostra a barra **↩ Volta de X · Sair às HH:MM** (`ReturnBar`) com "Ver opções", que abre o painel para o
  ponto de partida em modo "Sair às HH:MM" (ou "Sair agora" se a hora já passou). Começar a missão de volta, confirmar
  a pé ou ✕ apaga a volta guardada. Não há aviso automático à hora da volta (usa-se "🔔 Avisar para sair" no painel).
* **Tempo real, mais rigor**: o servidor passa a dar `sched` (hora de horário oficial da passagem prevista: a que
  estava nessa posição da lista, a contar do fim, no último pedido do dia em que ainda era horário; coluna
  `rt_observations.sched_min`, migração `tut_tempo_real_rpc4`). Atraso = `eta − sched`; sem `sched`, a app usa a
  posição na lista (pode falhar ~3 min nas paragens onde o autocarro passa duas vezes por volta e a lista oficial só
  tem uma hora). **Visto em direto em 2026-12-05 às 12:04–12:07: linha 797, veículo 264** (o mesmo da 799 das 09:00:
  parece haver só alguns autocarros com localização, e mudam de linha), Sarge previsto 12:21 para horário oficial
  12:18 (+3 min). Para estudar atrasos: `select line, stop_id, eta_min - sched_min from rt_observations where sched_min is not null`.
* **Testes do ecrã** (`app/src/test/java/pt/tut/app/MapPanelTest.kt`): abre a app, abre o painel, liga a ida e volta,
  confirma, vê a barra da volta e abre as opções — a ler e a tocar na árvore de semântica do Compose (as regras de
  teste normais nunca ficam "idle" por causa do mapa). 83 testes no total (`core` + `app`).
* Não testado num telemóvel por mim.

## Distribuição em `nelsonma/tut-modo-rota` (feito em 2026-12-04, versão 2.8)
* Repositório público só de distribuição (ramo `main`): `TUT-Modo-Rota.apk`, `tut_data.json`, `version.json`, README.
  A app (desde a 2.8) procura atualizações em `https://raw.githubusercontent.com/nelsonma/tut-modo-rota/main`.
* Publicar: `DIST_REPO=/home/user/tut-modo-rota tools/publish_apk.sh "notas" <versão>` → commit + push no
  `tut-modo-rota` (precisa de `add_repo` com `access: push` na sessão) e de `gradle.properties` aqui.
* `dist/` deste repositório está **congelada na versão-ponte 2.8** (com os URLs antigos): quem tem ≤ 2.7.1 atualiza
  por aqui e passa a procurar no repositório novo. **Não voltar a publicar em `dist/`.**
* A página de download aponta para o repositório novo e já não tem link para o código.
  Desde 2026-12-04 descreve a app atual (abre no mapa; separadores Mapa / Missões / Mais; já não há "Perguntar" nem
  sugestão ao abrir): texto de entrada, cartões "O que faz" e o primeiro telemóvel (mapa com painel transparente).
  O `README.md` deste repositório ainda tem a tabela antiga de ecrãs (Perto / Favoritos / Linhas): por atualizar.
* O `aiml` só pode passar a privado depois de todos os telemóveis terem a 2.8 ou mais recente (decisão do utilizador).
* Nota: `app/debug.keystore` (chave que assina o APK) está neste repositório, com a password padrão; enquanto o
  `aiml` for público está exposta. O utilizador foi avisado; trocar a chave obriga a reinstalar a app.

## Supabase (projeto "TUT App", ref `mvovfrnsyusavxezpfbo`, região eu-west-1)
* URL `https://mvovfrnsyusavxezpfbo.supabase.co`; chave pública (publishable) `sb_publishable_RYasrpfli1MRIDXonUFqMw_G0nyMFVN`
  (é pública por desenho; **nunca** usar a service_role na app).
* Migrações aplicadas: `tut_modo_rota_schema` (`supabase/001_schema.sql`), `tut_decision_data`
  (`supabase/002_dados_decisao.sql`), `tut_admin_previsao` (`supabase/003_admin_previsao.sql`), `tut_delete_account`
  (`004`), `tut_convite` (`005`), `tut_tempo_real` (`006`), `tut_tempo_real_rpc`…`rpc4` (`007`) e
  `tut_tempo_real_amostra` + `tut_tempo_real_amostra2` (`007` + `008`). Os ficheiros `007` e `008` têm o estado final.
  pg_cron: `tut-anonymize-old-rides` às 03:17, `tut-clean-orphan-accounts` às 03:27, `tut-rt-amostra` (cada minuto,
  05–21 h UTC) e `tut-rt-limpeza` às 03:30.
* Funções do tempo real: `rt_live(linha, paragem)` é a que a app chama (só quem tem perfil); `rt_live_core` faz o
  trabalho e é interna, tal como `rt_sample` / `rt_sample_tick` (amostragem) e `rt_parse`.
* **Convite (2.7):** `public.invite_codes` (só o dono vê) + gatilho `profiles_invite`: criar perfil exige código ativo
  (erro `TUT01`); sem perfil não há medições (chaves estrangeiras). Há 1 código ativo, dado ao utilizador no chat —
  **não o escrever no repositório**. Trocar: inserir um novo e pôr `active = false` no antigo.
* Login anónimo **ligado** pelo utilizador (2026-12-04) e testado de ponta a ponta por REST: conta anónima → perfil
  recusado sem código / com código errado (`TUT01`) → aceite com o código → classificação → apagar conta.
* A MCP da Supabase está ligada como conector claude.ai (`mcp__Supabase__*`); o host do projeto está permitido
  no ambiente cloud "aiml (TUT horários)". `.claude/settings.json` permite `mcp__Supabase` (vale em sessões novas).

## 2.6 — dados para decisão + classificação online (publicada)
* `core/.../Backend.kt`: cliente Supabase (conta anónima, `Sync`, classificação, `DelayModel`), testado contra o projeto
  real com uma conta temporária (apagada no fim). `BackendTest.integrationAgainstRealProject` corre com
  `TUT_IT_URL`, `TUT_IT_KEY`, `TUT_IT_EMAIL`, `TUT_IT_PASSWORD`.
* App: `OnlineRepo.kt` (+ `SyncWorker`, espera por internet), `ui/OnlineUi.kt` (classificação, entrar, lotação),
  "costuma +N min" nos próximos autocarros.
* Servidor: migrações 001…004 em `supabase/`. Estatísticas só para quem está em `public.admins` (vazia).
* O caminho "conta anónima" foi testado por REST depois de ligado (ver acima); falta testar num telemóvel.

## 2.7 — código de convite (publicada)
* App: campo "Código de convite" ao entrar na classificação (`ui/OnlineUi.kt`, `TutViewModel.joinOnline`,
  `OnlineRepo.join`, `Backend.saveProfile(…, invite)`, `Online.cleanInvite`). Mudar alcunha/turma não pede código.
* Testado contra o projeto real com conta temporária (`TUT_IT_INVITE`): sem código e com código errado → recusado;
  com o certo → aceite. Conta e linhas de teste apagadas no fim. Não testado num telemóvel.

## Painel de dados (feito)
* "Painel TUT Modo Rota": https://claude.ai/artifact/XfmY91MNYRejjpH4iuQbQK (privado do utilizador; artefacto do tipo
  Dashboard do Claude). Fontes em `painel/`: `index.html`, `painel.css`, `painel.js`, `consultas/*.sql`, `gerar_demo.py`.
* Dados reais: 7 consultas SQL só de leitura, feitas pelo conector Supabase de quem abre o painel (lêem as tabelas
  diretamente; não usam as funções `is_admin()`). Filtro `{{dias}}` (1 a 365) é o único que entra nas consultas.
* Enquanto não há viagens, mostra ficheiros "Sample" simulados (aviso bem visível) e passa sozinho para os reais.
  Para os refazer: `python3 painel/gerar_demo.py app/src/main/assets/tut_data.json <pasta>` e voltar a anexar.
* Limites: quem está fora da conta do utilizador (ex.: Câmara) não recebe dados reais neste painel; para isso é
  preciso uma cópia com ficheiros fixos ou uma página própria com login. Ainda por decidir com o utilizador.
* Por fazer no servidor: `segment_stats` arredonda a hora (`::int`) em vez de usar `floor` (o painel já usa `floor`).
* Servidor MCP próprio: não pedido; o conector Supabase já faz esse papel.

## Depois
* **Antecipar a hora de sair com o tempo real** (adiado a pedido, 5/12/2026): se o tempo real mostrar o autocarro
  mais adiantado do que a folga (`BOARD_MARGIN_MIN`), a app hoje só diz "N min adiantado"; falta puxar a hora de
  sair (e o aviso) para mais cedo.
* Estatística "o autocarro parou / não parou" por paragem (a partir do tempo parado em `stop_passes`).
* Posição em tempo real partilhada por quem vai no autocarro (substitui a posição prevista).
* Partilha de trajetos por código/QR (`shared_paths` já existe no servidor).
* Medir passagens também nos troços depois de um transbordo (hoje só no primeiro autocarro).
* Resposta da Barraqueiro sobre API de localização (email enviado pelo utilizador).

## Regras combinadas com o utilizador
* Textos da app em português europeu. Sem botões "Entrei/Saí": tudo automático, sem pontos sem GPS.
* Dados: alcunha + código de turma; sem nome real, sem email, sem rasto GPS contínuo; medições ficam anónimas
  ao fim de 90 dias ou quando a conta é apagada.
* Não pedir tokens/segredos no chat; não criar PRs sem pedido.
