select b.line_id, b.stop_id as from_stop, a.stop_id as to_stop,
       case when b.day_type = 'HOLIDAY' then 'SUNDAY' else coalesce(b.day_type, 'WEEKDAY') end as day_type,
       b.scheduled / 60 as hour, count(*)::int as trips
from public.time_reports b
join public.time_reports a on a.ride_id = b.ride_id and a.kind = 'ALIGHT'
where b.kind = 'BOARD' and b.ride_id is not null and a.stop_id <> b.stop_id
  and b.service_day >= (now() at time zone 'Europe/Lisbon')::date - {{dias}}
group by 1, 2, 3, 4, 5 order by trips desc, 1, 2, 3 limit 3000
