create table if not exists public.devices (
  id text primary key,
  owner_id uuid not null references auth.users(id) on delete cascade,
  model text not null,
  os_version text,
  public_key text,
  battery integer,
  latitude double precision,
  longitude double precision,
  service_status text,
  last_seen timestamptz not null default now(),
  stolen_mode boolean not null default false,
  location_tracking_enabled boolean not null default false,
  auto_capture_enabled boolean not null default false,
  alarm_active boolean not null default false
);

alter table public.devices add column if not exists public_key text;
alter table public.devices add column if not exists owner_id uuid references auth.users(id) on delete cascade;
alter table public.devices add column if not exists model text;
alter table public.devices add column if not exists os_version text;
alter table public.devices add column if not exists battery integer;
alter table public.devices add column if not exists latitude double precision;
alter table public.devices add column if not exists longitude double precision;
alter table public.devices add column if not exists service_status text;
alter table public.devices add column if not exists last_seen timestamptz not null default now();
alter table public.devices add column if not exists stolen_mode boolean not null default false;
alter table public.devices add column if not exists location_tracking_enabled boolean not null default false;
alter table public.devices add column if not exists auto_capture_enabled boolean not null default false;
alter table public.devices add column if not exists alarm_active boolean not null default false;

create table if not exists public.commands (
  id uuid primary key default gen_random_uuid(),
  owner_id uuid not null references auth.users(id) on delete cascade,
  device_id text not null references public.devices(id) on delete cascade,
  type text not null,
  status text not null default 'PENDING',
  nonce text not null,
  signature text,
  result_message text,
  created_at timestamptz not null default now(),
  expires_at timestamptz not null,
  executed_at timestamptz
);

alter table public.commands add column if not exists owner_id uuid references auth.users(id) on delete cascade;
alter table public.commands add column if not exists device_id text references public.devices(id) on delete cascade;
alter table public.commands add column if not exists type text;
alter table public.commands add column if not exists status text not null default 'PENDING';
alter table public.commands add column if not exists nonce text;
alter table public.commands add column if not exists signature text;
alter table public.commands add column if not exists result_message text;
alter table public.commands add column if not exists created_at timestamptz not null default now();
alter table public.commands add column if not exists expires_at timestamptz;
alter table public.commands add column if not exists executed_at timestamptz;
create unique index if not exists commands_nonce_unique on public.commands(nonce) where nonce is not null;
create index if not exists commands_device_status_idx on public.commands(device_id, status, created_at desc);
create index if not exists commands_owner_created_idx on public.commands(owner_id, created_at desc);

do $$
declare
  constraint_row record;
begin
  for constraint_row in
    select conname
    from pg_constraint
    where conrelid = 'public.commands'::regclass
      and contype = 'c'
      and pg_get_constraintdef(oid) ilike '%type%'
  loop
    execute format('alter table public.commands drop constraint %I', constraint_row.conname);
  end loop;
end
$$;

create table if not exists public.incidents (
  id uuid primary key default gen_random_uuid(),
  owner_id uuid not null references auth.users(id) on delete cascade,
  device_id text not null references public.devices(id) on delete cascade,
  event_type text not null,
  evidence_path text,
  metadata jsonb not null default '{}'::jsonb,
  created_at timestamptz not null default now()
);

alter table public.incidents add column if not exists owner_id uuid references auth.users(id) on delete cascade;
alter table public.incidents add column if not exists device_id text references public.devices(id) on delete cascade;
alter table public.incidents add column if not exists event_type text;
alter table public.incidents add column if not exists evidence_path text;
alter table public.incidents add column if not exists metadata jsonb not null default '{}'::jsonb;
alter table public.incidents add column if not exists created_at timestamptz not null default now();
create index if not exists incidents_owner_created_idx on public.incidents(owner_id, created_at desc);
create index if not exists incidents_device_created_idx on public.incidents(device_id, created_at desc);

create table if not exists public.security_events (
  id uuid primary key default gen_random_uuid(),
  owner_id uuid not null references auth.users(id) on delete cascade,
  device_id text references public.devices(id) on delete set null,
  event_type text not null,
  details jsonb not null default '{}'::jsonb,
  created_at timestamptz not null default now()
);

alter table public.security_events add column if not exists owner_id uuid references auth.users(id) on delete cascade;
alter table public.security_events add column if not exists device_id text references public.devices(id) on delete set null;
alter table public.security_events add column if not exists event_type text;
alter table public.security_events add column if not exists details jsonb not null default '{}'::jsonb;
alter table public.security_events add column if not exists created_at timestamptz not null default now();
create index if not exists security_events_owner_created_idx on public.security_events(owner_id, created_at desc);

alter table public.devices enable row level security;
alter table public.commands enable row level security;
alter table public.incidents enable row level security;
alter table public.security_events enable row level security;

grant select, insert, update on public.devices to authenticated;
grant select on public.commands to authenticated;
grant select, insert on public.incidents to authenticated;
grant select, insert on public.security_events to authenticated;
revoke all on public.devices, public.commands, public.incidents, public.security_events from anon, public;
grant all on public.devices, public.commands, public.incidents, public.security_events to service_role;
grant all on storage.objects to service_role;

drop policy if exists "devices_owner_select" on public.devices;
create policy "devices_owner_select" on public.devices for select to authenticated
  using (owner_id = (select auth.uid()));
drop policy if exists "devices_owner_insert" on public.devices;
create policy "devices_owner_insert" on public.devices for insert to authenticated
  with check (owner_id = (select auth.uid()));
drop policy if exists "devices_owner_update" on public.devices;
create policy "devices_owner_update" on public.devices for update to authenticated
  using (owner_id = (select auth.uid()))
  with check (owner_id = (select auth.uid()));
drop policy if exists "devices_owner_guard" on public.devices;
create policy "devices_owner_guard" on public.devices as restrictive for all to authenticated
  using (owner_id = (select auth.uid()))
  with check (owner_id = (select auth.uid()));

drop policy if exists "commands_owner_select" on public.commands;
create policy "commands_owner_select" on public.commands for select to authenticated
  using (owner_id = (select auth.uid()));
drop policy if exists "commands_owner_guard" on public.commands;
create policy "commands_owner_guard" on public.commands as restrictive for all to authenticated
  using (owner_id = (select auth.uid()))
  with check (owner_id = (select auth.uid()));

drop policy if exists "incidents_owner_select" on public.incidents;
create policy "incidents_owner_select" on public.incidents for select to authenticated
  using (owner_id = (select auth.uid()));
drop policy if exists "incidents_owner_insert" on public.incidents;
create policy "incidents_owner_insert" on public.incidents for insert to authenticated
  with check (owner_id = (select auth.uid()));
drop policy if exists "incidents_owner_guard" on public.incidents;
create policy "incidents_owner_guard" on public.incidents as restrictive for all to authenticated
  using (owner_id = (select auth.uid()))
  with check (owner_id = (select auth.uid()));

drop policy if exists "security_events_owner_select" on public.security_events;
create policy "security_events_owner_select" on public.security_events for select to authenticated
  using (owner_id = (select auth.uid()));
drop policy if exists "security_events_owner_insert" on public.security_events;
create policy "security_events_owner_insert" on public.security_events for insert to authenticated
  with check (owner_id = (select auth.uid()));
drop policy if exists "security_events_owner_guard" on public.security_events;
create policy "security_events_owner_guard" on public.security_events as restrictive for all to authenticated
  using (owner_id = (select auth.uid()))
  with check (owner_id = (select auth.uid()));

insert into storage.buckets (id, name, public)
values ('evidence', 'evidence', false)
on conflict (id) do update set public = false;

alter table storage.objects enable row level security;

drop policy if exists "evidence_owner_select" on storage.objects;
create policy "evidence_owner_select" on storage.objects for select to authenticated
  using (
    bucket_id = 'evidence'
    and (storage.foldername(name))[1] = (select auth.uid()::text)
    and exists (
      select 1 from public.devices d
      where d.id = (storage.foldername(name))[2]
        and d.owner_id = (select auth.uid())
    )
  );
drop policy if exists "evidence_owner_insert" on storage.objects;
create policy "evidence_owner_insert" on storage.objects for insert to authenticated
  with check (
    bucket_id = 'evidence'
    and (storage.foldername(name))[1] = (select auth.uid()::text)
    and exists (
      select 1 from public.devices d
      where d.id = (storage.foldername(name))[2]
        and d.owner_id = (select auth.uid())
    )
  );
drop policy if exists "evidence_owner_update" on storage.objects;
create policy "evidence_owner_update" on storage.objects for update to authenticated
  using (
    bucket_id = 'evidence'
    and (storage.foldername(name))[1] = (select auth.uid()::text)
    and exists (
      select 1 from public.devices d
      where d.id = (storage.foldername(name))[2]
        and d.owner_id = (select auth.uid())
    )
  )
  with check (
    bucket_id = 'evidence'
    and (storage.foldername(name))[1] = (select auth.uid()::text)
    and exists (
      select 1 from public.devices d
      where d.id = (storage.foldername(name))[2]
        and d.owner_id = (select auth.uid())
    )
  );
drop policy if exists "evidence_owner_guard" on storage.objects;
create policy "evidence_owner_guard" on storage.objects as restrictive for all to public
  using (
    bucket_id <> 'evidence'
    or (
      (storage.foldername(name))[1] = (select auth.uid()::text)
      and exists (
        select 1 from public.devices d
        where d.id = (storage.foldername(name))[2]
          and d.owner_id = (select auth.uid())
      )
    )
  )
  with check (
    bucket_id <> 'evidence'
    or (
      (storage.foldername(name))[1] = (select auth.uid()::text)
      and exists (
        select 1 from public.devices d
        where d.id = (storage.foldername(name))[2]
          and d.owner_id = (select auth.uid())
      )
    )
  );

alter table public.commands replica identity full;
do $$
begin
  if exists (select 1 from pg_publication where pubname = 'supabase_realtime') then
    if not exists (
      select 1 from pg_publication_tables
      where pubname = 'supabase_realtime' and schemaname = 'public' and tablename = 'devices'
    ) then alter publication supabase_realtime add table public.devices; end if;
    if not exists (
      select 1 from pg_publication_tables
      where pubname = 'supabase_realtime' and schemaname = 'public' and tablename = 'commands'
    ) then alter publication supabase_realtime add table public.commands; end if;
    if not exists (
      select 1 from pg_publication_tables
      where pubname = 'supabase_realtime' and schemaname = 'public' and tablename = 'incidents'
    ) then alter publication supabase_realtime add table public.incidents; end if;
    if not exists (
      select 1 from pg_publication_tables
      where pubname = 'supabase_realtime' and schemaname = 'public' and tablename = 'security_events'
    ) then alter publication supabase_realtime add table public.security_events; end if;
  end if;
end
$$;
