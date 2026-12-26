//! What the person switched on: the search key, and starting with the computer (off until they say so).
use crate::app;
use std::{path::PathBuf, sync::atomic::Ordering};
use tauri::{AppHandle, Manager};
use tauri_plugin_autostart::ManagerExt;
use tauri_plugin_global_shortcut::{Code, GlobalShortcutExt, Modifiers, Shortcut};

/// Started by the computer, not by a person: no window.
pub const QUIET: &str = "--quiet";

fn keys() -> Shortcut { Shortcut::new(Some(Modifiers::CONTROL | Modifiers::ALT), Code::KeyS) }
/// Present when the person switched the key off.
fn no_key(handle: &AppHandle) -> Option<PathBuf> { handle.path().app_config_dir().ok().map(|folder| folder.join("no-search-key")) }

pub fn start(handle: &AppHandle) { if !no_key(handle).is_some_and(|file| file.exists()) { hotkey(handle, true); } }

/// Whether the key works now. Another program may have it already; then it stays off, and the panel shows it off.
pub fn hotkey(handle: &AppHandle, on: bool) -> bool {
    let known = app(handle).hotkey.load(Ordering::Relaxed);
    let works = if on { known || handle.global_shortcut().register(keys()).is_ok() } else { let _ = handle.global_shortcut().unregister(keys()); false };
    app(handle).hotkey.store(works, Ordering::Relaxed);
    works
}
pub fn choose_hotkey(handle: &AppHandle, on: bool) {
    hotkey(handle, on);
    let Some(file) = no_key(handle) else { return };
    if on { let _ = std::fs::remove_file(file); } else { if let Some(folder) = file.parent() { let _ = std::fs::create_dir_all(folder); } let _ = std::fs::write(file, b""); }
}

/// The copy from the Microsoft Store: Windows starts and updates that one itself.
pub fn from_store() -> bool { cfg!(windows) && std::env::current_exe().is_ok_and(|exe| exe.components().any(|part| part.as_os_str() == "WindowsApps")) }
/// `None` where the app can't set it.
pub fn at_login(handle: &AppHandle) -> Option<bool> { if from_store() { None } else { handle.autolaunch().is_enabled().ok() } }
pub fn set_at_login(handle: &AppHandle, on: bool) { let _ = if on { handle.autolaunch().enable() } else { handle.autolaunch().disable() }; }
