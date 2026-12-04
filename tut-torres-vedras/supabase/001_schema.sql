-- TUT Modo Rota — base de dados partilhada (Supabase)
-- Correr uma vez no SQL Editor do projeto (pode voltar a correr-se: é idempotente).
--
-- Antes: Authentication › Sign In / Providers › ativar "Allow anonymous sign-ins".
-- Cada telemóvel entra como utilizador anónimo (sem email nem password); só guarda alcunha e código de turma.
-- A app usa apenas o URL do projeto e a chave "anon"/"publishable" (públicas). Nunca a service_role.

-- ---------------------------------------------------------------- perfis
create table if not exists public.profiles (
  id          uuid primary key references auth.users(id) on delete cascade,
  nickname    text not null check (char_length(nickname) between 2 and 20),
  group_code  text check (group_code ~ '^[A-Z0-9-]{2,12}$'),     -- turma/escola, ex.: "11B-MAD"
  created_at  timestamptz not null default now()
);
alter table public.profiles enable row level security;
drop policy if exists "own profile" on public.profiles;
create policy "own profile" on public.profiles
  for all to authenticated using (id = (select auth.uid())) with check (id = (select auth.uid()));

-- ---------------------------------------------------------------- pontos (XP)
-- Cada ganho de XP é um evento; o servidor limita por dia para não haver batota fácil.
create table if not exists public.xp_events (
  id          bigint generated always as identity primary key,
  user_id     uuid not null default auth.uid() references public.profiles(id) on delete cascade,
  day         date not null default (now() at time zone 'Europe/Lisbon')::date,
  amount      int  not null check (amount between 1 and 100),
  reason      text not null check (reason in ('mission','board','alight','verified','no_show','achievement','challenge')),
  ref         text check (char_length(ref) <= 80),               -- id da viagem/missão (evita duplicados)
  created_at  timestamptz not null default now(),
  unique (user_id, reason, ref)
);
create index if not exists xp_events_day on public.xp_events(day);
alter table public.xp_events enable row level security;
drop policy if exists "read own xp" on public.xp_events;
create policy "read own xp" on public.xp_events for select to authenticated using (user_id = (select auth.uid()));
drop policy if exists "add own xp" on public.xp_events;
create policy "add own xp" on public.xp_events for insert to authenticated
  with check (user_id = (select auth.uid()) and day = (now() at time zone 'Europe/Lisbon')::date);

create or replace function public.xp_daily_cap() returns trigger language plpgsql set search_path = public as $$
begin
  if (select coalesce(sum(amount), 0) from public.xp_events where user_id = new.user_id and day = new.day) + new.amount > 400 then
    raise exception 'Limite diário de XP atingido';
  end if;
  return new;
end $$;
drop trigger if exists xp_daily_cap on public.xp_events;
create trigger xp_daily_cap before insert on public.xp_events for each row execute function public.xp_daily_cap();

-- ---------------------------------------------------------------- relatórios de horário (Entrei / Saí / Não passou)
create table if not exists public.time_reports (
  id           bigint generated always as identity primary key,
  user_id      uuid not null default auth.uid() references public.profiles(id) on delete cascade,
  service_day  date not null,
  kind         text not null check (kind in ('BOARD','ALIGHT','NO_SHOW')),
  line_id      text not null check (char_length(line_id) <= 20),
  trip_id      text not null check (char_length(trip_id) <= 60),
  stop_id      text not null check (char_length(stop_id) <= 40),
  scheduled    int  not null check (scheduled between 0 and 1800),        -- minutos desde a meia-noite
  actual       int  check (actual between 0 and 1800),
  gps_ok       boolean not null,                                          -- estava perto da paragem
  accuracy_m   int  check (accuracy_m between 0 and 5000),
  app_version  text check (char_length(app_version) <= 20),
  created_at   timestamptz not null default now(),
  unique (user_id, service_day, kind, trip_id)
);
create index if not exists time_reports_line on public.time_reports(line_id, service_day);
alter table public.time_reports enable row level security;
drop policy if exists "read own reports" on public.time_reports;
create policy "read own reports" on public.time_reports for select to authenticated using (user_id = (select auth.uid()));
drop policy if exists "add own reports" on public.time_reports;
create policy "add own reports" on public.time_reports for insert to authenticated
  with check (user_id = (select auth.uid()) and service_day between (now() at time zone 'Europe/Lisbon')::date - 1
                                                     and (now() at time zone 'Europe/Lisbon')::date);

create or replace function public.reports_daily_cap() returns trigger language plpgsql set search_path = public as $$
begin
  if (select count(*) from public.time_reports where user_id = new.user_id and service_day = new.service_day) >= 30 then
    raise exception 'Limite diário de relatórios atingido';
  end if;
  return new;
end $$;
drop trigger if exists reports_daily_cap on public.time_reports;
create trigger reports_daily_cap before insert on public.time_reports for each row execute function public.reports_daily_cap();

-- ---------------------------------------------------------------- trajetos partilhados (link / QR)
create table if not exists public.shared_paths (
  code        text primary key default substr(md5(gen_random_uuid()::text), 1, 8),
  user_id     uuid not null default auth.uid() references public.profiles(id) on delete cascade,
  title       text not null check (char_length(title) <= 80),
  payload     jsonb not null check (octet_length(payload::text) <= 8000),  -- origem, destino, linhas, horas
  created_at  timestamptz not null default now(),
  expires_at  timestamptz not null default now() + interval '30 days'
);
alter table public.shared_paths enable row level security;
drop policy if exists "own paths" on public.shared_paths;
create policy "own paths" on public.shared_paths for all to authenticated
  using (user_id = (select auth.uid())) with check (user_id = (select auth.uid()));
-- quem tem o código pode abrir o trajeto (sem ver de quem é)
create or replace function public.get_shared_path(p_code text)
returns table (title text, payload jsonb, nickname text, created_at timestamptz)
language sql stable security definer set search_path = public as $$
  select s.title, s.payload, p.nickname, s.created_at
  from shared_paths s join profiles p on p.id = s.user_id
  where s.code = p_code and s.expires_at > now();
$$;

-- ---------------------------------------------------------------- classificações
-- period: 'week' (desde segunda-feira) ou 'all'. group: código da turma, ou nulo para todos.
create or replace function public.leaderboard(p_period text default 'week', p_group text default null, p_limit int default 50)
returns table (rank bigint, nickname text, group_code text, xp bigint, is_me boolean)
language sql stable security definer set search_path = public as $$
  with since as (
    select case when p_period = 'week'
      then date_trunc('week', now() at time zone 'Europe/Lisbon')::date else date '2000-01-01' end as d
  )
  select rank() over (order by sum(e.amount) desc), p.nickname, p.group_code, sum(e.amount), p.id = auth.uid()
  from xp_events e join profiles p on p.id = e.user_id, since
  where e.day >= since.d and (p_group is null or p.group_code = p_group)
  group by p.id, p.nickname, p.group_code
  order by 4 desc
  limit least(p_limit, 200);
$$;

-- turma contra turma (média por aluno ativo, para turmas grandes não ganharem só por serem grandes)
create or replace function public.group_leaderboard(p_period text default 'week')
returns table (rank bigint, group_code text, students bigint, xp bigint, xp_per_student int)
language sql stable security definer set search_path = public as $$
  with since as (
    select case when p_period = 'week'
      then date_trunc('week', now() at time zone 'Europe/Lisbon')::date else date '2000-01-01' end as d
  )
  select rank() over (order by sum(e.amount)::numeric / count(distinct p.id) desc), p.group_code,
         count(distinct p.id), sum(e.amount), (sum(e.amount) / count(distinct p.id))::int
  from xp_events e join profiles p on p.id = e.user_id, since
  where e.day >= since.d and p.group_code is not null
  group by p.group_code
  having count(distinct p.id) >= 2
  order by 5 desc;
$$;

-- ---------------------------------------------------------------- atrasos por linha (agregado, anónimo)
create or replace function public.line_delays(p_days int default 30)
returns table (line_id text, reports bigint, avg_delay_min numeric, late_5min_pct int, no_show bigint)
language sql stable security definer set search_path = public as $$
  select line_id,
         count(*) filter (where actual is not null),
         round(avg(actual - scheduled) filter (where actual is not null and gps_ok), 1),
         (100.0 * count(*) filter (where gps_ok and actual - scheduled >= 5)
               / nullif(count(*) filter (where gps_ok and actual is not null), 0))::int,
         count(*) filter (where kind = 'NO_SHOW')
  from time_reports
  where service_day >= (now() at time zone 'Europe/Lisbon')::date - least(p_days, 365)
  group by line_id order by line_id;
$$;

-- ---------------------------------------------------------------- apagar os meus dados (RGPD)
create or replace function public.delete_my_data() returns void
language sql security definer set search_path = public as $$
  delete from profiles where id = auth.uid();   -- apaga em cascata XP, relatórios e trajetos
$$;

-- permissões das funções: só utilizadores autenticados (inclui anónimos)
revoke all on function public.get_shared_path(text), public.leaderboard(text, text, int),
  public.group_leaderboard(text), public.line_delays(int), public.delete_my_data() from public, anon;
grant execute on function public.get_shared_path(text), public.leaderboard(text, text, int),
  public.group_leaderboard(text), public.line_delays(int), public.delete_my_data() to authenticated;
revoke all on function public.xp_daily_cap(), public.reports_daily_cap() from public, anon, authenticated;
create index if not exists shared_paths_user on public.shared_paths(user_id);
