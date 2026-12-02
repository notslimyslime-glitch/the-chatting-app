# Chit Chat

A responsive, dark-themed chat website starter with a conversation list, message composer, emoji insertion, sticker previews, and local photo/video previews.

## Current status

This first version is a **front-end prototype**. It runs as a static website and keeps messages only in the current browser session. It does not yet have real accounts, persistent messages, real-time delivery, group membership, or server-side media storage. The sample conversations are demo content.

## Run locally

No build step is required. Open `index.html` in a browser, or run a local static server:

```bash
python -m http.server 8000
```

Then visit http://localhost:8000.

## Deploy with Cloudflare Pages + GitHub

1. In the Cloudflare dashboard, open **Workers & Pages** and choose **Create application** → **Pages** → **Connect to Git**.
2. Authorize GitHub and select `notslimyslime-glitch/the-chatting-app`.
3. Choose the `main` production branch.
4. Leave the build command empty and set the build output directory to `/` (the repository root).
5. Save and deploy. Cloudflare Pages will rebuild when you push commits to GitHub.

## Next development steps

- Add authentication and account recovery.
- Add a database and real-time messaging (for example, Cloudflare Workers + Durable Objects or another realtime service).
- Add private media uploads with access controls (for example, Cloudflare R2 behind authenticated Worker endpoints).
- Add custom sticker pack management and persistent user preferences.
- Add validation, rate limits, abuse reporting, and automated tests before inviting real users.

Never put API secrets in browser JavaScript or commit them to this repository. Store secrets as Cloudflare Worker/Pages environment variables.
