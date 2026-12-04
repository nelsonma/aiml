with rep as (
  select line_id, stop_id, case when day_type = 'HOLIDAY' then 'SUNDAY' else coalesce(day_type, 'WEEKDAY') end as day_type, scheduled / 60 as hour,
         count(*) filter (where kind = 'BOARD' and gps_ok) as boardings,
         count(*) filter (where kind = 'ALIGHT' and gps_ok) as alightings,
         count(*) filter (where kind = 'NO_SHOW') as no_shows
  from public.time_reports
  where service_day >= (now() at time zone 'Europe/Lisbon')::date - {{dias}}
  group by 1, 2, 3, 4
), bus as (
  select line_id, stop_id, case when day_type = 'HOLIDAY' then 'SUNDAY' else coalesce(day_type, 'WEEKDAY') end as day_type, service_day, trip_id, seq,
         min(scheduled) / 60 as hour, avg(dep_sec - arr_sec) as dwell_sec
  from public.stop_passes
  where service_day >= (now() at time zone 'Europe/Lisbon')::date - {{dias}}
  group by 1, 2, 3, 4, 5, 6
), pas as (
  select line_id, stop_id, day_type, hour, count(dwell_sec) as passes,
         count(*) filter (where dwell_sec >= 15) as stopped
  from bus group by 1, 2, 3, 4
)
select line_id, stop_id, day_type, hour,
       coalesce(r.boardings, 0)::int as boardings, coalesce(r.alightings, 0)::int as alightings,
       coalesce(r.no_shows, 0)::int as no_shows,
       coalesce(p.passes, 0)::int as passes, coalesce(p.stopped, 0)::int as stopped
from rep r full join pas p using (line_id, stop_id, day_type, hour)
order by 1, 2, 3, 4
