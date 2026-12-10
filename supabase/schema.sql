-- Digital Pantry: shared household sync.
-- Run once in Supabase → SQL Editor. Safe to re-run.

create table if not exists public.households (
  id uuid primary key default gen_random_uuid(),
  name text not null default 'Home',
  code text not null unique default upper(substr(md5(random()::text), 1, 6)),
  created_at timestamptz not null default now()
);

create table if not exists public.members (
  household_id uuid not null references public.households on delete cascade,
  user_id uuid not null references auth.users on delete cascade,
  email text,
  joined_at timestamptz not null default now(),
  primary key (household_id, user_id)
);
create index if not exists members_user_idx on public.members (user_id);

-- One JSON document per kind of data: items, shopping, favourites, plan, feedback, settings.
create table if not exists public.household_data (
  household_id uuid not null references public.households on delete cascade,
  kind text not null,
  data jsonb not null,
  updated_at timestamptz not null default now(),
  updated_by uuid default auth.uid(),
  primary key (household_id, kind)
);

create or replace function public.touch_updated_at() returns trigger language plpgsql as $$
begin new.updated_at = now(); new.updated_by = auth.uid(); return new; end $$;

drop trigger if exists household_data_touch on public.household_data;
create trigger household_data_touch before insert or update on public.household_data
  for each row execute function public.touch_updated_at();

-- Row level security: you only ever see your own household.
create or replace function public.is_member(h uuid) returns boolean
  language sql stable security definer set search_path = public as $$
  select exists (select 1 from members where household_id = h and user_id = (select auth.uid()))
$$;

alter table public.households enable row level security;
alter table public.members enable row level security;
alter table public.household_data enable row level security;

drop policy if exists "members see household" on public.households;
create policy "members see household" on public.households for select to authenticated using (public.is_member(id));
drop policy if exists "members see members" on public.members;
create policy "members see members" on public.members for select to authenticated using (public.is_member(household_id));
drop policy if exists "members use data" on public.household_data;
create policy "members use data" on public.household_data for all to authenticated
  using (public.is_member(household_id)) with check (public.is_member(household_id));

-- A person belongs to one household at a time.
create or replace function public.create_household(hname text default 'Home')
  returns table (id uuid, code text) language plpgsql security definer set search_path = public as $$
declare h public.households;
begin
  if auth.uid() is null then raise exception 'Sign in first'; end if;
  delete from members where user_id = auth.uid();
  insert into households (name) values (coalesce(nullif(hname, ''), 'Home')) returning * into h;
  insert into members (household_id, user_id, email) values (h.id, auth.uid(), auth.jwt() ->> 'email');
  return query select h.id, h.code;
end $$;

create or replace function public.join_household(join_code text)
  returns uuid language plpgsql security definer set search_path = public as $$
declare hid uuid;
begin
  if auth.uid() is null then raise exception 'Sign in first'; end if;
  select h.id into hid from households h where h.code = upper(trim(join_code));
  if hid is null then raise exception 'No household with that code'; end if;
  delete from members where user_id = auth.uid() and household_id <> hid;
  insert into members (household_id, user_id, email) values (hid, auth.uid(), auth.jwt() ->> 'email')
    on conflict do nothing;
  return hid;
end $$;

create or replace function public.leave_household()
  returns void language sql security definer set search_path = public as $$
  delete from members where user_id = auth.uid();
$$;

create or replace function public.my_household()
  returns table (id uuid, code text, name text, members text[])
  language sql stable security definer set search_path = public as $$
  select h.id, h.code, h.name, array(select coalesce(m2.email, 'member') from members m2 where m2.household_id = h.id order by m2.joined_at)
  from households h join members m on m.household_id = h.id
  where m.user_id = auth.uid()
  limit 1
$$;

revoke all on function public.create_household(text), public.join_household(text), public.leave_household(), public.my_household(), public.is_member(uuid) from public, anon;
grant execute on function public.create_household(text), public.join_household(text), public.leave_household(), public.my_household(), public.is_member(uuid) to authenticated;
grant select, insert, update, delete on public.household_data to authenticated;
grant select on public.households, public.members to authenticated;
