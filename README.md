# Pocket Assistant

A free personal-assistant app for Android. You can chat with it, and once you switch on phone control it opens apps, taps, types and scrolls to finish tasks for you. You can also save tasks you repeat as one-tap "agents".

## Get the app (no computer needed)

1. Every time code is pushed here, GitHub builds the app automatically (see the **Actions** tab).
2. When the build turns green, open **Releases** on this repository's main page.
3. Tap **PocketAssistant.apk** to download it, then open it. If Android asks, allow your browser to "install unknown apps".

## First-time setup

1. **Free AI key:** open https://aistudio.google.com/apikey, sign in with Google, then tap **Create API key** and copy it. In the app, tap **Settings**, paste the key and tap **Save**.
2. **Phone control:** tap **Control: OFF**. Android opens Accessibility settings. Find **Pocket Assistant phone control** (sometimes under "Downloaded apps" or "Installed apps") and switch it on.
   - On Android 13 and newer, sideloaded apps may be blocked at first. Go to Settings > Apps > Pocket Assistant, open the ⋮ menu, tap **Allow restricted settings**, then try again.

## Using it

- Type a question to chat, or give it a task, e.g. "Open WhatsApp and tell me my unread messages", or "Set an alarm for 6:30 AM".
- A red **Stop assistant** button floats on screen while it works. Tap it any time.
- Before it sends, pays, deletes, posts or calls, a **Yes / No** box appears at the bottom of the screen.
- It never types passwords, OTPs or card numbers. You enter those yourself, then tell it to continue.
- **Agents:** tap one above the chat to run it. Tap **+ Agent** to make a new one, and long-press an agent to edit or delete it.

## Limits

- The Gemini free tier allows only a few requests per minute, and each task step uses one. Long tasks can hit the limit, so wait a minute and try again.
- Some apps (banking, some games, secure screens) hide their content from accessibility tools, so the assistant can't see or control them.
- If you see "model not found", open Settings and try another model name, such as `gemini-flash-lite-latest`.
- On the free tier, Google may use what you send to improve its products. Avoid very private tasks.
