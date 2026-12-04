# Estado do projeto (para retomar o trabalho)

Atualizado em 2026-12-04, a meio da versão **2.6**.

## Publicado
* **2.5 (código 11)** em `dist/`: mapa satélite, percursos a pé pelas ruas (`walk_graph.bin`), missões com
  deteção automática de entrada/saída (`core/.../RideDetector.kt`), atualizações instaladas pela própria app
  (`AppUpdater.kt`).
* Publicar: `tools/publish_apk.sh "notas" <versão>` → commit + push de `dist/` e `gradle.properties`
  (branch `claude/torres-vedras-transport-app-hkxf9y`).

## Supabase (projeto "TUT App", ref `mvovfrnsyusavxezpfbo`, região eu-west-1)
* URL `https://mvovfrnsyusavxezpfbo.supabase.co`; chave pública (publishable) `sb_publishable_RYasrpfli1MRIDXonUFqMw_G0nyMFVN`
  (é pública por desenho; **nunca** usar a service_role na app).
* Migrações aplicadas: `tut_modo_rota_schema` (`supabase/001_schema.sql`), `tut_decision_data`
  (`supabase/002_dados_decisao.sql`) e `tut_admin_previsao` (`supabase/003_admin_previsao.sql`). pg_cron: `tut-anonymize-old-rides` às 03:17.
* **Falta o utilizador ligar** Authentication › Sign In / Providers › **Allow anonymous sign-ins** (verificado
  em `/auth/v1/settings`: `anonymous_users:false`). Sem isso a app não consegue entrar.
* A MCP da Supabase está ligada como conector claude.ai (`mcp__Supabase__*`); o host do projeto está permitido
  no ambiente cloud "aiml (TUT horários)". `.claude/settings.json` permite `mcp__Supabase` (vale em sessões novas).

## Em curso: 2.6 — dados para decisão + classificação online
Feito no `core` (com testes a passar: `CORE_ONLY=1 ./gradlew :core:test`):
* `RideDetector` mede chegada/partida em **cada paragem** do troço (projeção do GPS no traçado, `LegTrack`) →
  `GameState.passes: List<StopPass>`; `rideId` por viagem; `TimeReport.rideId/uploaded`.
* `Game.reportOccupancy(state, 1..4)` → `GameState.occupancy` (+5 XP, uma vez por viagem, só depois de entrar).
* `GameState.xpSynced` (XP já enviado).

Por fazer:
1. `core/.../Backend.kt`: cliente REST (HttpURLConnection): `POST /auth/v1/signup` (anónimo), refresh de token,
   upsert `profiles`, insert `xp_events` (reason `sync`, ≤100 por linha, ref único), `time_reports`, `stop_passes`,
   `occupancy_reports` (só de hoje/ontem; marcar `uploaded`), RPC `leaderboard`, `group_leaderboard`,
   `segment_stats`, `delete_my_data`. Ao criar o perfil: `xpSynced = xp` (a classificação começa aí).
2. App: `SUPABASE_URL`/`SUPABASE_KEY` em BuildConfig; sessão guardada no `UserStore`; sincronizar ao abrir, ao
   terminar missão e ao abrir a classificação; ecrã **Classificação** (alcunha + turma + aviso de dados; semana /
   sempre; turma; turmas; "apagar os meus dados online"); pergunta de lotação na barra da missão
   (🟢 vazio / 🟡 há lugares / 🟠 em pé / 🔴 cheio).
3. Testar o cliente contra o projeto real (criar utilizador de teste por SQL, apagar no fim).
4. Publicar 2.6; README + `docs/DADOS.md` (que dados se recolhem e porquê; texto para alunos/pais/Câmara).

Depois (ainda não começado):
* Usar `segment_stats` para **prever melhor** (horas de passagem e posição dos autocarros) quando houver medições
  suficientes (ex.: ≥5 autocarros por troço/hora).
* Posição em tempo real partilhada por quem vai no autocarro (substitui a posição prevista).
* Partilha de trajetos por código/QR (`shared_paths` já existe no servidor).
* Painel/relatório para a Câmara (tempos, procura por paragem, O-D, lotação).
* Resposta da Barraqueiro sobre API de localização (email enviado pelo utilizador).

## Regras combinadas com o utilizador
* Textos da app em português europeu. Sem botões "Entrei/Saí": tudo automático, sem pontos sem GPS.
* Dados: alcunha + código de turma; sem nome real, sem email, sem rasto GPS contínuo; medições ficam anónimas
  ao fim de 90 dias ou quando a conta é apagada.
* Não pedir tokens/segredos no chat; não criar PRs sem pedido.
