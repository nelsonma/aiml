with seg as (
  select a.line_id, a.stop_id as from_stop, b.stop_id as to_stop,
         case when a.day_type = 'HOLIDAY' then 'SUNDAY' else a.day_type end as day_type,
         a.service_day, a.trip_id, a.seq,
         (b.scheduled - a.scheduled) * 60 as sched_sec,
         b.arr_sec - a.dep_sec as run_sec,
         b.dep_sec - b.arr_sec as dwell_sec,
         a.dep_sec
  from public.stop_passes a
  join public.stop_passes b on b.ride_id = a.ride_id and b.seq = a.seq + 1
  where a.dep_sec is not null and b.arr_sec is not null
    and b.arr_sec > a.dep_sec and b.arr_sec - a.dep_sec < 3600
    and a.service_day >= (now() at time zone 'Europe/Lisbon')::date - {{dias}}
), bus as (
  select line_id, from_stop, to_stop, day_type, service_day, trip_id, seq,
         min(sched_sec) as sched_sec, avg(run_sec) as run_sec, avg(dwell_sec) as dwell_sec,
         floor(avg(dep_sec) / 3600)::int as hour
  from seg group by 1, 2, 3, 4, 5, 6, 7
)
select line_id, from_stop, to_stop, day_type, hour, count(*)::int as buses,
       round(avg(sched_sec))::int as sched_sec,
       round(percentile_cont(0.5) within group (order by run_sec))::int as median_sec,
       round(percentile_cont(0.85) within group (order by run_sec))::int as p85_sec,
       round(percentile_cont(0.5) within group (order by dwell_sec))::int as dwell_sec
from bus group by 1, 2, 3, 4, 5 order by 1, 2, 3, 4, 5
