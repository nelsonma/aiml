-- Migração "tut_admin_previsao": painel de administração, previsão de atrasos, envio até 7 dias depois.

-- ---------------------------------------------------------------- envio tolerante a telemóveis sem dados móveis
-- (os registos podem chegar até 7 dias depois da viagem)
drop policy if exists "add own reports" on public.time_reports;
create policy "add own reports" on public.time_reports for insert to authenticated
  with check (user_id = (select auth.uid()) and service_day between (now() at time zone 'Europe/Lisbon')::date - 7
                                                     and (now() at time zone 'Europe/Lisbon')::date);
drop policy if exists "add own passes" on public.stop_passes;
create policy "add own passes" on public.stop_passes for insert to authenticated
  with check (user_id = (select auth.uid()) and service_day between (now() at time zone 'Europe/Lisbon')::date - 7
                                                     and (now() at time zone 'Europe/Lisbon')::date);
drop policy if exists "add own occupancy" on public.occupancy_reports;
create policy "add own occupancy" on public.occupancy_reports for insert to authenticated
  with check (user_id = (select auth.uid()) and service_day between (now() at time zone 'Europe/Lisbon')::date - 7
                                                     and (now() at time zone 'Europe/Lisbon')::date);

-- ---------------------------------------------------------------- administradores (painel web)
-- Quem pode ver as estatísticas: contas com email confirmado que estejam nesta lista.
-- Acrescentar no SQL Editor:  insert into public.admins(email, note) values ('pessoa@exemplo.pt', 'quem é');
create table if not exists public.admins (
  email       text primary key check (email = lower(email)),
  note        text,
  created_at  timestamptz not null default now()
);
alter table public.admins enable row level security;   -- sem políticas: só o dono do projeto lê/escreve

create or replace function public.is_admin() returns boolean
language sql stable security definer set search_path = public as $$
  select coalesce((auth.jwt() ->> 'is_anonymous')::boolean, false) = false
     and exists (select 1 from admins a where a.email = lower(auth.jwt() ->> 'email'));
$$;

-- ---------------------------------------------------------------- previsão (usada pela app; só agregados com ≥3 autocarros)
-- Atraso habitual do autocarro em cada paragem, por linha / tipo de dia / hora.
create or replace function public.stop_delay_stats(p_days int default 60)
returns table (line_id text, stop_id text, day_type text, hour int, buses bigint, median_delay_sec int, p85_delay_sec int)
language sql stable security definer set search_path = public as $$
  with bus as (   -- vários passageiros no mesmo autocarro contam como uma observação
    select line_id, stop_id, day_type, service_day, trip_id, seq, min(scheduled) as scheduled,
           avg(coalesce(arr_sec, dep_sec)) - min(scheduled) * 60 as delay_sec
    from stop_passes
    where service_day >= (now() at time zone 'Europe/Lisbon')::date - least(p_days, 365)
    group by line_id, stop_id, day_type, service_day, trip_id, seq
  )
  select line_id, stop_id, day_type, scheduled / 60, count(*),
         (percentile_cont(0.5) within group (order by delay_sec))::int,
         (percentile_cont(0.85) within group (order by delay_sec))::int
  from bus where delay_sec between -900 and 3600
  group by 1, 2, 3, 4 having count(*) >= 3
  order by 1, 2, 3, 4;
$$;

-- ---------------------------------------------------------------- estatísticas para decisão (só administradores)

-- tempo real entre paragens consecutivas, por linha / tipo de dia / hora
create or replace function public.segment_stats(p_days int default 90)
returns table (line_id text, from_stop text, to_stop text, day_type text, hour int, buses bigint,
               sched_sec int, median_sec int, p85_sec int, median_dwell_sec int, avg_app_riders numeric)
language sql stable security definer set search_path = public as $$
  with seg as (
    select a.line_id, a.stop_id as from_stop, b.stop_id as to_stop, a.day_type, a.service_day, a.trip_id, a.seq,
           (b.scheduled - a.scheduled) * 60 as sched_sec,
           b.arr_sec - a.dep_sec as run_sec,
           b.dep_sec - b.arr_sec as dwell_sec,
           a.dep_sec, a.ride_id
    from stop_passes a join stop_passes b on b.ride_id = a.ride_id and b.seq = a.seq + 1
    where (select public.is_admin())
      and a.dep_sec is not null and b.arr_sec is not null and b.arr_sec > a.dep_sec and b.arr_sec - a.dep_sec < 3600
      and a.service_day >= (now() at time zone 'Europe/Lisbon')::date - least(p_days, 730)
  ), bus as (
    select line_id, from_stop, to_stop, day_type, service_day, trip_id, seq,
           min(sched_sec) as sched_sec, avg(run_sec) as run_sec, avg(dwell_sec) as dwell_sec,
           (avg(dep_sec) / 3600)::int as hour, count(distinct ride_id) as riders
    from seg group by line_id, from_stop, to_stop, day_type, service_day, trip_id, seq
  )
  select line_id, from_stop, to_stop, day_type, hour, count(*),
         min(sched_sec)::int,
         (percentile_cont(0.5) within group (order by run_sec))::int,
         (percentile_cont(0.85) within group (order by run_sec))::int,
         (percentile_cont(0.5) within group (order by dwell_sec) filter (where dwell_sec is not null))::int,
         round(avg(riders), 1)
  from bus group by line_id, from_stop, to_stop, day_type, hour
  order by line_id, from_stop, to_stop, day_type, hour;
$$;

-- procura e pontualidade por paragem: entradas, saídas e atraso, por linha / tipo de dia / hora
create or replace function public.stop_demand(p_days int default 90)
returns table (line_id text, stop_id text, day_type text, hour int, boardings bigint, alightings bigint,
               no_shows bigint, avg_delay_min numeric, p85_delay_min int)
language sql stable security definer set search_path = public as $$
  select line_id, stop_id, coalesce(day_type, 'WEEKDAY'), scheduled / 60,
         count(*) filter (where kind = 'BOARD' and gps_ok),
         count(*) filter (where kind = 'ALIGHT' and gps_ok),
         count(*) filter (where kind = 'NO_SHOW'),
         round(avg(actual - scheduled) filter (where actual is not null and gps_ok), 1),
         (percentile_cont(0.85) within group (order by actual - scheduled) filter (where actual is not null and gps_ok))::int
  from time_reports
  where (select public.is_admin())
    and service_day >= (now() at time zone 'Europe/Lisbon')::date - least(p_days, 730)
  group by 1, 2, 3, 4 order by 1, 2, 3, 4;
$$;

-- matriz origem-destino: de onde para onde as pessoas viajam
create or replace function public.od_matrix(p_days int default 90)
returns table (line_id text, from_stop text, to_stop text, day_type text, hour int, trips bigint)
language sql stable security definer set search_path = public as $$
  select b.line_id, b.stop_id, a.stop_id, coalesce(b.day_type, 'WEEKDAY'), b.scheduled / 60, count(*)
  from time_reports b join time_reports a on a.ride_id = b.ride_id and a.kind = 'ALIGHT'
  where (select public.is_admin())
    and b.kind = 'BOARD' and b.ride_id is not null and b.gps_ok and a.gps_ok
    and b.service_day >= (now() at time zone 'Europe/Lisbon')::date - least(p_days, 730)
  group by 1, 2, 3, 4, 5 order by 6 desc;
$$;

-- lotação por linha / paragem / tipo de dia / hora
create or replace function public.occupancy_stats(p_days int default 90)
returns table (line_id text, stop_id text, day_type text, hour int, answers bigint, avg_level numeric,
               standing_pct int, full_pct int)
language sql stable security definer set search_path = public as $$
  select line_id, stop_id, day_type, at_min / 60, count(*), round(avg(level), 2),
         (100.0 * count(*) filter (where level >= 3) / count(*))::int,
         (100.0 * count(*) filter (where level = 4) / count(*))::int
  from occupancy_reports
  where (select public.is_admin())
    and service_day >= (now() at time zone 'Europe/Lisbon')::date - least(p_days, 730)
  group by 1, 2, 3, 4 order by 1, 2, 3, 4;
$$;

-- resumo do piloto
create or replace function public.admin_overview()
returns table (users bigint, groups bigint, active_users_7d bigint, rides bigint, stop_passes bigint,
               occupancy_answers bigint, no_shows bigint, first_day date, last_day date)
language sql stable security definer set search_path = public as $$
  select (select count(*) from profiles),
         (select count(distinct group_code) from profiles where group_code is not null),
         (select count(distinct user_id) from xp_events where day >= (now() at time zone 'Europe/Lisbon')::date - 6),
         (select count(distinct ride_id) from time_reports where ride_id is not null),
         (select count(*) from stop_passes),
         (select count(*) from occupancy_reports),
         (select count(*) from time_reports where kind = 'NO_SHOW'),
         (select min(service_day) from time_reports),
         (select max(service_day) from time_reports)
  where (select public.is_admin());
$$;

-- atividade por dia
create or replace function public.admin_daily(p_days int default 60)
returns table (service_day date, rides bigint, riders bigint, boardings bigint, no_shows bigint, avg_delay_min numeric)
language sql stable security definer set search_path = public as $$
  select service_day, count(distinct ride_id), count(distinct user_id),
         count(*) filter (where kind = 'BOARD'), count(*) filter (where kind = 'NO_SHOW'),
         round(avg(actual - scheduled) filter (where actual is not null and gps_ok), 1)
  from time_reports
  where (select public.is_admin())
    and service_day >= (now() at time zone 'Europe/Lisbon')::date - least(p_days, 730)
  group by 1 order by 1;
$$;

revoke all on function public.is_admin(), public.stop_delay_stats(int), public.segment_stats(int), public.stop_demand(int),
  public.od_matrix(int), public.occupancy_stats(int), public.admin_overview(), public.admin_daily(int)
  from public, anon, authenticated;
grant execute on function public.is_admin(), public.stop_delay_stats(int), public.segment_stats(int), public.stop_demand(int),
  public.od_matrix(int), public.occupancy_stats(int), public.admin_overview(), public.admin_daily(int)
  to authenticated;
