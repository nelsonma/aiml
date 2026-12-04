# Estado do projeto (para retomar o trabalho)

Atualizado em 2026-12-04, versão **2.9** publicada.

## Publicado
* **2.9 (código 17)** em `nelsonma/tut-modo-rota`: no painel de viagem do mapa (`ui/MapScreen.kt`) há um botão
  **✓ OK** (ou "✓ OK · começar missão") depois de escolher a opção; o título com ✕ e o OK ficam fixos e só o meio
  faz scroll; com OK (sem missão: a pé, amanhã) o painel encolhe para uma barra (`ChosenBar`) com "Outras opções" /
  "Terminar"; os painéis sobre o mapa são meio transparentes (`glassCard()`, alfa 0,72) para se ver o percurso por trás.
  Não testado em telemóvel por mim: se a transparência não chegar, a alternativa falada foi dividir o ecrã em dois.
* **2.8 (código 15)** em `nelsonma/tut-modo-rota` (assinatura "Cernio Labs" em Linhas › Dados e no aviso de nova versão): mapa satélite, percursos a pé pelas ruas (`walk_graph.bin`), missões com
  deteção automática de entrada/saída (`core/.../RideDetector.kt`), atualizações instaladas pela própria app
  (`AppUpdater.kt`).
* Publicar: ver "Distribuição" abaixo (já não é em `dist/`).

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
  (`004`) e `tut_convite` (`005`). pg_cron: `tut-anonymize-old-rides` às 03:17 e `tut-clean-orphan-accounts` às 03:27.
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
