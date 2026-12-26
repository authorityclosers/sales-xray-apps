/// Every word a page can say to the app. A page may only use those its capability names (capabilities/).
const COMMANDS: &[&str] = &[
    // The site, in the main window: page.json
    "state", "notice", "browser", "about", //
    // The app's own pages: own.json
    "again", "leave", "reopen", "panel", "size", "close", "place", "find", "login", "hotkey", "update",
];

fn main() {
    tauri_build::try_build(tauri_build::Attributes::new().app_manifest(tauri_build::AppManifest::new().commands(COMMANDS))).expect("the app's settings are whole");
}
