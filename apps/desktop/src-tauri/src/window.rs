//! The main window: the live site, the app's own start and no-internet page, and where the window stands.
use crate::{app, outside, sign_in};
use sales_xray_desktop_core::{links::{self, Goes}, page, place::{self, Place, Screen}};
use std::{
    net::{TcpStream, ToSocketAddrs},
    sync::{atomic::{AtomicBool, Ordering}, Mutex},
    time::Duration,
};
use tauri::{
    webview::{DownloadEvent, NewWindowResponse, PageLoadEvent, PermissionKind, PermissionResponse},
    AppHandle, Manager, Monitor, WebviewUrl, WebviewWindow, WebviewWindowBuilder, WindowEvent,
};
use url::Url;

pub const MAIN: &str = "main";
/// A first page that hangs must not keep the window away.
const LONGEST_WAIT: Duration = Duration::from_millis(1500);
const LOOK_AGAIN: Duration = Duration::from_secs(5);
/// A line to the site is not yet a page: the sign-in page of a hotel's Wi-Fi takes the line and gives nothing.
const PAGE_COMES: Duration = Duration::from_secs(30);
const BRIDGE: &str = include_str!("../bridge.js");
const PAYMENT: &str = include_str!("../payment.js");

#[derive(Default)]
pub struct Window {
    /// The window waits for its first page before it is shown.
    coming: AtomicBool,
    /// Somebody looks for the internet now; `hurry` makes them look at once.
    entering: AtomicBool,
    hurry: AtomicBool,
    /// The place to open once the site is there.
    next: Mutex<String>,
    /// Whether the page that was asked for came. `None`: not known yet.
    came: Mutex<Option<bool>>,
    /// A payment or a file picker is open in the page (`links::holds_others`).
    others: AtomicBool,
    zoom: Mutex<Option<f64>>,
    /// The address of the last page. The window itself must not be asked before it has one: on a Mac that ends the app.
    at: Mutex<Option<Url>>,
    /// The one who answers the page's questions (mac.rs), as an address.
    #[cfg(target_os = "macos")]
    pub helper: Mutex<usize>,
}

pub fn window(handle: &AppHandle) -> Option<WebviewWindow> { handle.get_webview_window(MAIN) }
/// The one site this app shows, from its own settings (tauri.conf.json).
pub fn site(handle: &AppHandle) -> Url {
    match &handle.config().app.windows[0].url { WebviewUrl::External(url) => url.clone(), _ => unreachable!("the window's address is a site") }
}
fn on_site(handle: &AppHandle) -> bool { app(handle).window.at.lock().unwrap().as_ref().is_some_and(|url| links::same_site(url, &site(handle))) }
fn own(page: &str) -> Url {
    let home = if cfg!(windows) { "http://tauri.localhost/" } else { "tauri://localhost/" };
    Url::parse(&format!("{home}{page}")).expect("the app's own page")
}
pub fn show_own(handle: &AppHandle, page: &str) { if let Some(win) = window(handle) { let _ = win.navigate(own(page)); } }

pub fn build(handle: &AppHandle, show: bool) -> tauri::Result<()> {
    let site = site(handle);
    let mut config = handle.config().app.windows[0].clone();
    config.url = WebviewUrl::App("index.html".into());
    let kept = place::fits(read(handle), &screens(handle));
    let (width, height) = kept.map_or_else(|| place::first(handle.primary_monitor().ok().flatten().map(|m| screen(&m))), |p| (p.width, p.height));
    let script = BRIDGE.replace("__SITE__", site.origin().ascii_serialization().as_str());
    let payment = PAYMENT.replace("__PAYS__", &serde_json::json!(links::payment_sites(&site)).to_string());
    let (going, opening, saving) = (handle.clone(), handle.clone(), handle.clone());
    let win = WebviewWindowBuilder::from_config(handle, &config)?
        .inner_size(width, height)
        .background_color(ground(true))
        .initialization_script(script)
        .initialization_script_for_all_frames(payment)
        .on_permission_request(|_, kind| match kind {
            // For a spoken question or a voice note. The computer asks the person itself, on Windows in the page's name.
            PermissionKind::Microphone if cfg!(target_os = "macos") => PermissionResponse::Allow,
            PermissionKind::Camera | PermissionKind::Geolocation | PermissionKind::DisplayCapture => PermissionResponse::Deny,
            _ => PermissionResponse::Default,
        })
        .on_navigation(move |url| allowed(&going, url, false))
        .on_new_window(move |url, _| {
            // Only a window that stays tied to its payment can tell it how things went.
            #[cfg(target_os = "macos")]
            if crate::mac::pays(&url) || links::goes(&url, &self::site(&opening), true) == Goes::Payment {
                crate::mac::look_after_payments(&opening);
                return NewWindowResponse::Allow;
            }
            #[cfg(not(target_os = "macos"))]
            if links::goes(&url, &self::site(&opening), true) == Goes::Payment { return NewWindowResponse::Allow; }
            // Else the app has one window. A page of the site opens in it, everything else where it belongs.
            if allowed(&opening, &url, true) { if let Some(win) = window(&opening) { let _ = win.navigate(url); } }
            NewWindowResponse::Deny
        })
        .on_download(move |_, event| download(&saving, event))
        .on_page_load(|win, page| arrived(&win, page.event(), page.url()))
        .build()?;
    let _ = win.set_background_color(Some(ground(is_dark(&win))));
    #[cfg(target_os = "macos")]
    crate::mac::teach(&win);
    if let Some(place) = &kept { stand(&win, place); }
    app(handle).window.coming.store(show, Ordering::Relaxed);
    if show {
        let win = win.clone();
        std::thread::spawn(move || { std::thread::sleep(LONGEST_WAIT); appear(&win); });
    }
    let events = win.clone();
    win.on_window_event(move |event| match event {
        // Closed is put away: the page goes on hearing about chats.
        WindowEvent::CloseRequested { api, .. } => { api.prevent_close(); remember(events.app_handle()); put_away(&events); say_front(&events, false); }
        WindowEvent::Focused(front) => { say_front(&events, *front); if !*front { remember(events.app_handle()); } }
        WindowEvent::ThemeChanged(theme) => { if app(events.app_handle()).state.lock().unwrap().dark.is_none() { let _ = events.set_background_color(Some(ground(*theme == tauri::Theme::Dark))); } }
        _ => {}
    });
    Ok(())
}

/// On a Mac a window that fills the screen has to come down first, or a black screen stays behind.
fn put_away(win: &WebviewWindow) {
    if !cfg!(target_os = "macos") || !win.is_fullscreen().unwrap_or(false) { let _ = win.hide(); return; }
    let _ = win.set_fullscreen(false);
    let win = win.clone();
    std::thread::spawn(move || { std::thread::sleep(Duration::from_millis(1200)); let _ = win.hide(); });
}

/// The ground of the web app (app/window-colour.ts), so nothing white shows before the first page. The Mac's title bar has it too.
fn ground(dark: bool) -> tauri::window::Color { if dark { tauri::window::Color(0, 0, 0, 255) } else { tauri::window::Color(242, 243, 247, 255) } }
fn is_dark(win: &WebviewWindow) -> bool { matches!(win.theme(), Ok(tauri::Theme::Dark)) }
/// Light or dark, chosen by the person in the app: the title bar and the panel follow. `None`: as the computer has it.
pub fn look(handle: &AppHandle, dark: Option<bool>) {
    let Some(win) = window(handle) else { return };
    // Windows keeps it for each window by itself, a Mac for the whole app.
    for win in handle.webview_windows().values() { let _ = win.set_theme(dark.map(|dark| if dark { tauri::Theme::Dark } else { tauri::Theme::Light })); }
    let _ = win.set_background_color(Some(ground(dark.unwrap_or_else(|| is_dark(&win)))));
}

// ---------------------------------------------------------------------------------------------- where links go
fn allowed(handle: &AppHandle, url: &Url, new_window: bool) -> bool {
    match links::goes(url, &site(handle), new_window) {
        Goes::Here => true,
        // Windows asks only about the page itself, never about a frame.
        Goes::Frame if new_window || (cfg!(windows) && !links::pays(url, &site(handle))) => { outside::browser(url.as_str()); false }
        Goes::Frame => { if links::holds_others(url, &site(handle)) { app(handle).window.others.store(true, Ordering::Relaxed); } true }
        Goes::SignIn => { sign_in::begin(handle, url); false }
        // Only a Mac asks about frames; `arrived` looks again in case it was the page after all.
        Goes::Browser(_) if cfg!(target_os = "macos") && !new_window && url.scheme() == "https" && app(handle).window.others.load(Ordering::Relaxed) => true,
        Goes::Browser(address) | Goes::Mail(address) => { outside::browser(&address); false }
        Goes::Phone(number) => { outside::phone(handle, number); false }
        Goes::WhatsApp { app, web } => { outside::whatsapp(app, web); false }
        Goes::Payment | Goes::Nowhere => false,
    }
}

fn arrived(win: &WebviewWindow, event: PageLoadEvent, url: &Url) {
    let handle = win.app_handle();
    let site = site(handle);
    *app(handle).window.at.lock().unwrap() = Some(url.clone());
    if links::own_page(url) || links::same_site(url, &site) {
        if matches!(event, PageLoadEvent::Started) { app(handle).window.others.store(false, Ordering::Relaxed); }
        if links::same_site(url, &site) { came(win, url); }
        if matches!(event, PageLoadEvent::Finished) {
            appear(win);
            // The number and the names of the person before are not for the one who signs in next.
            if url.path().starts_with("/login") {
                let dark = app(handle).state.lock().unwrap().dark;
                crate::bridge::take(handle, page::State { signed_in: Some(false), dark, ..page::State::default() });
            }
            say_front(win, win.is_focused().unwrap_or(false));
        }
        return;
    }
    if url.scheme() == "about" { return; }
    // Another address got to be the page: back home with it, and the address opens in the browser.
    outside::browser(url.as_str());
    let _ = win.navigate(site);
}

/// A Mac never gets here with a page that didn't come. Windows does, with a page of its own under the site's address.
fn came(win: &WebviewWindow, url: &Url) {
    if !cfg!(windows) { *app(win.app_handle()).window.came.lock().unwrap() = Some(true); return; }
    let (handle, url) = (win.app_handle().clone(), url.clone());
    let _ = win.eval_with_callback("location.href", move |said| {
        let state = app(&handle);
        let said = said.trim_matches('"');
        if said.starts_with(&url.origin().ascii_serialization()) { *state.window.came.lock().unwrap() = Some(true); return; }
        if !said.starts_with("chrome-error:") { return; }
        *state.window.came.lock().unwrap() = Some(false);
        *state.window.at.lock().unwrap() = None;
        if !state.window.entering.load(Ordering::SeqCst) { enter(&handle, inside(&url)); }
    });
}
/// The address without the site in front.
fn inside(url: &Url) -> String { url.as_str()[url.origin().ascii_serialization().len()..].to_string() }

/// Files of the site go to Downloads, under their own name, never over another file.
fn download(handle: &AppHandle, event: DownloadEvent<'_>) -> bool {
    match event {
        DownloadEvent::Requested { url, destination } => {
            let Ok(folder) = handle.path().download_dir() else { return true };
            let named = destination.file_name().map(|name| name.to_string_lossy().into_owned()).filter(|name| !name.is_empty())
                .or_else(|| url.path_segments().and_then(|mut parts| parts.next_back().map(str::to_string))).unwrap_or_default();
            let name = links::file_name(&named);
            let (stem, end) = match name.rsplit_once('.') { Some((stem, end)) if !stem.is_empty() => (stem.to_string(), format!(".{end}")), _ => (name.clone(), String::new()) };
            let mut target = folder.join(&name);
            let mut n = 1;
            while target.exists() && n < 1000 { target = folder.join(format!("{stem} ({n}){end}")); n += 1; }
            *destination = target;
        }
        DownloadEvent::Finished { success: true, path: Some(path), .. } => {
            let name = path.file_name().map(|name| name.to_string_lossy().into_owned()).unwrap_or_default();
            crate::notice::plain(handle, "Saved in Downloads", &page::words(&name, 90));
        }
        _ => {}
    }
    true
}

// ------------------------------------------------------------------------------------------------- the site
/// Opens the site at this place, or waits quietly until there is internet and opens it then.
pub fn enter(handle: &AppHandle, place: String) {
    let state = app(handle);
    *state.window.next.lock().unwrap() = place;
    state.window.hurry.store(true, Ordering::SeqCst);
    if state.window.entering.swap(true, Ordering::SeqCst) { return; }
    let handle = handle.clone();
    std::thread::spawn(move || {
        let (state, site) = (app(&handle), site(&handle));
        loop {
            state.window.hurry.store(false, Ordering::SeqCst);
            if reachable(&site) && opens(&handle, &site) {
                state.window.entering.store(false, Ordering::SeqCst);
                // Another place was asked for in this very moment: once more.
                if state.window.hurry.load(Ordering::SeqCst) && !state.window.entering.swap(true, Ordering::SeqCst) { continue; }
                return;
            }
            if state.window.hurry.load(Ordering::SeqCst) { continue; }
            // The same page again only hides its "Looking…": nothing jumps.
            show_own(&handle, "index.html#offline");
            for _ in 0..LOOK_AGAIN.as_millis() / 100 {
                if state.window.hurry.load(Ordering::SeqCst) { break; }
                std::thread::sleep(Duration::from_millis(100));
            }
        }
    });
}
/// Goes there and waits until the page has come. False: it didn't, or another place is wanted by now.
fn opens(handle: &AppHandle, site: &Url) -> bool {
    let state = app(handle);
    // From the site to a place on the same page nothing would come, so it starts from the app's own page.
    if on_site(handle) { show_own(handle, "index.html"); std::thread::sleep(Duration::from_millis(300)); }
    let next = state.window.next.lock().unwrap().clone();
    let (Some(win), Ok(target)) = (window(handle), site.join(&next)) else { return true };
    *state.window.came.lock().unwrap() = None;
    let _ = win.navigate(target);
    for _ in 0..PAGE_COMES.as_millis() / 100 {
        std::thread::sleep(Duration::from_millis(100));
        let came = *state.window.came.lock().unwrap();
        if let Some(came) = came { return came; }
        if state.window.hurry.load(Ordering::SeqCst) { return false; }
    }
    false
}
/// A line to the site's own address says more than "Wi-Fi is on" and asks nobody else.
fn reachable(site: &Url) -> bool {
    let Some(host) = site.host_str() else { return false };
    (host, site.port_or_known_default().unwrap_or(443)).to_socket_addrs().is_ok_and(|found| found.take(3).any(|address| TcpStream::connect_timeout(&address, Duration::from_secs(4)).is_ok()))
}

/// Opens a place in the page that is on screen: the app's own way of moving, without loading everything again.
pub fn go(handle: &AppHandle, place: &str) {
    front(handle);
    let Some(win) = window(handle) else { return };
    if !on_site(handle) { return enter(handle, place.to_string()); }
    tell(&win, "open", &serde_json::json!(place));
}
/// Opens a page anew, for the end of a Connect: the page reads what came back while it loads.
pub fn load(handle: &AppHandle, place: &str) {
    front(handle);
    let Some(win) = window(handle) else { return };
    if !on_site(handle) { return enter(handle, place.to_string()); }
    tell(&win, "load", &serde_json::json!(place));
}
pub fn search(handle: &AppHandle) {
    front(handle);
    let Some(win) = window(handle) else { return };
    if on_site(handle) { tell(&win, "search", &serde_json::Value::Null); }
}
fn say_front(win: &WebviewWindow, front: bool) { if on_site(win.app_handle()) { tell(win, "front", &serde_json::json!(front)); } }
/// A word to bridge.js, which knows what to do with it. The value is JSON, so it can't become a command.
fn tell(win: &WebviewWindow, word: &str, value: &serde_json::Value) { let _ = win.eval(format!("window.__sxComputerHears?.({word:?},{value})")); }

pub fn front(handle: &AppHandle) {
    let Some(win) = window(handle) else { return };
    app(handle).window.coming.store(false, Ordering::Relaxed);
    let was_away = !win.is_visible().unwrap_or(false);
    let _ = win.show();
    let _ = win.unminimize();
    let _ = win.set_focus();
    if was_away { crate::menu::number_again(handle); }
}
fn appear(win: &WebviewWindow) { if app(win.app_handle()).window.coming.swap(false, Ordering::Relaxed) { let _ = win.show(); let _ = win.set_focus(); crate::menu::number_again(win.app_handle()); } }

/// Back, forward, reload and size of the letters, for the menu.
pub fn step(handle: &AppHandle, what: &str) {
    let Some(win) = window(handle) else { return };
    match what {
        "back" if on_site(handle) => { let _ = win.eval("history.back()"); }
        "forward" if on_site(handle) => { let _ = win.eval("history.forward()"); }
        "reload" => {
            // Through the start, so that a reload without internet doesn't end on an empty page.
            let place = on_site(handle).then(|| win.url().ok()).flatten().filter(|url| links::same_site(url, &site(handle))).map(|url| inside(&url));
            let handle = handle.clone();
            // Looking for the site can take seconds without internet; the window must not stand still for it.
            std::thread::spawn(move || match place {
                Some(_) if reachable(&site(&handle)) => { let _ = win.eval("location.reload()"); }
                place => enter(&handle, place.unwrap_or_else(|| "/".into())),
            });
        }
        "bigger" | "smaller" | "usual" => {
            let state = app(handle);
            let mut zoom = state.window.zoom.lock().unwrap();
            let next = match what { "bigger" => (zoom.unwrap_or(1.0) + 0.1).min(2.0), "smaller" => (zoom.unwrap_or(1.0) - 0.1).max(0.6), _ => 1.0 };
            *zoom = Some(next);
            let _ = win.set_zoom(next);
        }
        _ => {}
    }
}

// ----------------------------------------------------------------------------------- for the app's own pages
/// "Try again" on the page without internet.
#[tauri::command]
pub fn again(app: AppHandle) { let place = self::app(&app).window.next.lock().unwrap().clone(); enter(&app, place); }
/// "Back" while a sign-in is open in the browser: that sign-in is over.
#[tauri::command]
pub fn leave(app: AppHandle) { *self::app(&app).sign_in.lock().unwrap() = None; enter(&app, "/login".into()); }

// ----------------------------------------------------------------------------------------- where it stands
// A Mac counts in points on every screen; Windows in the pixels of one large desk.
pub fn unit(scale: f64) -> f64 { if cfg!(target_os = "macos") { scale } else { 1.0 } }
pub fn screen(monitor: &Monitor) -> Screen {
    let (area, by) = (monitor.work_area(), unit(monitor.scale_factor()));
    Screen { x: f64::from(area.position.x) / by, y: f64::from(area.position.y) / by, width: f64::from(area.size.width) / by, height: f64::from(area.size.height) / by }
}
fn screens(handle: &AppHandle) -> Vec<Screen> { handle.available_monitors().unwrap_or_default().iter().map(screen).collect() }
fn stand(win: &WebviewWindow, place: &Place) {
    // Twice: a window that comes to a screen with other pixels changes its size on the way.
    for _ in 0..2 {
        if cfg!(target_os = "macos") {
            let _ = win.set_position(tauri::LogicalPosition::new(place.x, place.y));
            let _ = win.set_size(tauri::LogicalSize::new(place.width, place.height));
        } else {
            let _ = win.set_position(tauri::PhysicalPosition::new(place.x as i32, place.y as i32));
            let _ = win.set_size(tauri::PhysicalSize::new(place.width as u32, place.height as u32));
        }
    }
    if place.full { let _ = win.maximize(); }
}
fn file(handle: &AppHandle) -> Option<std::path::PathBuf> { handle.path().app_config_dir().ok().map(|folder| folder.join("window.json")) }
fn read(handle: &AppHandle) -> Option<Place> { serde_json::from_slice(&std::fs::read(file(handle)?).ok()?).ok() }
pub fn remember(handle: &AppHandle) {
    let (Some(win), Some(file)) = (window(handle), file(handle)) else { return };
    if !win.is_visible().unwrap_or(false) || win.is_minimized().unwrap_or(true) || win.is_fullscreen().unwrap_or(true) { return; }
    let before = read(handle);
    let place = if win.is_maximized().unwrap_or(false) {
        // The size it had before, for when it is made small again.
        match before { Some(place) => Place { full: true, ..place }, None => return }
    } else {
        let (Ok(at), Ok(size)) = (win.outer_position(), win.inner_size()) else { return };
        let by = unit(win.scale_factor().unwrap_or(1.0));
        Place { x: f64::from(at.x) / by, y: f64::from(at.y) / by, width: f64::from(size.width) / by, height: f64::from(size.height) / by, full: false }
    };
    if before == Some(place) { return; }
    if let Some(folder) = file.parent() { let _ = std::fs::create_dir_all(folder); }
    let _ = std::fs::write(&file, serde_json::to_vec(&place).unwrap_or_default());
}
