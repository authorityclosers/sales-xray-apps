//! New versions: fetched quietly, checked against the app's own key, put in when the person says so.
//! A build without a key (tests, the Dev app) and the Microsoft Store copy never ask for one.
use crate::{app, keep, menu, panel};
use std::{sync::Mutex, time::Duration};
use tauri::AppHandle;
use tauri_plugin_updater::{Update, UpdaterExt};

const FIRST: Duration = Duration::from_secs(20);
const AGAIN: Duration = Duration::from_secs(6 * 60 * 60);

/// Fetched and its signature checked; only the restart is missing.
#[derive(Default)]
pub struct Ready(Mutex<Option<(Update, Vec<u8>)>>);

pub fn ready(handle: &AppHandle) -> Option<String> { app(handle).update.0.lock().unwrap().as_ref().map(|(update, _)| update.version.clone()) }
fn on(handle: &AppHandle) -> bool { !keep::from_store() && handle.config().plugins.0.get("updater").and_then(|updater| updater["pubkey"].as_str()).is_some_and(|key| !key.is_empty()) }

pub fn watch(handle: &AppHandle) {
    if !on(handle) { return; }
    let handle = handle.clone();
    std::thread::spawn(move || {
        std::thread::sleep(FIRST);
        loop {
            // No word when it fails: without internet, or with nothing new, there is nothing for the person to do.
            let _ = tauri::async_runtime::block_on(fetch(&handle));
            std::thread::sleep(AGAIN);
        }
    });
}
async fn fetch(handle: &AppHandle) -> Result<(), tauri_plugin_updater::Error> {
    let Some(update) = handle.updater_builder().timeout(Duration::from_secs(600)).build()?.check().await? else { return Ok(()) };
    if ready(handle).as_deref() == Some(update.version.as_str()) { return Ok(()); }
    // The plugin gives the file back only when its signature is of our key and for this version.
    let file = update.download(|_, _| {}, || {}).await?;
    *app(handle).update.0.lock().unwrap() = Some((update, file));
    menu::update_ready(handle);
    panel::refresh(handle);
    Ok(())
}
/// "Restart to update".
pub fn put_in(handle: &AppHandle) {
    let handle = handle.clone();
    std::thread::spawn(move || {
        let Some((update, file)) = app(&handle).update.0.lock().unwrap().take() else { return };
        crate::window::remember(&handle);
        // On Windows the installer ends this app itself and starts the new one.
        if update.install(file).is_ok() { handle.restart(); }
        menu::update_ready(&handle);
        panel::refresh(&handle);
    });
}
