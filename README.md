# Pocket Assistant

A free personal-assistant app for Android, powered by Google's free Gemini API. It chats, plans and writes for you. It can also set alarms and timers, open apps, links and maps, and get messages, WhatsApp chats, emails, calls and calendar events ready, so you only tap the final button.

It does **not** use Accessibility. That means it can't read the screen or tap inside other apps, but it installs without Play Protect's sensitive-permission block.

## Get the app (no computer needed)

1. Every push builds the app automatically (see the **Actions** tab).
2. When the build is green, open **Releases** and tap **PocketAssistant.apk** to download it.
3. Open the file to install. If Android asks, allow your browser to install unknown apps.

## First-time setup

Open https://aistudio.google.com/apikey, sign in with Google, then tap **Create API key** and copy it. In the app, tap **Settings**, paste the key and tap **Save**.

## Look and feel

A custom icon, a gradient header, automatic dark mode, formatted replies with clickable links, an animated typing indicator, and chat history that's saved between sessions. Long-press any reply to copy, share or hear it. There's also a home-screen widget (long-press your home screen → Widgets → Pocket Assistant).

## AI features

- 📎 **Photos and documents:** take or pick a photo, screenshot or PDF and ask about it, like bills, notes, homework or menus.
- 📤 **Share from any app:** tap Share → Pocket Assistant in WhatsApp, Chrome, Gallery and other apps, then Summarise, Draft a reply, Translate and more.
- 🌐 **Live answers:** news, scores and events from Google News, weather from Open-Meteo and facts from Wikipedia, with sources. All free, no extra keys.
- 🗣 **Hands-free voice chat:** a spoken back-and-forth conversation. Add the "Pocket voice" tile to quick settings to start it in one tap.
- 🔄 **Always up to date:** uses `gemini-flash-latest`, finds Google's newest free models by itself, and switches models when one runs out of free requests.

## Also included

- 🎤 **Voice:** tap the mic to talk, and tap 🔇 to have replies read aloud.
- 👥 **Contacts:** "WhatsApp Mom I'm late" finds Mom's number. It asks for contacts permission once.
- 🔔 **Reminders:** "Remind me at 6 pm to pay rent" shows a notification at that time.
- 🧠 **Memory:** "Remember my sister is Priya". Tap 🧠 to see or clear what it remembers.
- ☀ **Daily briefing:** "Send me a daily briefing at 7:30" gives you a morning notification with your plan.

## Using it

- Chat normally, or ask it to do something: "Wake me at 6:30", "25 minute timer", "WhatsApp 9198XXXXXXXX that I'm running late", "Add dentist tomorrow 5pm to my calendar", "Directions to Phoenix Mall".
- **Agents:** saved one-tap tasks above the chat. Tap **+ Agent** to add one, and long-press one to edit or delete it.

## Limits

- The Gemini free tier allows only a few requests per minute. If you see "Free limit reached", wait a minute.
- If you see "model not found", open Settings and try `gemini-flash-lite-latest`.
- On the free tier, Google may use what you send to improve its products. Avoid very private details.
