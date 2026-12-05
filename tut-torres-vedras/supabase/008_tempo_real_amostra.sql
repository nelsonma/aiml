-- Migrações "tut_tempo_real_amostra" e "…_amostra2": amostragem automática do tempo real durante o piloto, para estudar
-- (1) quando é que os autocarros aparecem em direto (que veículos, que linhas, a que horas), (2) quanto atrasam e
-- (3) se as previsões do motor oficial são de confiança (comparando-as com a posição GPS ao longo da volta).
-- A base de dados pergunta ao motor oficial por UMA paragem de cada linha (perto do fim da volta):
--   * de 10 em 10 minutos, e só quando há uma passagem prevista nos 35 min seguintes (senão, uma vez por hora);
--   * de 3 em 3 minutos enquanto essa linha tiver um autocarro em direto (para seguir a posição dele).
-- No pior caso (as 4 linhas com autocarro em direto) são 80 pedidos por hora; normalmente são 10 a 30.
-- Acaba sozinha na data rt_settings.sample_until. Para parar já:  update public.rt_settings set sample_until = null;
-- Resultados: rt_fetches (cada pedido: quantas previsões em direto e as horas de horário) e rt_observations
-- (cada previsão em direto: veículo, posição, hora prevista e hora de horário).

alter table public.rt_settings add column if not exists sample_until date;
update public.rt_settings set sample_until = date '2026-12-19' where id = 1 and sample_until is null;

drop function if exists public.rt_sample(text, text);

-- p_slot: minuto (0 a 9) em que esta linha é perguntada dentro de cada 10 minutos, para não irem todas ao mesmo tempo
create or replace function public.rt_sample(p_line text, p_stop text, p_slot int)
returns text
language plpgsql security definer
set search_path = public, extensions
as $$
declare
  st       rt_settings;
  v_now    timestamp := clock_timestamp() at time zone 'Europe/Lisbon';
  v_nowmin int := extract(hour from v_now)::int * 60 + extract(minute from v_now)::int;
  f        rt_fetches;
  v_next   int;
  r        jsonb;
begin
  select * into st from rt_settings where id = 1;
  if not coalesce(st.enabled, false) or st.sample_until is null or v_now::date > st.sample_until then return 'desligado'; end if;
  if v_nowmin < 5 * 60 + 50 or v_nowmin > 21 * 60 + 45 then return 'noite'; end if;
  -- último pedido de hoje para esta paragem (feito pela amostragem ou por uma app)
  select * into f from rt_fetches
   where line = p_line and stop_id = p_stop and (at at time zone 'Europe/Lisbon')::date = v_now::date
   order by at desc limit 1;
  if found and f.ok and f.live > 0 then
    -- há um autocarro em direto: segue-o de 3 em 3 minutos
    if f.at > clock_timestamp() - interval '170 seconds' then return 'espera'; end if;
  else
    if v_nowmin % 10 <> p_slot then return '-'; end if;
    -- nada em direto nem nenhuma passagem nos próximos 35 min (a volta ainda não começou, ou hoje não há autocarros):
    -- só volta a perguntar passada quase uma hora
    if found and f.ok and f.at > clock_timestamp() - interval '55 minutes' then
      select min(x) into v_next from unnest(f.planned) x where x >= v_nowmin - 5;
      if v_next is null or v_nowmin < v_next - 35 then return 'espera'; end if;
    end if;
  end if;
  r := rt_live_core(p_line, p_stop);
  return case when coalesce((r ->> 'ok')::boolean, false) then 'ok' else 'falhou' end;
end $$;

revoke all on function public.rt_sample(text, text, int) from public, anon, authenticated;

-- Paragens perto do fim de cada volta, onde a linha só passa uma vez: 794 ESMT, 797 ARENA, 798 ESGON, 799 GRACA.
-- (A 796 fica de fora: o motor oficial não tem as paragens dela.)
create or replace function public.rt_sample_tick()
returns text
language plpgsql security definer
set search_path = public, extensions
as $$
declare
  r record; v_out text := '';
begin
  for r in select * from (values ('794', 'ESMT', 1), ('797', 'ARENA', 3), ('798', 'ESGON', 5), ('799', 'GRACA', 7)) v(line, stop, slot) loop
    v_out := v_out || r.line || ':' || rt_sample(r.line, r.stop, r.slot) || ' ';
  end loop;
  return v_out;
end $$;

revoke all on function public.rt_sample_tick() from public, anon, authenticated;

-- Agendamento (pg_cron; as horas do cron são UTC, e a função confirma a hora de Lisboa): um tique por minuto,
-- e é a função que decide se é altura de perguntar por cada linha.
create extension if not exists pg_cron with schema pg_catalog;

select cron.unschedule(jobname) from cron.job where jobname in ('tut-rt-794', 'tut-rt-797', 'tut-rt-798', 'tut-rt-799');
select cron.schedule('tut-rt-amostra', '* 5-21 * * *', $$select public.rt_sample_tick()$$);
select cron.schedule('tut-rt-limpeza', '30 3 * * *', $$delete from cron.job_run_details where end_time < now() - interval '2 days'$$);
