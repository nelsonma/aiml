-- Migração "tut_convite": só entra na classificação (e só envia medições) quem tiver um código de convite válido.
-- O código não está neste ficheiro nem na app: fica só na tabela invite_codes, que só o dono do projeto vê.
--   Criar/trocar o código (no SQL Editor do Supabase):
--     insert into public.invite_codes(code, note) values ('NOVOCODIGO', 'amigos do Lucas');
--     update public.invite_codes set active = false where code = 'CODIGOANTIGO';   -- quem já entrou continua
--   Ver quem entrou com cada código:
--     select invite_code, count(*) from public.profiles group by 1;

create table if not exists public.invite_codes (
  code        text primary key check (code ~ '^[A-Z0-9]{4,16}$'),
  active      boolean not null default true,
  note        text check (char_length(note) <= 80),
  created_at  timestamptz not null default now()
);
alter table public.invite_codes enable row level security;          -- sem políticas: a app nunca lê esta tabela
revoke all on public.invite_codes from anon, authenticated;

alter table public.profiles add column if not exists invite_code text;

-- Ao criar o perfil: o código tem de existir e estar ativo. Depois de criado, o código do perfil não muda
-- (a app pode voltar a enviar o perfil para mudar alcunha/turma sem repetir o código).
create or replace function public.check_invite() returns trigger
language plpgsql security definer set search_path = public as $$
begin
  if tg_op = 'UPDATE' then
    new.invite_code := old.invite_code;
    return new;
  end if;
  if exists (select 1 from profiles where id = new.id) then return new; end if;
  new.invite_code := upper(regexp_replace(coalesce(new.invite_code, ''), '[^A-Za-z0-9]', '', 'g'));
  if not exists (select 1 from invite_codes where code = new.invite_code and active) then
    raise exception 'Código de convite inválido' using errcode = 'TUT01';
  end if;
  return new;
end $$;
revoke all on function public.check_invite() from public, anon, authenticated;

drop trigger if exists profiles_invite on public.profiles;
create trigger profiles_invite before insert or update on public.profiles
  for each row execute function public.check_invite();

-- Contas anónimas que nunca chegaram a ter perfil (ex.: código errado) são apagadas ao fim de 2 dias.
create or replace function public.clean_orphan_accounts() returns int
language sql security definer set search_path = public as $$
  with d as (
    delete from auth.users u
    where u.is_anonymous and u.created_at < now() - interval '2 days'
      and not exists (select 1 from public.profiles p where p.id = u.id)
    returning 1
  ) select count(*)::int from d;
$$;
revoke all on function public.clean_orphan_accounts() from public, anon, authenticated;

-- todos os dias às 03:27 (aplicado à parte, com a extensão pg_cron):
--   select cron.schedule('tut-clean-orphan-accounts', '27 3 * * *', $$select public.clean_orphan_accounts()$$);
