-- Migração "tut_tempo_real": tabelas para a hora prevista/posição dos autocarros em direto, pedida pelo servidor
-- (função rt_live, em 007_tempo_real_rpc.sql) ao motor de horários oficial da Barraqueiro Oeste. Experimental, só
-- enquanto o piloto tem poucas pessoas e sem autorização formal: os telemóveis nunca falam com a Barraqueiro.
--   Desligar tudo:            update public.rt_settings set enabled = false;
--   Limite de pedidos/minuto: update public.rt_settings set max_per_min = 10;
-- Nenhuma destas tabelas é lida diretamente pela app (RLS sem políticas): só a função rt_live.

create table if not exists public.rt_settings (
  id             int primary key default 1 check (id = 1),
  enabled        boolean not null default true,
  max_per_min    int not null default 20,       -- pedidos ao motor oficial por minuto, no total
  cache_sec      int not null default 20,       -- a mesma paragem+linha não é pedida outra vez antes disto
  session_uid    text,                          -- sessão da página oficial (como um browser)
  session_cookie text,
  session_at     timestamptz
);
insert into public.rt_settings(id) values (1) on conflict do nothing;

-- As nossas paragens ↔ paragens do motor oficial (zona + id), por linha. Gerado por proximidade (≤ 150 m).
create table if not exists public.rt_stop_map (
  stop_id      text not null,
  line         text not null,
  zone_id      int  not null,
  off_stop_id  int  not null,
  dist_m       int,
  primary key (stop_id, line)
);

create table if not exists public.rt_cache (
  key         text primary key,                 -- linha|paragem oficial
  fetched_at  timestamptz not null,
  payload     jsonb not null
);

-- Um registo por pedido ao motor oficial (para medir a carga e aprender os horários oficiais por paragem).
create table if not exists public.rt_fetches (
  id           bigint generated always as identity primary key,
  at           timestamptz not null default now(),
  line         text not null,
  stop_id      text not null,
  off_stop_id  int  not null,
  ok           boolean not null,
  live         int not null default 0,
  planned      int[]                             -- horas só programadas (minutos desde a meia-noite)
);
create index if not exists rt_fetches_at on public.rt_fetches(at);

-- Cada previsão em direto vista: é com isto que se mede quanto os autocarros atrasam.
create table if not exists public.rt_observations (
  id           bigint generated always as identity primary key,
  observed_at  timestamptz not null default now(),
  line         text not null,
  stop_id      text not null,                    -- a nossa paragem
  off_stop_id  int  not null,
  eta_min      int  not null,                    -- hora prevista de passagem (minutos desde a meia-noite, hora de Lisboa)
  vehicle      text,
  lat          double precision,
  lon          double precision
);
create index if not exists rt_observations_at on public.rt_observations(observed_at);

alter table public.rt_settings     enable row level security;
alter table public.rt_stop_map     enable row level security;
alter table public.rt_cache        enable row level security;
alter table public.rt_fetches      enable row level security;
alter table public.rt_observations enable row level security;
revoke all on public.rt_settings, public.rt_stop_map, public.rt_cache, public.rt_fetches, public.rt_observations from anon, authenticated;

-- O painel (administradores) pode ler as observações.
drop policy if exists rt_observations_admin on public.rt_observations;
create policy rt_observations_admin on public.rt_observations for select to authenticated using (public.is_admin());
grant select on public.rt_observations to authenticated;

insert into public.rt_stop_map(stop_id, line, zone_id, off_stop_id, dist_m) values
  ('TERM','794',4384,52149,33),
  ('GNR','794',4384,53138,50),
  ('TRIBUNAL','794',4384,52579,36),
  ('CAERO','794',24652,53143,39),
  ('ESGON','794',4384,52580,55),
  ('PQVALV','794',4384,173596,24),
  ('FUNDICAODO','794',4384,52024,18),
  ('RUAMANUELM','794',4384,173597,9),
  ('ACRAL','794',4322,52025,20),
  ('QPRIOR','794',4384,173598,20),
  ('JPEREIRA','794',4322,52026,11),
  ('LOURIC','794',4459,52569,1),
  ('LOURICEIRA','794',4459,52570,5),
  ('ARNEIROSRU','794',4416,52571,7),
  ('ORJARICARU','794',4478,52568,8),
  ('ORJARICA','794',4478,52567,21),
  ('ORJARICARU2','794',4478,52566,11),
  ('CATEFICARU','794',4307,52565,4),
  ('CATEFICA','794',4384,173600,27),
  ('EN8CRUZORJ','794',4384,173599,11),
  ('APECI','794',4384,53146,34),
  ('ESMT','794',4384,53139,13),
  ('VENERANDOM','794',4384,173618,10),
  ('CAMPODAVAR','794',4384,52136,6),
  ('TERM','796',4384,52149,33),
  ('GNR','796',4384,53138,50),
  ('TERM','797',4384,52149,33),
  ('GNR','797',4384,53138,50),
  ('TRIBUNAL','797',4384,173623,36),
  ('CASADOBENF','797',4384,53135,46),
  ('FISICA','797',4384,52142,16),
  ('ESCOLAHENR','797',4384,53131,8),
  ('INALVA5OUT','797',4384,53109,60),
  ('SCUT','797',4384,53118,10),
  ('SOERADCORR','797',4384,52138,2),
  ('ARENESCRUZ','797',4384,52141,48),
  ('BAIRRODEAR','797',4384,53142,4),
  ('SAOMIGUEL','797',4384,53123,15),
  ('DECATHLON','797',4384,52140,61),
  ('SARGELAREN','797',4376,52058,104),
  ('SARGETALHO','797',4376,52059,13),
  ('SARGECRUZO','797',4376,52060,14),
  ('SARGEQUINT','797',4376,52061,3),
  ('VARENES','797',24648,53132,33),
  ('JARDINSDEA','797',24648,53140,80),
  ('BAIRROPARO2','797',24649,53148,24),
  ('BAIRROPARO','797',24649,53149,49),
  ('ARENA','797',24654,53115,3),
  ('PARQUEDOCH','797',4384,53117,6),
  ('ESTACAOCP','797',4384,53109,3),
  ('HDELG','797',4384,173917,62),
  ('CAMPODAVAR','797',4384,52136,6),
  ('TERM','798',4384,52149,33),
  ('GNR','798',4384,53138,50),
  ('GRACA','798',24655,53147,57),
  ('SANTOSBERN','798',4384,53120,19),
  ('SANTOSBERN2','798',4384,53130,18),
  ('RUABOMBEIR','798',4384,53133,19),
  ('BAIRROFONT','798',4384,94465,3),
  ('ROTUNDADOS','798',4384,94466,2),
  ('ASSOCIACAO2','798',4384,53121,10),
  ('APECI','798',4384,53146,34),
  ('CLINICACUF','798',4384,53129,18),
  ('CSAUDE','798',24650,53145,8),
  ('BARROCAFEM','798',4384,53125,3),
  ('BARRO','798',4272,53126,4),
  ('MUNDOCRIAN','798',4272,53127,22),
  ('SERRAVILAC','798',4500,52492,7),
  ('SERRAV','798',4500,52493,79),
  ('SERRAVILAR','798',4500,147036,7),
  ('LARSAOJOSE','798',4384,53179,65),
  ('CAERO','798',24652,53143,39),
  ('ESGON','798',4384,52580,55),
  ('ESMT','798',4384,53139,13),
  ('TRIBUNAL','798',4384,173623,36),
  ('CAMPODAVAR','798',4384,52136,6),
  ('TERM','799',4384,52149,33),
  ('GNR','799',4384,53138,50),
  ('TRIBUNAL','799',4384,173623,36),
  ('CASADOBENF','799',4384,53135,46),
  ('FISICA','799',4384,52142,16),
  ('HDELG','799',4384,53136,63),
  ('ESTACAOCP','799',4384,53109,3),
  ('SCUT','799',4384,53118,10),
  ('SOERADCORR','799',4384,52138,2),
  ('ARENESCRUZ','799',4384,52141,48),
  ('RUAFERNAND','799',4384,53137,42),
  ('ZONACOMERC','799',4384,56596,5),
  ('ARENA','799',24654,53115,3),
  ('PARQUEDOCH','799',4384,173617,106),
  ('MATADOUROM','799',4384,52145,26),
  ('BAIRROPERN','799',4384,52144,3),
  ('HILAR','799',24653,53180,4),
  ('ESCOLAPADR','799',24653,53181,3),
  ('ASSOCIACAO','799',4384,53183,8),
  ('SALINASCAL','799',4384,53182,3),
  ('VALETERMIN','799',4384,52143,3),
  ('INALVA5OUT','799',4384,53116,14),
  ('GRACA5OUTU','799',24655,53119,2),
  ('GRACA','799',24655,53147,57),
  ('SANTOSBERN','799',4384,53120,19),
  ('SANTOSBERN2','799',4384,53130,18),
  ('CAMPODAVAR','799',4384,52136,6)
on conflict (stop_id, line) do update set zone_id = excluded.zone_id, off_stop_id = excluded.off_stop_id, dist_m = excluded.dist_m;
