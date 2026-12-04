select count(*)::int as participants, count(distinct group_code)::int as groups from public.profiles
