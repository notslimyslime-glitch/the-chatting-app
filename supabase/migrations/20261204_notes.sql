-- Chit Chat Notes: run once in Supabase SQL Editor
alter table public.stories
  add column if not exists kind text not null default 'text',
  add column if not exists song_title text,
  add column if not exists song_artist text,
  add column if not exists song_artwork text,
  add column if not exists song_preview_url text,
  add column if not exists song_start integer not null default 0;

alter table public.stories
  drop constraint if exists stories_kind_check;
alter table public.stories
  add constraint stories_kind_check check (kind in ('text','song'));

-- Existing story rows remain readable as text notes.
