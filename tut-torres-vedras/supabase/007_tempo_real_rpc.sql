-- Migração "tut_tempo_real_rpc": função rt_live, que a app chama (RPC) para saber a hora prevista e a posição dos
-- autocarros em direto. É a base de dados que pede ao motor de horários oficial da Barraqueiro Oeste (extensão http),
-- com cache e limite de pedidos por minuto; os telemóveis nunca falam com a Barraqueiro.
-- (Uma Edge Function não serve: o servidor deles só aceita cifras TLS antigas, que o Deno não suporta.)
--
--   select public.rt_live('799', 'ARENA');   -- pede essa paragem+linha (se não estiver em cache) e devolve também "recent"
--   select public.rt_live();                 -- só o que foi visto em direto nos últimos 50 min (não faz pedidos fora)
-- Resposta: { enabled, at, mapped, ok, busy, live: [{eta, sched, back, next, tail, vehicle, lat, lon}], planned: [min],
--             recent: [{line, stop, eta, sched, back, next, vehicle, lat, lon, at}] }
--   "sched" é a hora de horário oficial dessa passagem (nulo se ainda não foi vista como horário hoje): atraso = eta - sched.
--   eta/planned/next: minutos desde a meia-noite (hora de Lisboa); "next" é a hora de horário que vem a seguir na lista
--   oficial e "back" quantas posições antes dela está a previsão: a app usa-os para saber a que passagem corresponde.

create extension if not exists http with schema extensions;

alter table public.rt_observations add column if not exists back int;
alter table public.rt_observations add column if not exists next_planned int;
-- hora de horário oficial dessa passagem, quando se sabe (atraso = eta_min - sched_min)
alter table public.rt_observations add column if not exists sched_min int;

-- Lê a lista de horas devolvida pelo motor oficial (botões <input value="HH:MM">, pela ordem do horário).
-- Os botões com MarkETA('veículo', lat, lon) são previsões em direto; os outros são horas de horário.
-- "next" é a hora de horário que vem a seguir na lista e "back" quantas posições antes dela está a previsão;
-- "tail" é a posição a contar do fim da lista (1 = último autocarro do dia), que identifica a passagem ao longo do dia.
create or replace function public.rt_parse(p_html text)
returns jsonb
language plpgsql immutable
set search_path = public
as $$
declare
  v_tag text; v_hm text[]; v_em text[];
  v_items jsonb := '[]'::jsonb; v_it jsonb; v_n int; v_i int; v_j int;
  v_live jsonb := '[]'::jsonb; v_planned jsonb := '[]'::jsonb;
begin
  for v_tag in select (regexp_matches(p_html, '<input[^>]*>', 'g'))[1] loop
    v_hm := regexp_match(v_tag, 'value="(\d{1,2}):(\d{2})"');
    continue when v_hm is null;
    v_em := regexp_match(v_tag, 'MarkETA\(this,\s*(?:&#39;|'')([^&'']*)(?:&#39;|''),\s*(-?[\d.]+),\s*(-?[\d.]+)\)');
    v_items := v_items || jsonb_build_object('t', v_hm[1]::int * 60 + v_hm[2]::int, 'live', v_em is not null,
                                             'vehicle', v_em[1], 'lat', v_em[2]::float8, 'lon', v_em[3]::float8);
  end loop;
  v_n := jsonb_array_length(v_items);
  for v_i in 0 .. v_n - 1 loop
    v_it := v_items -> v_i;
    if not (v_it ->> 'live')::boolean then
      v_planned := v_planned || (v_it -> 't');
    else
      v_j := v_i + 1;
      while v_j < v_n and (v_items -> v_j ->> 'live')::boolean loop v_j := v_j + 1; end loop;
      v_live := v_live || jsonb_build_object('eta', v_it -> 't', 'back', v_j - v_i, 'tail', v_n - v_i,
                                             'next', case when v_j < v_n then v_items -> v_j -> 't' end,
                                             'vehicle', v_it -> 'vehicle', 'lat', v_it -> 'lat', 'lon', v_it -> 'lon');
    end if;
  end loop;
  return jsonb_build_object('live', v_live, 'planned', v_planned);
end $$;

revoke all on function public.rt_parse(text) from public, anon, authenticated;

-- O trabalho todo (sem verificar quem chama): só para uso interno — rt_live (a app) e rt_sample (amostragem, ver 008).
create or replace function public.rt_live_core(p_line text default null, p_stop text default null)
returns jsonb
language plpgsql security definer
set search_path = public, extensions
set statement_timeout = '30s'
as $$
declare
  c_base constant text := 'https://myinfo.4cloud.pt/IP/MotorBusca/BarraqueiroOeste';
  c_ua   constant text := 'TUT-Modo-Rota/1.0 (piloto de estudantes, Torres Vedras)';
  st        rt_settings;
  m         rt_stop_map;
  c         rt_cache;
  v_out     jsonb;
  v_key     text;
  v_linekey text;
  v_age     double precision;
  v_count   int;
  v_ok      boolean := true;
  v_d       text;
  v_try     int;
  v_resp    http_response;
  v_it      jsonb;
  v_live    jsonb := '[]'::jsonb;
  v_planned int[] := '{}';
  v_seen    int := 0;
  v_nowmin  int;
begin
  select * into st from rt_settings where id = 1;
  v_out := jsonb_build_object('enabled', coalesce(st.enabled, false), 'at', extract(epoch from clock_timestamp())::bigint,
                              'live', '[]'::jsonb, 'planned', '[]'::jsonb, 'recent', '[]'::jsonb);
  if not coalesce(st.enabled, false) then return v_out; end if;

  v_linekey := case p_line when '794' then '56086|GOING' when '796' then '56088|GOING' when '797' then '56090|GOING'
                           when '798' then '56092|GOING' when '799' then '56094|GOING' end;
  if v_linekey is not null and p_stop is not null then
    select * into m from rt_stop_map where stop_id = p_stop and line = p_line;
    if not found then
      v_out := v_out || jsonb_build_object('mapped', false);
    else
      v_key := p_line || '|' || m.off_stop_id;
      select * into c from rt_cache where key = v_key;
      v_age := case when c.key is null then null else extract(epoch from clock_timestamp() - c.fetched_at) end;
      select count(*) into v_count from rt_fetches where at > clock_timestamp() - interval '60 seconds';
      if v_age is not null and v_age < st.cache_sec then
        v_out := v_out || c.payload || jsonb_build_object('mapped', true, 'ok', true);
      elsif v_count >= st.max_per_min or not pg_try_advisory_xact_lock(hashtext('rt_live')) then
        -- limite atingido, ou outro pedido a decorrer: devolve o último valor, se for recente
        v_out := v_out || (case when v_age < 120 then c.payload else '{}'::jsonb end) || jsonb_build_object('mapped', true, 'busy', true);
      else
        begin
          perform http_set_curlopt('CURLOPT_TIMEOUT_MS', '15000');
          for v_try in 1..2 loop
            -- sessão da página oficial (como um browser): nova se não houver, se tiver mais de 15 min, ou na 2.ª tentativa
            if st.session_uid is null or st.session_at is null or st.session_at < clock_timestamp() - interval '15 minutes' or v_try = 2 then
              v_resp := http(('GET', c_base || '/Search.aspx', array[http_header('User-Agent', c_ua)], null, null)::http_request);
              st.session_uid := substring(v_resp.content from 'hfPageUniqueId" value="([^"]+)"');
              if v_resp.status <> 200 or st.session_uid is null then raise exception 'página oficial sem sessão (HTTP %)', v_resp.status; end if;
              select string_agg(split_part(h.value, ';', 1), '; ') into st.session_cookie
                from unnest(v_resp.headers) h where lower(h.field) = 'set-cookie';
              st.session_at := clock_timestamp();
              update rt_settings set session_uid = st.session_uid, session_cookie = st.session_cookie, session_at = st.session_at where id = 1;
            end if;
            v_resp := http(('POST', c_base || '/Search.aspx/GetNextSchedules',
              array[http_header('User-Agent', c_ua), http_header('Cookie', coalesce(st.session_cookie, ''))],
              'application/json; charset=utf-8',
              jsonb_build_object('pageUniqueId', st.session_uid, 'origin', m.zone_id || '_' || m.off_stop_id,
                                 'destination', '0', 'lineKey', v_linekey)::text)::http_request);
            if v_resp.status <> 200 then raise exception 'motor oficial: HTTP %', v_resp.status; end if;
            v_d := (v_resp.content::jsonb) ->> 'd';
            -- sem resposta com uma sessão que já tem uns minutos: pode ter caducado; tenta uma vez com sessão nova
            exit when length(coalesce(v_d, '')) > 1 or st.session_at > clock_timestamp() - interval '5 minutes';
          end loop;
          if length(coalesce(v_d, '')) > 1 then
            v_it := rt_parse(split_part(v_d, '||', 1));
            -- hora de horário oficial de cada previsão ("sched"): a que estava nessa posição da lista (a contar do fim)
            -- no último pedido de hoje em que essa passagem ainda aparecia como horário. Atraso = eta - sched.
            select coalesce(jsonb_agg(l || jsonb_build_object('sched', (
                     select case when f.planned[array_length(f.planned, 1) - (l ->> 'tail')::int + 1] between (l ->> 'eta')::int - 60 and (l ->> 'eta')::int + 5
                                 then f.planned[array_length(f.planned, 1) - (l ->> 'tail')::int + 1] end
                     from rt_fetches f
                     where f.line = p_line and f.off_stop_id = m.off_stop_id and f.ok
                       and f.at > clock_timestamp() - interval '20 hours'
                       and (f.at at time zone 'Europe/Lisbon')::date = (clock_timestamp() at time zone 'Europe/Lisbon')::date
                       and array_length(f.planned, 1) >= (l ->> 'tail')::int
                     order by f.at desc limit 1)) order by ord), '[]'::jsonb)
              into v_live from jsonb_array_elements(v_it -> 'live') with ordinality as t(l, ord);
            select coalesce(array_agg(x::int), '{}') into v_planned from jsonb_array_elements_text(v_it -> 'planned') x;
            insert into rt_observations(line, stop_id, off_stop_id, eta_min, vehicle, lat, lon, back, next_planned, sched_min)
              select p_line, p_stop, m.off_stop_id, (l ->> 'eta')::int, l ->> 'vehicle', (l ->> 'lat')::float8, (l ->> 'lon')::float8,
                     (l ->> 'back')::int, (l ->> 'next')::int, (l ->> 'sched')::int
              from jsonb_array_elements(v_live) l;
            v_seen := jsonb_array_length(v_live);
            -- Uma "previsão" igual à hora atual (ou anterior) não é previsão: quando o motor oficial perde o autocarro
            -- de vista, mostra a hora atual em todas as paragens, até nas que ele já passou. Fica guardada em
            -- rt_observations (para estudo), mas não é dada à app.
            v_nowmin := extract(hour from clock_timestamp() at time zone 'Europe/Lisbon')::int * 60
                      + extract(minute from clock_timestamp() at time zone 'Europe/Lisbon')::int;
            select coalesce(jsonb_agg(l order by ord), '[]'::jsonb) into v_live
              from jsonb_array_elements(v_live) with ordinality as t(l, ord) where (l ->> 'eta')::int > v_nowmin;
          end if;
          insert into rt_cache(key, fetched_at, payload)
            values (v_key, clock_timestamp(), jsonb_build_object('live', v_live, 'planned', to_jsonb(v_planned)))
            on conflict (key) do update set fetched_at = excluded.fetched_at, payload = excluded.payload;
        exception when others then
          v_ok := false; v_live := '[]'::jsonb; v_planned := '{}'; v_seen := 0;
          raise warning 'rt_live % %: %', p_line, p_stop, sqlerrm;
        end;
        insert into rt_fetches(line, stop_id, off_stop_id, ok, live, planned)
          values (p_line, p_stop, m.off_stop_id, v_ok, v_seen, v_planned);  -- "live" conta tudo o que o motor marcou em direto
        v_out := v_out || jsonb_build_object('mapped', true, 'ok', v_ok, 'live', v_live, 'planned', to_jsonb(v_planned));
      end if;
    end if;
  end if;

  -- o que foi visto em direto há pouco (a observação mais recente de cada passagem: linha, paragem, veículo e posição no horário)
  v_out := v_out || jsonb_build_object('recent', coalesce((
    select jsonb_agg(jsonb_build_object('line', o.line, 'stop', o.stop_id, 'eta', o.eta_min, 'back', o.back, 'next', o.next_planned, 'sched', o.sched_min,
                                        'vehicle', o.vehicle, 'lat', o.lat, 'lon', o.lon, 'at', extract(epoch from o.observed_at)::bigint))
    from (select distinct on (line, stop_id, vehicle, next_planned, back) * from rt_observations
          where observed_at > clock_timestamp() - interval '50 minutes'
            and eta_min > extract(hour from observed_at at time zone 'Europe/Lisbon')::int * 60
                        + extract(minute from observed_at at time zone 'Europe/Lisbon')::int
          order by line, stop_id, vehicle, next_planned, back, observed_at desc limit 80) o), '[]'::jsonb));
  return v_out;
end $$;

revoke all on function public.rt_live_core(text, text) from public, anon, authenticated;

-- O que a app chama: só para quem entrou na classificação.
create or replace function public.rt_live(p_line text default null, p_stop text default null)
returns jsonb
language plpgsql security definer
set search_path = public, extensions
set statement_timeout = '30s'
as $$
begin
  if auth.uid() is null or not exists (select 1 from profiles where id = auth.uid()) then
    raise exception 'Só para quem entrou na classificação' using errcode = 'TUT02';
  end if;
  return rt_live_core(p_line, p_stop);
end $$;

revoke all on function public.rt_live(text, text) from public, anon;
grant execute on function public.rt_live(text, text) to authenticated;
