//! The menus, the icon at the menu bar or in the tray, and the number on every icon.
use crate::{keep, panel, update, window};
use tauri::{
    image::Image,
    menu::{CheckMenuItem, Menu, MenuItem, PredefinedMenuItem},
    tray::{MouseButton, MouseButtonState, TrayIconBuilder, TrayIconEvent},
    AppHandle, Wry,
};

pub const TRAY: &str = "sales-xray";
#[cfg(target_os = "macos")]
const ICON: &[u8] = include_bytes!("../icons/menu-bar.png");
#[cfg(not(target_os = "macos"))]
const ICON: &[u8] = include_bytes!("../icons/32x32.png");
const LOGIN_WORDS: &str = if cfg!(target_os = "macos") { "Start with this Mac" } else { "Start with this computer" };

fn item(handle: &AppHandle, id: &str, words: &str, keys: Option<&str>) -> tauri::Result<MenuItem<Wry>> { MenuItem::with_id(handle, id, words, true, keys) }
fn line(handle: &AppHandle) -> tauri::Result<PredefinedMenuItem<Wry>> { PredefinedMenuItem::separator(handle) }

/// A right click on the icon. On Windows this is the app's only menu.
fn small(handle: &AppHandle) -> tauri::Result<Menu<Wry>> {
    let menu = Menu::with_items(handle, &[&item(handle, "front", "Open Sales XRay", None)?, &item(handle, "search", "Search", None)?, &line(handle)?])?;
    if update::ready(handle).is_some() { menu.append(&item(handle, "update", "Restart to update", None)?)?; }
    if let Some(on) = keep::at_login(handle) { menu.append(&CheckMenuItem::with_id(handle, "login", LOGIN_WORDS, true, on, None::<&str>)?)?; }
    menu.append(&line(handle)?)?;
    menu.append(&item(handle, "quit", "Quit Sales XRay", None)?)?;
    Ok(menu)
}
/// The switch was turned or an update came: the small menu is made again, as it is now.
pub fn ticks(handle: &AppHandle) { if let (Some(tray), Ok(menu)) = (handle.tray_by_id(TRAY), small(handle)) { let _ = tray.set_menu(Some(menu)); } }
pub fn update_ready(handle: &AppHandle) { ticks(handle); }

pub fn tray(handle: &AppHandle) -> tauri::Result<()> {
    TrayIconBuilder::with_id(TRAY).icon(Image::from_bytes(ICON)?).icon_as_template(cfg!(target_os = "macos")).tooltip("Sales XRay")
        .menu(&small(handle)?).show_menu_on_left_click(false)
        .on_tray_icon_event(|tray, event| if let TrayIconEvent::Click { button: MouseButton::Left, button_state: MouseButtonState::Up, .. } = event { panel::toggle(tray.app_handle()); })
        .build(handle)?;
    Ok(())
}

/// The chats that wait: on the Dock and beside the menu bar icon, or on the task bar and the tray icon.
pub fn number(handle: &AppHandle, waiting: u32) {
    let words = match waiting { 0 => "Sales XRay".to_string(), 1 => "Sales XRay, 1 chat waits".to_string(), n => format!("Sales XRay, {n} chats wait") };
    let tray = handle.tray_by_id(TRAY);
    if let Some(tray) = &tray { let _ = tray.set_tooltip(Some(words)); }
    #[cfg(target_os = "macos")]
    {
        if let Some(win) = window::window(handle) { let _ = win.set_badge_count((waiting > 0).then_some(i64::from(waiting))); }
        if let Some(tray) = &tray { let _ = tray.set_title(Some(if waiting > 0 { waiting.to_string() } else { String::new() })); }
    }
    #[cfg(windows)]
    {
        use sales_xray_desktop_core::{mark, page};
        let badge = page::badge(waiting);
        if let Some(win) = window::window(handle) {
            let picture = badge.as_deref().map(|text| { let mut rgba = vec![0; 32 * 32 * 4]; mark::draw(&mut rgba, 32, 32, (16.0, 16.0), 32.0, text); Image::new_owned(rgba, 32, 32) });
            let _ = win.set_overlay_icon(picture);
        }
        if let (Some(tray), Ok(icon)) = (&tray, Image::from_bytes(ICON)) {
            let (width, height) = (icon.width(), icon.height());
            let mut rgba = icon.rgba().to_vec();
            if let Some(text) = badge.as_deref() { let size = width as f32 * 0.68; mark::draw(&mut rgba, width, height, (width as f32 - size / 2.0, size / 2.0), size, text); }
            let _ = tray.set_icon(Some(Image::new_owned(rgba, width, height)));
        }
    }
}

/// Windows gives a window that comes back a new place on the task bar, without the number it had.
pub fn number_again(handle: &AppHandle) {
    if !cfg!(windows) { return; }
    let handle = handle.clone();
    std::thread::spawn(move || {
        // The new place is there a moment after the window.
        std::thread::sleep(std::time::Duration::from_millis(700));
        let waiting = crate::app(&handle).state.lock().unwrap().waiting.unwrap_or(0);
        if waiting > 0 { number(&handle, waiting); }
    });
}

/// The Mac's menu bar. Without "Edit" there, copy and paste have no keys.
#[cfg(target_os = "macos")]
pub fn bar(handle: &AppHandle) -> tauri::Result<Menu<Wry>> {
    use tauri::menu::{AboutMetadata, Submenu};
    let about = AboutMetadata { name: Some("Sales XRay".into()), version: Some(handle.package_info().version.to_string()), copyright: Some("Authority Closers".into()), ..Default::default() };
    let app = Submenu::with_items(handle, "Sales XRay", true, &[
        &PredefinedMenuItem::about(handle, Some("About Sales XRay"), Some(about))?, &line(handle)?,
        &PredefinedMenuItem::hide(handle, Some("Hide Sales XRay"))?, &PredefinedMenuItem::hide_others(handle, None)?, &PredefinedMenuItem::show_all(handle, None)?, &line(handle)?,
        &item(handle, "quit", "Quit Sales XRay", Some("Cmd+Q"))?,
    ])?;
    let edit = Submenu::with_items(handle, "Edit", true, &[
        &PredefinedMenuItem::undo(handle, None)?, &PredefinedMenuItem::redo(handle, None)?, &line(handle)?,
        &PredefinedMenuItem::cut(handle, None)?, &PredefinedMenuItem::copy(handle, None)?, &PredefinedMenuItem::paste(handle, None)?, &PredefinedMenuItem::select_all(handle, None)?,
    ])?;
    let view = Submenu::with_items(handle, "View", true, &[
        &item(handle, "reload", "Reload", Some("Cmd+R"))?, &line(handle)?,
        &item(handle, "usual", "Actual Size", Some("Cmd+0"))?, &item(handle, "bigger", "Zoom In", Some("Cmd+="))?, &item(handle, "smaller", "Zoom Out", Some("Cmd+-"))?, &line(handle)?,
        &PredefinedMenuItem::fullscreen(handle, None)?,
    ])?;
    let go = Submenu::with_items(handle, "Go", true, &[
        &item(handle, "back", "Back", Some("Cmd+["))?, &item(handle, "forward", "Forward", Some("Cmd+]"))?, &line(handle)?,
        &item(handle, "search", "Search", Some("Cmd+K"))?, &line(handle)?,
        &item(handle, "go:/", "Home", Some("Cmd+1"))?, &item(handle, "go:/leads", "Leads", Some("Cmd+2"))?, &item(handle, "go:/chats", "Chats", Some("Cmd+3"))?,
    ])?;
    let window = Submenu::with_items(handle, "Window", true, &[&PredefinedMenuItem::minimize(handle, None)?, &PredefinedMenuItem::maximize(handle, Some("Zoom"))?, &line(handle)?, &item(handle, "front", "Sales XRay", None)?, &line(handle)?, &PredefinedMenuItem::close_window(handle, None)?])?;
    Menu::with_items(handle, &[&app, &edit, &view, &go, &window])
}

pub fn chosen(handle: &AppHandle, id: &str) {
    match id {
        "front" => window::front(handle),
        "search" => window::search(handle),
        "update" => update::put_in(handle),
        "login" => { if let Some(on) = keep::at_login(handle) { keep::set_at_login(handle, !on); } ticks(handle); panel::refresh(handle); }
        "quit" => { window::remember(handle); handle.exit(0); }
        _ => match id.strip_prefix("go:") { Some(place) => window::go(handle, place), None => window::step(handle, id) },
    }
}
