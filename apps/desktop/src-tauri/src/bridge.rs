//! The four words the site may say to the app (capabilities/page.json lets no other page say them, and lets this page
//! say nothing else). `bridge.js` gives them to the page as `window.SXComputer`.
use crate::{app, menu, notice, outside, panel, window};
use sales_xray_desktop_core::{links, page};
use tauri::{AppHandle, WebviewWindow};

/// Who waits, the number and the next follow-up.
#[tauri::command]
pub fn state(app: AppHandle, now: page::State) {
    let now = now.checked(&window::site(&app));
    let signed_in = now.is_signed_in();
    // Until the person said yes or no the system asks once, when there is somebody to tell something.
    if signed_in && !self::app(&app).state.lock().unwrap().is_signed_in() { notice::ask(); }
    take(&app, now);
}

pub fn take(handle: &AppHandle, now: page::State) {
    let (changed, look, left) = {
        let state = app(handle);
        let mut kept = state.state.lock().unwrap();
        let (changed, look, left) = (*kept != now, kept.dark != now.dark, kept.is_signed_in() && !now.is_signed_in());
        *kept = now.clone();
        (changed, look, left)
    };
    if look { window::look(handle, now.dark); }
    if left { notice::forget(handle); }
    if changed { menu::number(handle, now.waiting.unwrap_or(0)); panel::refresh(handle); }
}

/// A chat needs this person. True when it is on the screen now; not while they look at the window, which says it itself.
#[tauri::command]
pub fn notice(app: AppHandle, window: WebviewWindow, notice: page::Notice) -> bool {
    let Some(notice) = notice.checked(&window::site(&app)) else { return false };
    if window.is_visible().unwrap_or(false) && window.is_focused().unwrap_or(false) { return false; }
    let state = self::app(&app);
    let signed_in = state.state.lock().unwrap().is_signed_in();
    if !signed_in || !state.told.lock().unwrap().may(&notice.key, std::time::Instant::now()) { return false; }
    notice::show(&app, notice);
    true
}

/// Google's or Facebook's sign-in for a Connect, in the person's own browser. Any other address: false.
#[tauri::command]
pub fn browser(url: String) -> bool { links::connects(&url).is_some_and(|address| outside::browser(&address)) }

#[derive(serde::Serialize)]
pub struct About { version: String, system: &'static str, front: bool }
#[tauri::command]
pub fn about(app: AppHandle, window: WebviewWindow) -> About {
    About { version: app.package_info().version.to_string(), system: if cfg!(target_os = "macos") { "mac" } else { "windows" }, front: window.is_focused().unwrap_or(false) }
}
