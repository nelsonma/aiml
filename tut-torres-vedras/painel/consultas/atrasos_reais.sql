with bus as (
  select line_id, stop_id, case when day_type = 'HOLIDAY' then 'SUNDAY' else coalesce(day_type, 'WEEKDAY') end as day_type,
         service_day, trip_id, seq, min(scheduled) as scheduled,
         avg(case when seq = 0 then coalesce(dep_sec, arr_sec) else coalesce(arr_sec, dep_sec) end) - min(scheduled) * 60 as delay_sec
  from public.stop_passes
  where service_day >= (now() at time zone 'Europe/Lisbon')::date - {{dias}}
  group by 1, 2, 3, 4, 5, 6
)
select line_id, stop_id, day_type, scheduled / 60 as hour, count(*)::int as buses,
       round(sum(delay_sec))::int as delay_sum_sec,
       round(percentile_cont(0.5) within group (order by delay_sec))::int as median_delay_sec,
       (count(*) filter (where delay_sec between -60 and 180))::int as on_time
from bus where delay_sec between -900 and 3600
group by 1, 2, 3, 4 order by 1, 2, 3, 4
