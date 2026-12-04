select line_id, case when day_type = 'HOLIDAY' then 'SUNDAY' else coalesce(day_type, 'WEEKDAY') end as day_type, at_min / 60 as hour, level::int as level, count(*)::int as answers
from public.occupancy_reports
where service_day >= (now() at time zone 'Europe/Lisbon')::date - {{dias}}
group by 1, 2, 3, 4 order by 1, 2, 3, 4
