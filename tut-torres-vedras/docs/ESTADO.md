# Estado do projeto (para retomar o trabalho)

Atualizado em 2026-12-04, versão **2.7.1** publicada.

## Publicado
* **2.7.1 (código 14)** em `dist/` (assinatura "Cernio Labs" em Linhas › Dados e no aviso de nova versão): mapa satélite, percursos a pé pelas ruas (`walk_graph.bin`), missões com
  deteção automática de entrada/saída (`core/.../RideDetector.kt`), atualizações instaladas pela própria app
  (`AppUpdater.kt`).
* Publicar: `tools/publish_apk.sh "notas" <versão>` → commit + push de `dist/` e `gradle.properties`
  (branch `claude/torres-vedras-transport-app-hkxf9y`).

## PENDENTE: mudar a distribuição para `nelsonma/tut-modo-rota` (pedido do utilizador, 2026-12-04)
* Objetivo: o código-fonte (`nelsonma/aiml`) poder passar a privado; APK, horários e `version.json` ficam num
  repositório público só de distribuição (ramo `main`). A página de download já não tem link para o código.
* Feito no código (ainda **não publicado**): `DIST_URL` em `app/build.gradle.kts` e `tools/publish_apk.sh` apontam
  para `https://raw.githubusercontent.com/nelsonma/tut-modo-rota/main`.
* Bloqueado: a sessão não consegue criar repositórios (403). O utilizador tem de criar `tut-modo-rota` **público** e
  dar acesso à app GitHub do Claude; depois `add_repo` com `access: push`.
* Quando existir, por esta ordem: (1) publicar a 2.8 no repositório novo; (2) confirmar que o `version.json` novo
  abre sem login; (3) pôr a mesma 2.8 em `dist/` daqui com `version.json` a apontar para os URLs **antigos**
  (versão-ponte: quem tem ≤ 2.7.1 atualiza por aqui e passa a procurar no novo); (4) trocar o botão da página de
  download para o URL novo; (5) só depois de os telemóveis terem a 2.8 é que o `aiml` pode passar a privado.
* **Não publicar nenhuma versão antes de o repositório novo existir e ser público**, senão os telemóveis ficam sem
  atualizações.
* Nota: `app/debug.keystore` (chave que assina o APK) está neste repositório público, com a password padrão.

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
