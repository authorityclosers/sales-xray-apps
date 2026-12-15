# Microphone (RECORD_AUDIO): Play Console text and video

The owner submits this himself. No agent submits to Play or the App Store.

From the Play version after 1.0.198, the Sales X-Ray Play build asks for the microphone again
(owner, 15 Dec 2026: "microphone ka chalu kar do aur video bana ke bhej dena ki humein kyun chahiye
microphone access"). The first Play version left it out to get cleared faster (owner, 24 Oct 2026).

## What the microphone does, and what it doesn't

- **One use:** in Ask Dipak (the in-app sales coach), the seller taps the mic and speaks a sales
  question in Hindi, English or Marathi. Android's speech recogniser turns it into words in the
  question box. The seller reads the words, edits them if needed, and taps Send. Nothing is sent by
  itself.
- **When:** only between the seller's tap on the mic and the end of what they say (or Stop/Cancel).
  Never in the background, never during a call, no foreground service, no notification.
- **Audio:** Sales X-Ray does not record, save or upload audio. The app receives text only.
- **Before Android's question,** the app shows once: *"Speak your question to Dipak. Sales X-Ray uses
  the microphone only while the mic in Ask Dipak is on, to turn what you say into text in the
  question box. Android's speech service writes the words; Sales X-Ray does not record or keep the
  audio. You read the words, change them if you like, and nothing is sent until you tap Send."*
  Buttons: Not now / Continue.
- **Still not in the Play build:** the in-app conversation recorder, any microphone foreground
  service, and the web page's own recording (voice notes, microphone check). The app refuses the
  page's microphone in the Play build (`MainActivity.onPermissionRequest`), so Android is never asked
  without the disclosure above.

## Is there a declaration form?

Play has no Permissions Declaration Form for `RECORD_AUDIO` (that form covers call log, SMS, all
files access, background location and similar). What changes in Play Console:

1. **Data safety.** No new audio entry: the app does not collect audio. The question text was already
   sent when typed. If Data safety does not yet list Ask Dipak questions, add **App activity → Other
   user-generated content** (collected, not shared, required for App functionality, encrypted in
   transit, deletable). Owner to confirm against the current form before saving.
2. **App access (reviewer notes).** Paste the text below so the reviewer knows where the mic is.
3. **Release notes.** One line, below.
4. **If Play asks** (policy email or a review question about the microphone), answer with
   "Why the app needs the microphone" and attach the video.

### Why the app needs the microphone (paste where Play asks)

> Sales X-Ray is a sales CRM with a built-in sales coach, Ask Dipak. Sellers are often on the move
> between calls, and many ask their questions more easily by voice, in Hindi or English. When the
> seller taps the microphone in Ask Dipak, the app uses Android's speech recogniser to turn the spoken
> question into text in the question box. The seller reviews and edits the text and sends it with
> the Send button. The microphone is used only while the mic button is on, never in the background
> or during calls. The app does not record, store or upload audio; it receives only the recognised
> text. A disclosure explains this before Android's permission prompt, and the seller can always
> type instead.

### App access note for the reviewer (add to the existing sign-in note)

> To see the microphone: sign in with the reviewer account, open Ask Dipak from the bottom bar, tap
> the microphone button in the question box, tap Continue on the explanation, allow the microphone,
> and speak a question (for example "How do I handle a price objection?"). The words appear in the
> box; tap Send to ask.

### Release notes (en-IN)

> Ask Dipak: tap the mic and speak your question in Hindi or English. You see the words before you send.

## The video (about 30 seconds, portrait, no voice-over needed)

Record on a phone with the Play internal build, signed in to the reviewer/QA account (not the
owner's real workspace: no real lead names or numbers on screen). Screen recording with the phone's
own recorder; turn on "show touches" so taps are visible. Use a second phone or a laptop to speak
the question out loud if the screen recorder mutes the mic.

| Time | Screen | What happens | On-screen caption (add in the edit) |
| --- | --- | --- | --- |
| 0–3 s | Sales X-Ray home | Open Sales X-Ray, tap **Ask Dipak** in the bottom bar | "Ask Dipak: Sales X-Ray's sales coach" |
| 3–6 s | Ask Dipak, empty question box | Tap the **mic** button in the box | "Seller taps the mic to ask by voice" |
| 6–11 s | App's explanation dialog | Hold on the text 3 s, tap **Continue** | "The app explains the microphone first" |
| 11–14 s | Android's "Allow Sales X-Ray to record audio?" | Tap **While using the app** | "Android asks once" |
| 14–20 s | Box shows "Listening… tap Stop when finished." | Speak: "Price objection ko kaise handle karun?" | "Mic is on only while listening" |
| 20–24 s | The words appear in the box; the mic turns off | Pause 2 s: nothing is sent | "Words appear. Nothing is sent by itself." |
| 24–27 s | Same | Edit one word, then tap **Send** | "Seller reviews, then taps Send" |
| 27–30 s | Dipak's answer starts | Hold | "Audio is not recorded or stored. Text only." |

Optional last 3 s: Android Settings → Apps → Sales X-Ray → Permissions → Microphone → "Allowed only
while in use", to show it can be turned off.

Upload it unlisted on YouTube (Play wants a link) and paste the link where Play asks.

## iPhone (App Store) note

The iPhone app uses the page's own Web Speech in WKWebView, which needs two Info.plist reasons
(both in `apps/phone/ios/App/App/Info.plist`): `NSMicrophoneUsageDescription` and
`NSSpeechRecognitionUsageDescription`. iOS asks twice the first time (microphone, then speech
recognition). For App Review notes, the same "App access" text works; speech is processed by Apple's
speech recognition, and the app receives only text.
