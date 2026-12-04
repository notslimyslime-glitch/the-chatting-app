-- Applied to project kwaysvwqssqjlvcpamhh on 2026-12-04.
-- The public (anon) key should have no direct table privileges; RLS policies
-- only grant access to signed-in users, so anon never needed these.
revoke all on all tables in schema public from anon;

-- Signed-in users never need TRUNCATE, REFERENCES or TRIGGER on app tables.
revoke truncate, references, trigger on all tables in schema public from authenticated;

-- A sender may edit only the text and edit time of their message. The UPDATE
-- policy checked sender_id only, so without this a sender could move a message
-- into a conversation they are not a member of, or change its attachment path.
revoke update on public.messages from authenticated;
grant update (body, edited_at) on public.messages to authenticated;
