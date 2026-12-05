# Dados recolhidos pelo TUT Modo Rota

Objetivo: ter medições fiáveis de como funcionam os autocarros urbanos de Torres Vedras (TUT), para prever melhor
as horas de passagem e para apoiar decisões sobre frequências, horários e paragens.

## Quando há recolha

Só depois de o utilizador escolher **Entrar na classificação** (Missões › 🏆 Classificação) e aceitar o aviso.
Antes disso, tudo fica apenas no telemóvel. A conta é **anónima**: não tem email, número de telefone nem password.
Para entrar é preciso um **código de convite** (dado por quem partilha a app); o servidor recusa o perfil e as medições
de quem não o tiver. No perfil fica guardado o código usado, para se poder ver quantas pessoas entraram com ele.

## O que é enviado

| Dado | Exemplo | Para que serve |
|---|---|---|
| Alcunha e código de turma | "Lucas", "11B-MT" | Classificação |
| Pontos (XP) | +130 | Classificação |
| Entrada / saída / "não passou" | Linha 1, viagem X, paragem Y, horário 08:05, real 08:08 | Atrasos, procura por paragem, origem‑destino |
| Passagem do autocarro em cada paragem | chegou 08:11:20, partiu 08:11:45 | Tempo real entre paragens, tempo parado |
| Lotação indicada | "só em pé" | Lotação por linha e hora |
| Precisão do GPS e versão da app | 8 m, 2.6 | Qualidade dos dados |

## Tempo real (experimental, só no piloto)

Para mostrar se o autocarro vem atrasado, a app de quem entrou na classificação pergunta ao servidor pela **linha e
paragem** da missão (ou da opção que está a ver no mapa, se o autocarro estiver para passar). É o servidor que
consulta o motor de horários público da Barraqueiro Oeste; os telemóveis nunca falam com a Barraqueiro.

* O pedido leva só o número da linha e a paragem. **Não fica registado quem perguntou** nem a posição do telemóvel.
* No servidor ficam as previsões vistas (`rt_observations`: linha, paragem, hora prevista, n.º do veículo e posição
  **do autocarro**) e o registo dos pedidos feitos ao motor oficial (`rt_fetches`), para estudar os atrasos.
* **Amostragem automática (até 19/12/2026):** para perceber quando é que os autocarros aparecem em direto e quanto
  atrasam, o servidor pergunta sozinho por uma paragem de cada linha (794 ESMT, 797 Arena, 798 ESGON, 799 Graça):
  de 10 em 10 minutos quando há uma passagem prevista, e de 3 em 3 minutos enquanto houver um autocarro em direto
  (no máximo 80 pedidos por hora, normalmente 10 a 30). Para parar: `update public.rt_settings set sample_until = null;`
* Uma "previsão" igual à hora atual não é dada à app: o motor oficial mostra a hora atual quando perde o autocarro.
* Pode ser desligado no servidor a qualquer momento (`update public.rt_settings set enabled = false;`); a app passa
  a mostrar só o horário.
* É uma consulta a uma página pública, sem acordo formal: para uso alargado é preciso autorização da Barraqueiro
  Oeste / Card4B (ou um feed oficial).

## O que nunca é enviado

Nome, data de nascimento, contactos, casa/escola e outros sítios guardados, histórico de consultas, posição fora das
missões, percursos a pé, nem o rasto GPS contínuo (só as horas de passagem nas paragens).

## Durante quanto tempo

* As medições de viagem ficam **sem ligação à conta ao fim de 90 dias** (tarefa diária no servidor) e, antes disso,
  no momento em que a conta é apagada. Ficam como estatística anónima.
* **Apagar conta online** remove a alcunha, a turma, os pontos e a própria conta.

## O que se consegue responder

| Pergunta | Função no servidor |
|---|---|
| Que troços demoram mais do que o horário, a que horas? | `segment_stats` (mediana e percentil 85 vs. horário, tempo parado) |
| Que atraso é habitual em cada paragem e hora? | `stop_delay_stats` (usada pela app para "costuma +3 min") |
| Onde entram e saem as pessoas? Que paragens quase não são usadas? | `stop_demand` |
| De onde para onde se viaja? | `od_matrix` |
| A que horas e em que linhas o autocarro vai cheio ou quase vazio? | `occupancy_stats` |
| Como está a correr o piloto? | `admin_overview`, `admin_daily` |

Vários passageiros no mesmo autocarro contam como uma só observação. As funções de estatística (exceto
`stop_delay_stats` e as classificações) só respondem a contas com email confirmado que estejam na tabela `admins`.

## Limites honestos

* Só se mede o que acontece com alguém da app a bordo. Um autocarro sem utilizadores da app não aparece: "anda
  vazio" só se conclui com muita gente a usar a app, ou a partir das respostas de lotação de quem lá vai.
* A procura medida é a dos utilizadores da app (no piloto, alunos), não a de todos os passageiros.
* As horas do horário nas paragens intermédias são, em parte, interpoladas; a comparação mais fiável é nos pontos
  de controlo e no tempo total do troço.

## Menores

Os utilizadores do piloto são alunos. Recomenda-se informar os encarregados de educação (em Portugal, o consentimento
digital próprio é a partir dos 13 anos) e usar alcunhas que não identifiquem a pessoa.
