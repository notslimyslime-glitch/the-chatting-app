# Chit Chat

A responsive chat website with a dark, calm interface. The app uses Supabase for accounts, conversations, realtime messages, and private media storage.

## Current implementation

- Email/password sign-up and sign-in through Supabase Auth
- User profiles and username lookup
- Direct conversations
- Persistent text messages and realtime incoming-message updates
- Emoji picker and a small built-in sticker tray
- Private image/video uploads (25 MB limit; JPEG, PNG, WebP, GIF, MP4 and WebM)
- Row Level Security policies for profiles, conversations, memberships, messages, reactions, sticker packs, stickers, and chat media

This is an early implementation. Group chat management, password recovery UI, read receipts, typing indicators, moderation/block/report tools, and richer sticker-pack management are not implemented yet. Test with accounts you control before inviting other people.

## Supabase setup

The frontend uses the Supabase project URL and publishable key in `app.js`. The publishable key is designed to be used in browser code. Never put a Supabase service-role key or other secret in this repository.

The database schema and storage policies were created in the connected Supabase project. If setting up a different project, apply the SQL migrations used for the Chit Chat schema and private `chat-uploads` bucket, then replace the URL and publishable key in `app.js`.

For sign-up testing, Supabase email confirmation may be enabled. If so, users must confirm their email before signing in.

## Cloudflare Pages deployment

This is a static site, so Cloudflare Pages should serve the repository root:

- Build command: leave empty
- Build output directory: `/` (or the dashboard's root-directory option)
- Deploy command: leave empty
- Root directory: repository root

Connect the GitHub repository and use the `main` branch. Cloudflare Pages should automatically deploy new commits. Do not use `wrangler deploy` for this static Pages project.

## Local preview

Open `index.html` through a local static server, for example:

```bash
python -m http.server 8000
```

Then visit http://localhost:8000.

## Safety and privacy notes

Chat messages and uploaded media are private to conversation members through database and storage policies. This is not end-to-end encrypted. Add block/report controls, rate limits, account recovery, and additional testing before treating it as a public production service.
