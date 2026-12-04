-- Migração "tut_decision_data" (aplicada em 2026-12-04).
-- Dados para decisão: tempos entre paragens, lotação, procura por paragem (origem-destino).
-- As medições de viagem ficam sem ligação à conta quando esta é apagada (ou ao fim de 90 dias).

-- XP: mais um motivo e limite diário um pouco maior
alter table public.xp_events drop constraint if exists xp_events_reason_check;
alter table public.xp_events add constraint xp_events_reason_check
  check (reason in ('mission','board','alight','verified','no_show','achievement','challenge','occupancy','sync'));
create or replace function public.xp_daily_cap() returns trigger language plpgsql set search_path = public as $$
begin
  if (select coalesce(sum(amount), 0) from public.xp_events where user_id = new.user_id and day = new.day) + new.amount > 600 then
    raise exception 'Limite diário de XP atingido';
  end if;
  return new;
end $$;

-- relatórios de horário: identificador da viagem do passageiro, tipo de dia, anonimização
alter table public.time_reports add column if not exists ride_id uuid;
alter table public.time_reports add column if not exists day_type text
  check (day_type in ('WEEKDAY','SATURDAY','SUNDAY','HOLIDAY'));
alter table public.time_reports alter column user_id drop not null;
alter table public.time_reports drop constraint if exists time_reports_user_id_fkey;
alter table public.time_reports add constraint time_reports_user_id_fkey
  foreign key (user_id) references public.profiles(id) on delete set null;
create index if not exists time_reports_ride on public.time_reports(ride_id);
create index if not exists time_reports_user on public.time_reports(user_id);

-- passagem do autocarro em cada paragem do percurso feito (chegada e partida, em segundos desde a meia-noite)
create table if not exists public.stop_passes (
  id           bigint generated always as identity primary key,
  user_id      uuid default auth.uid() references public.profiles(id) on delete set null,
  ride_id      uuid not null,
  service_day  date not null,
  day_type     text not null check (day_type in ('WEEKDAY','SATURDAY','SUNDAY','HOLIDAY')),
  line_id      text not null check (char_length(line_id) <= 20),
  trip_id      text not null check (char_length(trip_id) <= 60),
  stop_id      text not null check (char_length(stop_id) <= 40),
  seq          int  not null check (seq between 0 and 300),          -- posição da paragem na viagem
  scheduled    int  not null check (scheduled between 0 and 1800),   -- minutos (horário)
  arr_sec      int  check (arr_sec between 0 and 108000),            -- chegada real à paragem
  dep_sec      int  check (dep_sec between 0 and 108000),            -- partida real da paragem
  accuracy_m   int  check (accuracy_m between 0 and 5000),
  app_version  text check (char_length(app_version) <= 20),
  created_at   timestamptz not null default now(),
  check (arr_sec is not null or dep_sec is not null),
  unique (ride_id, seq)
);
create index if not exists stop_passes_trip on public.stop_passes(service_day, trip_id, seq);
create index if not exists stop_passes_line on public.stop_passes(line_id, service_day);
create index if not exists stop_passes_user on public.stop_passes(user_id);
alter table public.stop_passes enable row level security;
drop policy if exists "read own passes" on public.stop_passes;
create policy "read own passes" on public.stop_passes for select to authenticated using (user_id = (select auth.uid()));
drop policy if exists "add own passes" on public.stop_passes;
create policy "add own passes" on public.stop_passes for insert to authenticated
  with check (user_id = (select auth.uid()) and service_day between (now() at time zone 'Europe/Lisbon')::date - 1
                                                     and (now() at time zone 'Europe/Lisbon')::date);

-- lotação indicada pelo passageiro (1 vazio, 2 lugares sentados, 3 só em pé, 4 cheio)
create table if not exists public.occupancy_reports (
  id           bigint generated always as identity primary key,
  user_id      uuid default auth.uid() references public.profiles(id) on delete set null,
  ride_id      uuid not null,
  service_day  date not null,
  day_type     text not null check (day_type in ('WEEKDAY','SATURDAY','SUNDAY','HOLIDAY')),
  line_id      text not null check (char_length(line_id) <= 20),
  trip_id      text not null check (char_length(trip_id) <= 60),
  stop_id      text not null check (char_length(stop_id) <= 40),     -- paragem onde entrou / onde respondeu
  seq          int  not null check (seq between 0 and 300),
  level        smallint not null check (level between 1 and 4),
  at_min       int  not null check (at_min between 0 and 1800),
  created_at   timestamptz not null default now(),
  unique (ride_id, stop_id)
);
create index if not exists occupancy_line on public.occupancy_reports(line_id, service_day);
create index if not exists occupancy_user on public.occupancy_reports(user_id);
alter table public.occupancy_reports enable row level security;
drop policy if exists "read own occupancy" on public.occupancy_reports;
create policy "read own occupancy" on public.occupancy_reports for select to authenticated using (user_id = (select auth.uid()));
drop policy if exists "add own occupancy" on public.occupancy_reports;
create policy "add own occupancy" on public.occupancy_reports for insert to authenticated
  with check (user_id = (select auth.uid()) and service_day between (now() at time zone 'Europe/Lisbon')::date - 1
                                                     and (now() at time zone 'Europe/Lisbon')::date);

-- limites diários (anti-abuso)
create or replace function public.passes_daily_cap() returns trigger language plpgsql set search_path = public as $$
begin
  if (select count(*) from public.stop_passes where user_id = new.user_id and service_day = new.service_day) >= 800 then
    raise exception 'Limite diário de passagens atingido';
  end if;
  return new;
end $$;
drop trigger if exists passes_daily_cap on public.stop_passes;
create trigger passes_daily_cap before insert on public.stop_passes for each row execute function public.passes_daily_cap();
create or replace function public.occupancy_daily_cap() returns trigger language plpgsql set search_path = public as $$
begin
  if (select count(*) from public.occupancy_reports where user_id = new.user_id and service_day = new.service_day) >= 60 then
    raise exception 'Limite diário de registos de lotação atingido';
  end if;
  return new;
end $$;
drop trigger if exists occupancy_daily_cap on public.occupancy_reports;
create trigger occupancy_daily_cap before insert on public.occupancy_reports for each row execute function public.occupancy_daily_cap();
revoke all on function public.passes_daily_cap(), public.occupancy_daily_cap() from public, anon, authenticated;

-- As funções de estatística (segment_stats, stop_demand, od_matrix, occupancy_stats) foram criadas aqui e
-- substituídas em 003_admin_previsao.sql (versão atual, só para administradores).

-- desligar as medições antigas da conta -> ficam anónimas
create or replace function public.anonymize_old_rides(p_days int default 90) returns void
language sql security definer set search_path = public as $$
  update time_reports set user_id = null where user_id is not null and created_at < now() - make_interval(days => p_days);
  update stop_passes set user_id = null where user_id is not null and created_at < now() - make_interval(days => p_days);
  update occupancy_reports set user_id = null where user_id is not null and created_at < now() - make_interval(days => p_days);
$$;
revoke all on function public.anonymize_old_rides(int) from public, anon, authenticated;

-- todos os dias às 03:17 (aplicado à parte, com a extensão pg_cron):
--   create extension if not exists pg_cron;
--   select cron.schedule('tut-anonymize-old-rides', '17 3 * * *', $$select public.anonymize_old_rides(90)$$);
