//! Sales XRay for Mac and Windows: the live web app in its own window, and what a browser tab can't do.
//! Every decision is in ../core, with its tests; here is only what touches a window or the system.
#![cfg_attr(not(debug_assertions), windows_subsystem = "windows")]

mod bridge;
mod keep;
#[cfg(target_os = "macos")]
mod mac;
mod menu;
mod notice;
mod outside;
mod panel;
mod sign_in;
mod update;
mod window;

use sales_xray_desktop_core::{page, sign_in::Started, toast};
use std::sync::{atomic::AtomicBool, Mutex};
use tauri::{AppHandle, Manager};

/// What the app knows while it runs. Nothing of a person is written to the disk, and it is forgotten when they sign out.
#[derive(Default)]
pub struct App {
    pub state: Mutex<page::State>,
    pub told: Mutex<page::Told>,
    pub notices: Mutex<toast::Kept>,
    pub sign_in: Mutex<Option<Started>>,
    pub window: window::Window,
    pub panel: panel::Panel,
    pub update: update::Ready,
    pub hotkey: AtomicBool,
}
pub fn app(handle: &AppHandle) -> tauri::State<'_, App> { handle.state::<App>() }

/// Opened again, from its icon or by a link: the running app answers.
fn launched(handle: &AppHandle, args: &[String]) {
    // For the picture a build takes of its own panel.
    if args.iter().any(|arg| arg == "--panel") { return panel::show(handle, true); }
    match args.iter().skip(1).find(|arg| arg.starts_with(&format!("{}:", sales_xray_desktop_core::sign_in::SCHEME))) {
        Some(link) => if !notice::opened(handle, link) { sign_in::returned(handle, link) },
        None => if !args.iter().any(|arg| arg == keep::QUIET) { window::front(handle) },
    }
}

fn main() {
    let args: Vec<String> = std::env::args().collect();
    let quiet = args.iter().any(|arg| arg == keep::QUIET);
    let mut builder = tauri::Builder::default()
        // First, so a second start ends before it opens anything.
        .plugin(tauri_plugin_single_instance::init(|handle, args, _folder| launched(handle, &args)))
        .plugin(tauri_plugin_autostart::init(tauri_plugin_autostart::MacosLauncher::LaunchAgent, Some(vec![keep::QUIET])))
        .plugin(tauri_plugin_global_shortcut::Builder::new().with_handler(|handle, _keys, event| {
            if event.state() == tauri_plugin_global_shortcut::ShortcutState::Pressed { window::search(handle); }
        }).build())
        .plugin(tauri_plugin_updater::Builder::new().build());
    builder = builder
        .manage(App::default())
        .on_menu_event(|handle, event| menu::chosen(handle, event.id().as_ref()))
        .invoke_handler(tauri::generate_handler![
            bridge::state, bridge::notice, bridge::browser, bridge::about,
            window::again, window::leave, sign_in::reopen,
            panel::panel, panel::size, panel::close, panel::place, panel::find, panel::login, panel::hotkey, panel::update
        ])
        .setup(move |app| {
            let handle = app.handle();
            #[cfg(target_os = "macos")]
            app.set_menu(menu::bar(handle)?)?;
            window::build(handle, !quiet)?;
            panel::build(handle)?;
            menu::tray(handle)?;
            notice::prepare(handle);
            keep::start(handle);
            window::enter(handle, "/".into());
            if args.len() > 1 { launched(handle, &args); }
            update::watch(handle);
            Ok(())
        });
    builder.build(tauri::generate_context!()).expect("Sales XRay starts").run(|handle, event| match event {
        // The last window closed is not the end: chats still come in.
        tauri::RunEvent::ExitRequested { api, code: None, .. } => api.prevent_exit(),
        tauri::RunEvent::Exit => window::remember(handle),
        #[cfg(target_os = "macos")]
        tauri::RunEvent::Reopen { .. } => window::front(handle),
        #[cfg(target_os = "macos")]
        tauri::RunEvent::Opened { urls } => for url in urls { sign_in::returned(handle, url.as_str()) },
        _ => {}
    });
}
