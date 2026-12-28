//! Notices of the computer itself. A click opens the very chat.
use crate::window;
use sales_xray_desktop_core::page::Notice;
use tauri::AppHandle;

pub fn plain(handle: &AppHandle, title: &str, body: &str) { send(handle, title.to_string(), body.to_string(), None); }
pub fn show(handle: &AppHandle, notice: Notice) { send(handle, notice.title, notice.body, Some(notice.open)); }
fn clicked(handle: &AppHandle, place: Option<&str>) { match place { Some(place) => window::go(handle, place), None => window::front(handle) } }
/// Signed out: what the notices said is not for the next one at this computer.
pub fn forget(handle: &AppHandle) {
    *crate::app(handle).notices.lock().unwrap() = Default::default();
    *crate::app(handle).told.lock().unwrap() = Default::default();
    system::clear(handle);
}
/// A click that comes back as a link (Windows). False: the link is not of a notice.
pub fn opened(handle: &AppHandle, link: &str) -> bool {
    let known = crate::app(handle).notices.lock().unwrap().opened(link);
    if let Some(place) = &known { clicked(handle, place.as_deref()); }
    known.is_some()
}

#[cfg(target_os = "macos")]
mod system {
    use super::*;
    pub fn prepare(_: &AppHandle) {}
    /// macOS shows its question once and remembers the answer. The number on the Dock needs the same yes ("Badge").
    pub fn ask() {
        use objc2_user_notifications::{UNAuthorizationOptions, UNUserNotificationCenter};
        // Outside an .app there is nobody to ask, and macOS ends a program that tries.
        if mac_usernotifications::check_bundle().is_err() { return; }
        let wanted = UNAuthorizationOptions::Alert | UNAuthorizationOptions::Sound | UNAuthorizationOptions::Badge;
        let answered = block2::RcBlock::new(|_: objc2::runtime::Bool, _: *mut objc2_foundation::NSError| {});
        UNUserNotificationCenter::currentNotificationCenter().requestAuthorizationWithOptions_completionHandler(wanted, &answered);
    }
    pub fn clear(_: &AppHandle) {
        if mac_usernotifications::check_bundle().is_err() { return; }
        objc2_user_notifications::UNUserNotificationCenter::currentNotificationCenter().removeAllDeliveredNotifications();
    }
    pub fn send(handle: &AppHandle, title: String, body: String, place: Option<String>) {
        let handle = handle.clone();
        tauri::async_runtime::spawn(async move {
            let notice = mac_usernotifications::Notification::new().title(&title).message(&body).default_sound()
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
    use sales_xray_desktop_core::toast;
    use tauri::Manager;
    use windows::{core::{Result, HSTRING}, Data::Xml::Dom::XmlDocument, UI::Notifications::{ToastNotification, ToastNotificationManager}};
    #[link(name = "kernel32")]
    extern "system" { fn GetCurrentApplicationUserModelId(length: *mut u32, id: *mut u16) -> i32; }
    /// The copy from the Microsoft Store has a name of its own; under another one Windows shows nothing of it.
    fn store_id() -> Option<String> {
        let (mut length, mut id) = (256_u32, [0_u16; 256]);
        // Windows writes at most `length` letters and says how many, with the zero at the end; not from the Store: an error.
        let answer = unsafe { GetCurrentApplicationUserModelId(&mut length, id.as_mut_ptr()) };
        (answer == 0 && (2..=256).contains(&length)).then(|| String::from_utf16_lossy(&id[..length as usize - 1]))
    }
    /// The installers put the app into the Start menu, under its own identifier.
    fn in_start_menu(name: &str) -> bool {
        ["APPDATA", "ProgramData"].iter().filter_map(std::env::var_os).any(|root| {
            let programs = std::path::PathBuf::from(root).join(r"Microsoft\Windows\Start Menu\Programs");
            [format!("{name}.lnk"), format!(r"{name}\{name}.lnk")].iter().any(|link| programs.join(link).exists())
        })
    }
    /// Windows takes the name and the icon of a notice from the Start menu, or from the Store's copy. Only without both are
    /// they written down here: Windows shows such an icon in turned colours when the screen is light.
    pub fn prepare(handle: &AppHandle) {
        let name = handle.config().product_name.as_deref().unwrap_or("Sales XRay");
        if store_id().is_some() || in_start_menu(name) { return; }
        let key = format!(r"HKCU\Software\Classes\AppUserModelId\{}", handle.config().identifier);
        set_registry(&key, "DisplayName", name);
        let Ok(folder) = handle.path().app_local_data_dir() else { return };
        let icon = folder.join("notice.png");
        if std::fs::create_dir_all(&folder).is_ok() && std::fs::write(&icon, include_bytes!("../icons/128x128.png")).is_ok() { set_registry(&key, "IconUri", &icon.to_string_lossy()); }
    }
    fn put_up(id: &str, text: &str) -> Result<()> {
        let written = XmlDocument::new()?;
        written.LoadXml(&HSTRING::from(text))?;
        ToastNotificationManager::CreateToastNotifierWithId(&HSTRING::from(id))?.Show(&ToastNotification::CreateToastNotification(&written)?)
    }
    pub fn ask() {}
    fn id(handle: &AppHandle) -> String { store_id().unwrap_or_else(|| handle.config().identifier.clone()) }
    pub fn clear(handle: &AppHandle) { let _ = ToastNotificationManager::History().and_then(|list| list.ClearWithId(&HSTRING::from(id(handle)))); }
    pub fn send(handle: &AppHandle, title: String, body: String, place: Option<String>) {
        let link = crate::app(handle).notices.lock().unwrap().keep(place);
        let _ = put_up(&id(handle), &toast::write(&title, &body, &link));
    }
}

#[cfg(not(any(windows, target_os = "macos")))]
mod system {
    use super::*;
    pub fn prepare(_: &AppHandle) {}
    pub fn ask() {}
    pub fn clear(_: &AppHandle) {}
    pub fn send(handle: &AppHandle, _: String, _: String, place: Option<String>) { let _ = (handle, place, clicked as fn(&AppHandle, Option<&str>)); }
}

pub use system::{ask, prepare};
use system::send;
