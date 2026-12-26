//! Signing in through the person's own browser: Google, Facebook and Apple refuse it inside an app.
//! core/sign_in.rs keeps the secret word and reads what comes back.
use crate::{app, outside, window};
use sales_xray_desktop_core::sign_in::{self, Back};
use std::time::{Duration, Instant};
use tauri::{webview::Cookie, AppHandle};
use url::Url;

/// The page went to the site's start of a sign-in: that goes to the browser, and the window says so.
pub fn begin(handle: &AppHandle, url: &Url) {
    let started = sign_in::start(url, Instant::now());
    outside::browser(&started.browser);
    *app(handle).sign_in.lock().unwrap() = Some(started);
    let handle = handle.clone();
    // Not from inside the question "may this page open?".
    std::thread::spawn(move || window::show_own(&handle, "browser.html"));
}
/// "Open it again".
#[tauri::command]
pub fn reopen(app: AppHandle) {
    let address = self::app(&app).sign_in.lock().unwrap().as_ref().map(|started| started.browser.clone());
    match address { Some(address) => { outside::browser(&address); } None => window::leave(app) }
}

/// The browser brought somebody back.
pub fn returned(handle: &AppHandle, link: &str) {
    let back = { let state = app(handle); let mut open = state.sign_in.lock().unwrap(); sign_in::back(link, &mut open, Instant::now()) };
    match back {
        Back::Open(place) => window::load(handle, &place),
        Back::Redeem { code, verifier } => {
            window::front(handle);
            let handle = handle.clone();
            std::thread::spawn(move || redeem(&handle, &code, &verifier));
        }
        Back::Ignore => {}
    }
}

/// The one-time code for a session. The app asks, not the page: neither the code nor the word is ever in a page, an
/// address or a history. The session goes straight into the window's cookies.
fn redeem(handle: &AppHandle, code: &str, verifier: &str) {
    let site = window::site(handle);
    let flow = app(handle).sign_in.lock().unwrap().take().and_then(|started| started.flow);
    let page = swap(handle, &site, code, verifier).map_or_else(|| sign_in::failed(flow.as_deref()), |location| sign_in::next_page(location.as_deref(), &site, flow.as_deref()));
    if let (Some(win), Ok(target)) = (window::window(handle), site.join(&page)) { let _ = win.navigate(target); }
}
fn swap(handle: &AppHandle, site: &Url, code: &str, verifier: &str) -> Option<Option<String>> {
    let body = url::form_urlencoded::Serializer::new(String::new()).append_pair("code", code).append_pair("verifier", verifier).finish();
    let system = if cfg!(target_os = "macos") { "Macintosh" } else { "Windows" };
    let answer = reqwest::blocking::Client::builder().redirect(reqwest::redirect::Policy::none()).timeout(Duration::from_secs(20))
        .user_agent(format!("SalesXrayApp/1 ({system}) SalesXrayComputer/{}", handle.package_info().version)).build().ok()?
        .post(site.join("/v1/auth/google/app-exchange").ok()?)
        .header(reqwest::header::CONTENT_TYPE, "application/x-www-form-urlencoded").body(body).send().ok()?;
    let win = window::window(handle)?;
    for line in answer.headers().get_all(reqwest::header::SET_COOKIE) {
        let Some(mut cookie) = line.to_str().ok().and_then(|line| Cookie::parse(line.to_string()).ok()) else { continue };
        if !sign_in::own_cookie(cookie.name()) || cookie.value().is_empty() { continue; }
        cookie.set_domain(site.host_str()?.to_string());
        win.set_cookie(cookie).ok()?;
    }
    Some(answer.headers().get(reqwest::header::LOCATION).and_then(|location| location.to_str().ok()).map(str::to_string))
}
