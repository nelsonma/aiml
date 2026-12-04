-- Migração "tut_delete_account": "Apagar conta online" apaga o perfil (pontos e trajetos partilhados em cascata;
-- as medições de viagem ficam sem ligação à conta) e a própria conta anónima.
create or replace function public.delete_my_data() returns void
language sql security definer set search_path = public as $$
  delete from public.profiles where id = auth.uid();
  delete from auth.users where id = auth.uid() and is_anonymous;
$$;
revoke all on function public.delete_my_data() from public, anon;
grant execute on function public.delete_my_data() to authenticated;
