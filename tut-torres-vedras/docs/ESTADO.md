# Estado do projeto (para retomar o trabalho)

Atualizado em 2026-12-04, versão **2.6** publicada.

## Publicado
* **2.6 (código 12)** em `dist/`: mapa satélite, percursos a pé pelas ruas (`walk_graph.bin`), missões com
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

## 2.6 — dados para decisão + classificação online (publicada)
* `core/.../Backend.kt`: cliente Supabase (conta anónima, `Sync`, classificação, `DelayModel`), testado contra o projeto
  real com uma conta temporária (apagada no fim). `BackendTest.integrationAgainstRealProject` corre com
  `TUT_IT_URL`, `TUT_IT_KEY`, `TUT_IT_EMAIL`, `TUT_IT_PASSWORD`.
* App: `OnlineRepo.kt` (+ `SyncWorker`, espera por internet), `ui/OnlineUi.kt` (classificação, entrar, lotação),
  "costuma +N min" nos próximos autocarros.
* Servidor: migrações 001…004 em `supabase/`. Estatísticas só para quem está em `public.admins` (vazia).
* O caminho "conta anónima" **não foi testado de ponta a ponta** porque está desligado no projeto.

## Em discussão (NÃO construir sem o utilizador dizer)
* Onde ver os dados: página web de administração com login (recomendado), servidor MCP para perguntar aos dados,
  dashboard em tempo real. O servidor já tem as funções protegidas; falta a página e pôr o email do utilizador em `admins`.

## Depois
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
