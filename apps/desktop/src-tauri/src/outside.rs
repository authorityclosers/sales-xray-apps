//! Things that open outside the app: the browser, mail, the phone app and WhatsApp. Only ever with an address that
//! core/links.rs has taken apart and put together again; never through a shell.
use std::process::{Command, Stdio};
use tauri::AppHandle;

fn quiet(program: &str, args: &[&str]) -> Command {
    let mut command = Command::new(program);
    command.args(args).stdin(Stdio::null()).stdout(Stdio::null()).stderr(Stdio::null());
    // No black window flashes up.
    #[cfg(windows)]
    { use std::os::windows::process::CommandExt; command.creation_flags(0x0800_0000); }
    command
}
fn opener(address: &str) -> Command {
    if cfg!(windows) { quiet("rundll32", &["url.dll,FileProtocolHandler", address]) } else { quiet("open", &[address]) }
}
/// True once the system took the address.
pub fn browser(address: &str) -> bool { opener(address).spawn().is_ok() }

/// "tel:": FaceTime or the iPhone on a Mac, Phone Link or whatever is set on Windows.
pub fn phone(handle: &AppHandle, number: String) {
    let handle = handle.clone();
    std::thread::spawn(move || {
        // Windows asks the person itself when nothing is set for calls.
        if !opener(&number).status().is_ok_and(|end| end.success()) { crate::notice::plain(&handle, "Nothing here makes calls yet", &format!("The number is {}.", number.trim_start_matches("tel:"))); }
    });
}

/// The chat in WhatsApp on this computer; without it, in the browser.
pub fn whatsapp(app: String, web: String) {
    std::thread::spawn(move || {
        #[cfg(windows)]
        let opened = known(r"HKCR\whatsapp") && browser(&app);
        // "open" says no when no app knows the address.
        #[cfg(not(windows))]
        let opened = opener(&app).status().is_ok_and(|end| end.success());
        if !opened { browser(&web); }
    });
}

#[cfg(windows)]
fn known(key: &str) -> bool { quiet("reg", &["query", key]).status().is_ok_and(|end| end.success()) }
#[cfg(windows)]
pub fn set_registry(key: &str, name: &str, value: &str) { let _ = quiet("reg", &["add", key, "/v", name, "/t", "REG_SZ", "/d", value, "/f"]).status(); }
