//! The small panel at the menu bar (Mac) or above the task bar (Windows): who waits, the next follow-up, start.
//! It shows what the page last said; it asks nobody anything and holds no sign-in.
use crate::{app, keep, menu, update, window};
use sales_xray_desktop_core::{links, page, place::{self, Screen}};
use serde::Serialize;
use std::{sync::Mutex, time::{Duration, Instant}};
use tauri::{AppHandle, Manager, WebviewUrl, WebviewWindow, WebviewWindowBuilder, WindowEvent};

pub const PANEL: &str = "panel";
const WIDTH: f64 = 340.0;

#[derive(Default)]
pub struct Panel(Mutex<Times>);
#[derive(Default)]
struct Times { shown: Option<Instant>, hidden: Option<Instant>, kept: bool }

fn window_of(handle: &AppHandle) -> Option<WebviewWindow> { handle.get_webview_window(PANEL) }

pub fn build(handle: &AppHandle) -> tauri::Result<()> {
    let panel = WebviewWindowBuilder::new(handle, PANEL, WebviewUrl::App("panel.html".into()))
        .title("Sales XRay").inner_size(WIDTH, 300.0).resizable(false).maximizable(false).minimizable(false)
        .always_on_top(true).skip_taskbar(true).shadow(true).visible(false)
        // Its own pages only, whatever is written in them.
        .on_navigation(links::own_page);
    #[cfg(target_os = "macos")]
    let panel = panel.title_bar_style(tauri::TitleBarStyle::Overlay).hidden_title(true);
    #[cfg(not(target_os = "macos"))]
    let panel = panel.decorations(false);
    let win = panel.build()?;
    #[cfg(target_os = "macos")]
    without_buttons(&win);
    let handle = handle.clone();
    win.on_window_event(move |event| match event {
        // A click anywhere else puts it away. Right after it opens, Windows says "not in front" once by itself.
        WindowEvent::Focused(false) => {
            let stay = { let state = app(&handle); let times = state.panel.0.lock().unwrap(); times.kept || times.shown.is_some_and(|at| at.elapsed() < Duration::from_millis(600)) };
            if !stay { hide(&handle); }
        }
        WindowEvent::CloseRequested { api, .. } => { api.prevent_close(); hide(&handle); }
        _ => {}
    });
    Ok(())
}

/// A click on the icon.
pub fn toggle(handle: &AppHandle) {
    let Some(win) = window_of(handle) else { return };
    // The click itself has just put the panel away; it must not come back at once.
    let just_now = app(handle).panel.0.lock().unwrap().hidden.is_some_and(|at| at.elapsed() < Duration::from_millis(350));
    if win.is_visible().unwrap_or(false) { hide(handle); } else if !just_now { show(handle, false); }
}
/// `keep`: it stays although it is not in front (the pictures the build takes).
pub fn show(handle: &AppHandle, keep: bool) {
    let Some(win) = window_of(handle) else { return };
    stand(handle, &win);
    { let state = app(handle); let mut times = state.panel.0.lock().unwrap(); times.shown = Some(Instant::now()); times.kept = keep; }
    refresh(handle);
    let _ = win.show();
    let _ = win.set_focus();
}
fn hide(handle: &AppHandle) {
    if let Some(win) = window_of(handle) { let _ = win.hide(); }
    app(handle).panel.0.lock().unwrap().hidden = Some(Instant::now());
}
fn stand(handle: &AppHandle, win: &WebviewWindow) {
    // Twice: a window that comes to a screen with other pixels changes its size on the way.
    for _ in 0..2 { stand_once(handle, win); }
}
/// Everything as window.rs counts it: a Mac in points on every screen, Windows in the pixels of one large desk.
fn stand_once(handle: &AppHandle, win: &WebviewWindow) {
    #[cfg(target_os = "macos")]
    let by = crate::mac::icon_scale(handle);
    #[cfg(not(target_os = "macos"))]
    let by = 1.0;
    let icon = handle.tray_by_id(menu::TRAY).and_then(|tray| tray.rect().ok().flatten()).map(|rect| { let (at, size) = (rect.position.to_physical::<f64>(1.0), rect.size.to_physical::<f64>(1.0)); Screen { x: at.x / by, y: at.y / by, width: size.width / by, height: size.height / by } });
    let monitor = icon.and_then(|icon| handle.monitor_from_point(icon.x + icon.width / 2.0, icon.y + icon.height / 2.0).ok().flatten()).or_else(|| handle.primary_monitor().ok().flatten());
    let (Some(monitor), Ok(size)) = (monitor, win.outer_size()) else { return };
    let screen = window::screen(&monitor);
    let own = window::unit(win.scale_factor().unwrap_or(1.0));
    // An icon Windows keeps behind the little arrow has no place of its own: then the corner.
    let corner = Screen { x: screen.x + screen.width, y: if cfg!(windows) { screen.y + screen.height } else { screen.y }, width: 0.0, height: 0.0 };
    let icon = icon.filter(|icon| icon.width > 0.0).unwrap_or(corner);
    let (x, y) = place::panel(icon, (f64::from(size.width) / own, f64::from(size.height) / own), screen, !cfg!(windows));
    let _ = if cfg!(target_os = "macos") { win.set_position(tauri::LogicalPosition::new(x, y)) } else { win.set_position(tauri::PhysicalPosition::new(x as i32, y as i32)) };
}

/// On a Mac the panel is a usual window with its bar laid over the page, so the system gives it its round corners and its
/// shadow; only the three buttons go. Windows 11 rounds a window without a frame by itself.
#[cfg(target_os = "macos")]
fn without_buttons(win: &WebviewWindow) {
    use objc2::{msg_send, runtime::AnyObject};
    let Ok(frame) = win.ns_window() else { return };
    let frame = frame.cast::<AnyObject>();
    // NSWindowButton: close, minimise, zoom.
    for kind in 0..3usize {
        // On the main thread, while the app starts, with the window made a line before.
        unsafe {
            let button: *mut AnyObject = msg_send![frame, standardWindowButton: kind];
            if !button.is_null() { let _: () = msg_send![button, setHidden: true]; }
        }
    }
}

// ---------------------------------------------------------------------------------------- what the panel shows
#[derive(Serialize)]
#[serde(rename_all = "camelCase")]
pub struct Shows { state: page::State, mac: bool, version: String, hotkey: bool, login: Option<bool>, update: Option<String> }
fn shows(handle: &AppHandle) -> Shows {
    Shows { state: app(handle).state.lock().unwrap().clone(), mac: cfg!(target_os = "macos"), version: handle.package_info().version.to_string(), hotkey: app(handle).hotkey.load(std::sync::atomic::Ordering::Relaxed), login: keep::at_login(handle), update: update::ready(handle) }
}
/// Says it to the panel, if it is there. The words travel as data.
pub fn refresh(handle: &AppHandle) {
    if let (Some(win), Ok(shows)) = (window_of(handle), serde_json::to_string(&shows(handle))) { let _ = win.eval(format!("window.panel?.show({shows})")); }
}

#[tauri::command]
pub fn panel(app: AppHandle) -> Shows { shows(&app) }
/// The panel is as high as what stands in it.
#[tauri::command]
pub fn size(app: AppHandle, height: f64) {
    let Some(win) = window_of(&app) else { return };
    let _ = win.set_size(tauri::LogicalSize::new(WIDTH, height.clamp(80.0, 640.0)));
    // On Windows it stands on the task bar, so it grows upwards.
    if cfg!(windows) { stand(&app, &win); }
}
#[tauri::command]
pub fn close(app: AppHandle) { hide(&app); }
#[tauri::command]
pub fn place(app: AppHandle, open: String) {
    let Some(place) = links::place(&open, &window::site(&app)) else { return };
    hide(&app);
    window::go(&app, &place);
}
#[tauri::command]
pub fn find(app: AppHandle) { hide(&app); window::search(&app); }
#[tauri::command]
pub fn login(app: AppHandle, on: bool) { keep::set_at_login(&app, on); menu::ticks(&app); refresh(&app); }
#[tauri::command]
pub fn hotkey(app: AppHandle, on: bool) { keep::choose_hotkey(&app, on); refresh(&app); }
#[tauri::command]
pub fn update(app: AppHandle) { update::put_in(&app); }
