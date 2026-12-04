select service_day::text as service_day, line_id, case when day_type = 'HOLIDAY' then 'SUNDAY' else coalesce(day_type, 'WEEKDAY') end as day_type,
       (count(distinct ride_id) filter (where kind <> 'NO_SHOW'))::int as rides,
       count(distinct user_id)::int as riders,
       (count(*) filter (where kind = 'BOARD'))::int as boardings,
       (count(*) filter (where kind = 'NO_SHOW'))::int as no_shows
from public.time_reports
where service_day >= (now() at time zone 'Europe/Lisbon')::date - {{dias}}
group by 1, 2, 3 order by 1, 2, 3
