# Sales XRay for Mac and Windows

The live web app in its own window, with what a browser tab can't do. Built with Tauri 2; the window is the system's own web view, so the installer stays small.

What it adds:

- its own icon, with the number of chats that wait (Dock and menu bar, task bar and tray);
- a notice of the computer for a chat that needs you; a click opens that chat;
- a small panel at the menu bar or tray: who waits, the next follow-up, start;
- search from any program: Ctrl Option S on a Mac, Ctrl Alt S on Windows (can be switched off);
- phone and WhatsApp links open the phone app and WhatsApp;
- starts with the computer, only when switched on;
- the window comes back where it was; without internet it waits quietly and opens by itself;
- signing in, and connecting an account, happens in your own browser and comes back;
- new versions of itself, signed (needs the update key, see below).

## How it is put together

| Folder | What it is |
| --- | --- |
| `core` | Every decision (which link goes where, what comes back from a sign-in, what a page may say, where the window stands), without a window. Its tests: `cargo test --manifest-path core/Cargo.toml` |
| `src-tauri` | The app around it: windows, menus, notices, updates |
| `src-tauri/payment.js` | Names the second window of a payment, so that the app lets it open |
| `src-tauri/bridge.js` | The only words between the site and the app: `state`, `notice`, `signIn`, `about` |
| `src-tauri/capabilities` | Who may say which word. The site has those four and may print itself; no other address has any |
| `www` | The app's own pages: start and no internet, "Finish in your browser", the panel |
| `test` | `node --test test/*.test.mjs` |
| `check` | A made-up local page and the steps that try the built app with it: no network, number, notice, back and forward, search key, a payment's second window, sign-in through the browser. `desktop.yml` runs them; the results are `macos-check.txt` and `windows-check.txt` |

The window shows one address and nothing else. A link to another address opens in the browser; a program's own address opens nothing. The page can't read files, start programs or see the computer. One exception: a payment (Razorpay's frame) may open its bank in a second window. That window has none of the site's words, shows the bank's address in its title and closes with the payment.

What the page says (`SXComputer.state(…)`, `SXComputer.notice(…)`) is checked and cut in `core/src/page.rs`, stays in memory only, and goes when the person signs out. The page hears the app as a `sx-computer` event on `window`: `{open: "/place"}`, `{search: true}`, `{front: true}`. It answers with `preventDefault()`; a page that doesn't is moved the plain way.

## Building

`Actions > Mac and Windows`, by hand. It builds the live app and a Dev app beside it, starts them and keeps pictures and installers for 14 days. The Dev app and the live app share the address that a browser sign-in comes back to, so keep only one of them on a computer when you test signing in.

Updates need one key pair, made once with `npx tauri signer generate` on the owner's computer: the secret half as `SX_DESKTOP_UPDATE_KEY` (and `SX_DESKTOP_UPDATE_KEY_PASSWORD`), the public half as the variable `SX_DESKTOP_UPDATE_PUBKEY`. Keep a copy of the secret half somewhere safe: installed apps take updates from this key only. The copy in the Microsoft Store is updated by the Store.
