# Sales XRay on the iPhone: TestFlight and App Store checklist and listing pack

Owner order, 28 Oct 2026: an Apple-ready iPhone app. This lists what this repo has ready, what the owner's Apple
account must give it, the App Review risks to clear first, and the listing text to paste. Facts about fees,
enrolment and review times are from Apple's own pages (checked 28 Oct 2026); links are at the end.

## What is ready in this repo

- **`iphone.yml`** (Actions → iPhone → Run workflow), on GitHub's `xcode-27` Macs (Xcode 27, iOS 27 SDK). Apple requires the iOS 27 SDK for
  uploads from April 2027 (warning ITMS-90725 on builds made with Xcode 26):
  - **simulator:** a Simulator build, opened in a simulator, with screenshots.
  - **device:** a Release archive for real iPhones. Without the Apple account it is unsigned. It proves the App
    Store build compiles (arm64, iOS 15 and later, iPhone only, version 1.0.<run>, build <run>) and carries its
    privacy manifest, but installs nowhere.
  - **With the account's App Store Connect key** (below), Xcode signs it with the team's cloud-managed certificates
    and exports an `.ipa`. Tick **testflight** on `main` to upload it to App Store Connect.
- **`ios/App/App/PrivacyInfo.xcprivacy`:** no tracking and no tracking domains. Collected data, all linked to the
  seller's account and none used for tracking: the twelve types under App Privacy below, with the same purposes
  (`scripts/ios-privacy.test.mjs` compares the two). The app itself reads only its own UserDefaults (reason
  CA92.1). Capacitor's framework carries its own manifest.
- **`Info.plist`:** `ITSAppUsesNonExemptEncryption = false` (HTTPS only, so no export-compliance questions on each
  upload); `arm64`; iPhone only (no iPad screenshots needed; iPads run it in iPhone mode).

## Live web updates on the iPhone: same path, App Review's limits

- **Today:** this iPhone build opens the live site, so every web release is there at once, with no bundle.
- **When the bundled iPhone shell lands** (branch `native-spike-20261028`: the export served from the app), it
  takes the Android app's live web updates as they are: the same signed manifest, pinned key, SHA-256 check,
  web-files-only unpack, ready signal and rollback (`apps/phone/android/.../LiveWebRules.java`; Ed25519 through
  CryptoKit's `Curve25519.Signing`). It is not built for the iPhone yet.
- **Apple's limit:** guideline 2.5.2 says an app may not download or run code "which introduces or changes
  features or functionality". 4.7 allows HTML5 and JavaScript mini apps that aren't in the binary, under the
  same guidelines. So on the iPhone, live bundles carry fixes and changes within the CRM's existing features; a
  release that adds a feature reaches the iPhone with an App Store build. A bundle that needs more of the phone
  than the installed build has already waits (`minNative`).

## What the Apple account must give this repo (owner)

1. **Apple Developer Program** membership (99 USD a year). From India, enrolment goes through the **Apple Developer
   app** on an iPhone, iPad or Mac, not the website. Organisation (Authority Closers) or Individual: see the
   owner-steps note.
2. **App Store Connect → Apps → + New App:** iOS, name "Sales XRay: AI Sales Coach", primary language English
   (India), bundle ID `com.authorityclosers.salesxray` (register it under Certificates, IDs & Profiles →
   Identifiers first if the list doesn't offer it), SKU `sales-xray-ios`, Full Access.
3. **App Store Connect API key** (Users and Access → Integrations → App Store Connect API → Team Keys → +), access
   **Admin**: cloud-managed signing needs Admin. Download the `.p8` once. From the owner's laptop, never in chat:
   - `gh secret set SX_ASC_KEY_ID --repo authorityclosers/sales-xray-apps` (the Key ID)
   - `gh secret set SX_ASC_ISSUER_ID --repo authorityclosers/sales-xray-apps` (the Issuer ID)
   - `base64 -w0 AuthKey_XXXX.p8 | gh secret set SX_ASC_KEY_P8_BASE64 --repo authorityclosers/sales-xray-apps`
   - `gh variable set SX_APPLE_TEAM_ID --repo authorityclosers/sales-xray-apps --body <Team ID>` (Membership page;
     not a secret)
   - Back the `.p8` up in Infisical (prod `/application`, `AC_APPLE_ASC_KEY_P8`).
   The same key notarises the Mac app (`desktop.yml`).
4. Run `iphone.yml` with **testflight** ticked on `main` (the orchestrator approves). The build shows in TestFlight
   once Apple has processed it.
5. **TestFlight → Internal Testing:** add the team (up to 100 App Store Connect users). Internal builds need no
   review. External testers (up to 10,000, by public link) need Beta App Review for the first build.

## App Review risks: clear these before submitting to the App Store

TestFlight internal testing can start without these. App Store review will check them.

1. **Google sign-in fails inside the app.** Google refuses sign-in from embedded web views (a WKWebView), so
   "Continue with Google" breaks on the iPhone. **Fixed in the shell (18 Nov 2026):** the app takes over Sales XRay's
   Google, Facebook and Apple sign-in starts and runs them in Apple's sign-in sheet (ASWebAuthenticationSession) with
   the Android app's hand-off (`app_challenge`, `com.authorityclosers.salesxray:/auth/return`,
   `/v1/auth/google/app-exchange`), so no server change. Before, the shell sent the provider page to the phone's
   browser, which never came back, and the app showed "can't be reached". Code: `ios/App/App/SignInHandoff.swift`,
   rules checked by `ios/rules-check`.
2. **4.8 Login Services.** If Google or Facebook sign-in sets up the account, the app must also offer an
   equivalent private login (Sign in with Apple meets it). **Quickest fix for both 1 and 2:** the web app hides
   the Google and Facebook buttons inside the iPhone app (user agent has `SalesXrayApp/` and `iPhone`), leaving
   email-code sign-in. A web-app task, proposed to the orchestrator.
3. **3.1.1 / 3.1.3 Payments.** Outside the US storefront, the app may not sell plans with anything but Apple's
   in-app purchase, nor point users to buy elsewhere. The iPhone app must show no plan, upgrade, checkout or
   "buy on our website" path. It shows no prices already (house rule); the buy paths must also be hidden for the
   iPhone app user agent. A web-app task.
4. **4.2 Minimum Functionality.** Apple rejects apps that are a repackaged website. The iPhone app today is the
   web app in a shell. Before App Store submission, add native value, for example (proposed task, this repo):
   push alerts for new leads and nudges (APNs through the Firebase project Android already uses), Home Screen
   quick actions (Add lead, Calls, Chats, as on Android), haptics through the same `SXHaptics` channel, the share
   sheet, and an after-call "How did it go?" when a call placed from the app ends (CallKit's call observer). Explain them in
   the review notes.
5. **5.1.1(v) Account deletion.** Settings → Delete account exists in the web app (23 Oct 2026). Check that it is
   reachable inside the iPhone app before submitting.

## Listing (App Store Connect → App Information and the 1.0 version page)

| Field | Text |
| --- | --- |
| Name (30) | Sales XRay: AI Sales Coach |
| Subtitle (30) | Calls, leads and AI coaching |
| Primary category | Business |
| Secondary category | Productivity |
| Privacy Policy URL | https://app.salesxray.in/privacy |
| Support URL | https://app.salesxray.in/contact |
| Marketing URL | https://authorityclosers.com |
| Copyright | 2026 Authority Closers |
| Price | Free. No in-app purchases. |
| Keywords (100) | `sales crm,call coaching,lead management,sales coach,call analysis,pipeline,telecalling,closer` |

**Promotional text (170)**

```
Every analysed sales call becomes a clear Report: what happened, what the buyer needs and the one thing to fix on your next call.
```

**Description**

```
Sales XRay is the sales CRM that reads your calls like a top sales coach and tells you what to do next. Built for sales teams and closers who sell on the phone.

AI CALL REPORTS
• Every analysed call becomes a clear Report: what happened, what the buyer needs and what to do next.
• A coaching score rates 18 sales skills across how you talk, how well you understood the buyer and how you moved the sale forward.
• See your biggest strength and the one thing to fix, each linked to the exact moment in the call.
• Upload a recording you already have and get a Report.

LEADS AND PIPELINES
• All your leads on one page, with stage tabs and a To call list that puts late follow-ups first.
• Start calling takes you through your list one lead at a time, with your opener ready.
• Call, WhatsApp or text a lead in one tap, then log how it went and book the next call.
• Add leads in seconds: quick add, or paste rows from Google Sheets, Excel, a CSV or ChatGPT.

CHATS
• WhatsApp, Messenger and Instagram messages from your leads in one inbox, saved on each lead's page.

BUILT FOR TEAMS
• Invite your team by email, set roles, and let colleagues with your company email join.
• Owners and managers see the team at a glance: who's calling, who's running late and how leads move through the stages.

PRIVATE BY DESIGN
• Mark any call private to keep it out of the CRM and analysis.
• Your organisation's data stays yours. Delete your account any time from Settings.

Reports are in English, with an optional second language. A Sales XRay account is needed; sign up free in the app.
```

Unlike the Play listing, this leaves out automatic call logging and dialler recordings: iOS gives apps neither.

**What's New (1.0):** `The first Sales XRay for iPhone.`

**Screenshots:** the side-notes folder `store-listings-20261028/app-store/` holds the iPhone sets from the real app
on the dev review fixtures (made-up company and people, no prices, no customer names):
`iphone-6.9/` (1320 x 2868) and `iphone-6.5/` (1284 x 2778). Apple needs one of the two; upload 6.9 if both fit.

**App icon:** the 1024 x 1024 icon is in the app (`Assets.xcassets/AppIcon.appiconset`); App Store Connect takes it
from the build.

## App Privacy (App Store Connect → App Privacy): draft

Tracking: **No.** Data linked to the user, for App Functionality unless noted:

| Apple category | Data type | Notes |
| --- | --- | --- |
| Contact Info | Name | The seller's account |
| Contact Info | Email Address | The seller's account and leads. App Functionality and Third-Party Advertising: a business can choose to tell its own ad accounts how its leads went (privacy policy) |
| Contact Info | Phone Number | The seller's own number and leads' numbers. App Functionality and Third-Party Advertising, as Email Address |
| Identifiers | User ID | The seller's account |
| User Content | Audio Data | Recordings the seller uploads for analysis |
| User Content | Photos or Videos | Pictures the seller sends in a chat, a bug report or as a profile picture |
| User Content | Emails or Text Messages | Messages between the seller and leads in Chats |
| User Content | Customer Support | Bug reports and support messages |
| User Content | Other User Content | Leads, notes, call outcomes the seller enters. App Functionality and Third-Party Advertising, as Email Address |
| Usage Data | Product Interaction | App Functionality and Analytics, under the seller's consent |
| Diagnostics | Performance Data | Analytics (page speed) and App Functionality (timings in support reports) |
| Diagnostics | Other Diagnostic Data | Analytics (errors on a page) and App Functionality (diagnostics in support reports) |

Keep this, `PrivacyInfo.xcprivacy`, App Store Connect's answers and the privacy policy in step, and add anything new
the web app collects in all four.

## Age rating (App Store Connect questionnaire): draft

No violence, sexual content, profanity, drugs, gambling, horror or mature themes; no unrestricted web access (the
app shows only Sales XRay). Messaging: sellers message their own business leads (WhatsApp, Messenger, Instagram
inbox); no chat with strangers, no public profiles. No user-generated content shown to the public. Apple computes
the rating from the answers; the lowest band is expected. Answer the live questionnaire as it is worded.

## App Review Information

- Sign-in required: yes. The owner types the QA account's email and password into App Store Connect (never in
  chat or git). Email-code sign-in needs a code: give Apple a password account, or note how the reviewer gets in.
- Notes: "Sales XRay is a sales CRM for businesses. After sign-in: Home, Leads, Calls and Chats. Calls placed
  from a lead open the iPhone's Phone app."
- Contact: the owner's name, phone and email (owner fills in).

## Sources (Apple, checked 28 Oct 2026)

- Enrolment (India via the Apple Developer app), fee, organisation requirements: https://developer.apple.com/programs/enroll/ and https://developer.apple.com/support/enrollment/
- D-U-N-S (free; up to 5 business days, then up to 2 for Apple): https://developer.apple.com/help/account/membership/D-U-N-S/
- Review times (50% within 24 hours, 90% within 48): https://developer.apple.com/distribute/app-review/
- TestFlight (100 internal, 10,000 external, 90-day builds): https://developer.apple.com/help/app-store-connect/test-a-beta-version/testflight-overview
- Review Guidelines 3.1, 4.2, 4.8, 5.1.1(v): https://developer.apple.com/app-store/review/guidelines/
- Xcode 27 / iOS 27 SDK for uploads (from April 2027): https://developer.apple.com/news/upcoming-requirements/
