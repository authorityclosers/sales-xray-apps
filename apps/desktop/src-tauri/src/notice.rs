//! Notices of the computer itself. A click opens the very chat.
use crate::window;
use sales_xray_desktop_core::page::Notice;
use tauri::AppHandle;

pub fn plain(handle: &AppHandle, title: &str, body: &str) { send(handle, title.to_string(), body.to_string(), None); }
pub fn show(handle: &AppHandle, notice: Notice) { send(handle, notice.title, notice.body, Some(notice.open)); }
fn clicked(handle: &AppHandle, place: Option<&str>) { match place { Some(place) => window::go(handle, place), None => window::front(handle) } }

#[cfg(target_os = "macos")]
mod system {
    use super::*;
    pub fn prepare(_: &AppHandle) {}
    /// macOS shows its question once and remembers the answer.
    pub fn ask() { tauri::async_runtime::spawn(async { let _ = mac_usernotifications::request_auth().await; }); }
    pub fn send(handle: &AppHandle, title: String, body: String, place: Option<String>) {
        let handle = handle.clone();
        tauri::async_runtime::spawn(async move {
            let notice = mac_usernotifications::Notification::new().title(&title).message(&body).sound(mac_usernotifications::sound::DEFAULT)
                .timeout(std::time::Duration::from_secs(12 * 60 * 60)).send().await;
            let Ok(notice) = notice else { return };
            if notice.response().await.is_ok_and(|response| response.is_default_action()) { clicked(&handle, place.as_deref()); }
        });
    }
}

#[cfg(windows)]
mod system {
    use super::*;
    use crate::outside::set_registry;
    use tauri::Manager;
    use tauri_winrt_notification::{Sound, Toast};
    /// The name and the icon Windows puts on the notices of this app.
    pub fn prepare(handle: &AppHandle) {
        let key = format!(r"HKCU\Software\Classes\AppUserModelId\{}", handle.config().identifier);
        set_registry(&key, "DisplayName", handle.config().product_name.as_deref().unwrap_or("Sales XRay"));
        let Ok(folder) = handle.path().app_local_data_dir() else { return };
        let icon = folder.join("notice.png");
        if std::fs::create_dir_all(&folder).is_ok() && std::fs::write(&icon, include_bytes!("../icons/128x128.png")).is_ok() { set_registry(&key, "IconUri", &icon.to_string_lossy()); }
    }
    pub fn ask() {}
    pub fn send(handle: &AppHandle, title: String, body: String, place: Option<String>) {
        let clicks = handle.clone();
        let _ = Toast::new(&handle.config().identifier).title(&title).text1(&body).sound(Some(Sound::Default))
            .on_activated(move |_| { clicked(&clicks, place.as_deref()); Ok(()) }).show();
    }
}

#[cfg(not(any(windows, target_os = "macos")))]
mod system {
    use super::*;
    pub fn prepare(_: &AppHandle) {}
    pub fn ask() {}
    pub fn send(handle: &AppHandle, _: String, _: String, place: Option<String>) { let _ = (handle, place, clicked as fn(&AppHandle, Option<&str>)); }
}

pub use system::{ask, prepare};
use system::send;
