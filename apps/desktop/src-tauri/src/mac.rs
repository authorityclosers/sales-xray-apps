//! What the window library leaves out on a Mac: the page's own questions ("Sign out anyway?"), a page that closes its
//! window, and the second window of a payment.
use crate::{app, menu};
use block2::Block;
use objc2::{class, ffi, msg_send, rc::Retained, runtime::{AnyClass, AnyObject, Bool, Imp, Sel}, sel};
use objc2_foundation::{NSArray, NSString};
use std::{ptr::null, sync::mpsc, time::Duration};
use tauri::{AppHandle, WebviewWindow};

type Thing = *mut AnyObject;

/// True for the first button.
unsafe fn ask(words: *mut NSString, buttons: &[&str]) -> bool {
    let alert: Retained<AnyObject> = msg_send![class!(NSAlert), new];
    if let Some(words) = words.as_ref() { let _: () = msg_send![&*alert, setMessageText: words]; }
    for button in buttons { let button = NSString::from_str(button); let _: Thing = msg_send![&*alert, addButtonWithTitle: &*button]; }
    let pressed: isize = msg_send![&*alert, runModal];
    pressed == 1000
}
unsafe extern "C-unwind" fn alert(_: Thing, _: Sel, _: Thing, words: *mut NSString, _: Thing, done: *mut Block<dyn Fn()>) { ask(words, &["OK"]); (*done).call(()); }
unsafe extern "C-unwind" fn confirm(_: Thing, _: Sel, _: Thing, words: *mut NSString, _: Thing, done: *mut Block<dyn Fn(Bool)>) { (*done).call((Bool::new(ask(words, &["OK", "Cancel"])),)); }
/// The page closed its own window. Not at once: the page is still speaking.
unsafe extern "C-unwind" fn closed(_: Thing, _: Sel, page: Thing) {
    let window: Thing = msg_send![page, window];
    if !window.is_null() { let _: () = msg_send![window, performSelector: sel!(performClose:), withObject: null::<AnyObject>(), afterDelay: 0.0_f64]; }
}

/// Without these a page's question is answered "no" and nobody sees it.
pub fn teach(win: &WebviewWindow) {
    let handle = tauri::Manager::app_handle(win).clone();
    let _ = win.with_webview(move |page| unsafe {
        let page = page.inner().cast::<AnyObject>();
        let helper: Thing = msg_send![page, UIDelegate];
        let Some(known) = helper.as_ref() else { return };
        let class = (known.class() as *const AnyClass).cast_mut();
        let add = |name: Sel, does: *const (), kinds: &std::ffi::CStr| { let _ = ffi::class_addMethod(class, name, std::mem::transmute::<*const (), Imp>(does), kinds.as_ptr()); };
        add(sel!(webView:runJavaScriptAlertPanelWithMessage:initiatedByFrame:completionHandler:), alert as *const (), c"v@:@@@@?");
        add(sel!(webView:runJavaScriptConfirmPanelWithMessage:initiatedByFrame:completionHandler:), confirm as *const (), c"v@:@@@@?");
        add(sel!(webViewDidClose:), closed as *const (), c"v@:@");
        // The page looks only once what its helper can do.
        let _: () = msg_send![page, setUIDelegate: null::<AnyObject>()];
        let _: () = msg_send![page, setUIDelegate: helper];
        // A payment asks its server first and opens the window a moment after the click. window.rs decides about every window.
        let settings: Retained<AnyObject> = msg_send![page, configuration];
        let settings: Retained<AnyObject> = msg_send![&*settings, preferences];
        let _: () = msg_send![&*settings, setJavaScriptCanOpenWindowsAutomatically: true];
        // It lives as long as the window, and the window as long as the app.
        *app(&handle).window.helper.lock().unwrap() = helper as usize;
    });
}

/// A payment's second window: it says whose page it shows, and closes when the payment closes it.
pub fn look_after_payments(handle: &AppHandle) {
    let handle = handle.clone();
    std::thread::spawn(move || loop {
        std::thread::sleep(Duration::from_millis(300));
        let (say, hear) = mpsc::channel();
        let inside = handle.clone();
        if handle.run_on_main_thread(move || { let _ = say.send(unsafe { payments(&inside) }); }).is_err() || !hear.recv().unwrap_or(false) { return; }
    });
}
/// True while there is one. The app's own windows never hold a bare web page.
unsafe fn payments(handle: &AppHandle) -> bool {
    let helper = *app(handle).window.helper.lock().unwrap() as Thing;
    let program: Thing = msg_send![class!(NSApplication), sharedApplication];
    let windows: Retained<NSArray<AnyObject>> = msg_send![program, windows];
    let mut open = false;
    for window in windows.iter() {
        let page: Thing = msg_send![&*window, contentView];
        if page.is_null() { continue; }
        let bare: bool = msg_send![page, isMemberOfClass: class!(WKWebView)];
        let seen: bool = msg_send![&*window, isVisible];
        if !bare || !seen { continue; }
        open = true;
        let has: Thing = msg_send![page, UIDelegate];
        if has.is_null() && !helper.is_null() { let _: () = msg_send![page, setUIDelegate: helper]; }
        let address: Thing = msg_send![page, URL];
        let host: *mut NSString = if address.is_null() { std::ptr::null_mut() } else { msg_send![address, host] };
        let name = host.as_ref().map(|host| host.to_string()).filter(|host| !host.is_empty()).unwrap_or_else(|| "Payment".into());
        let _: () = msg_send![&*window, setTitle: &*NSString::from_str(&name)];
    }
    open
}

/// How many dots make a point on the screen whose menu bar holds the icon.
pub fn icon_scale(handle: &AppHandle) -> f64 {
    let found = handle.tray_by_id(menu::TRAY).and_then(|tray| tray.with_inner_tray_icon(|tray| {
        let item = tray.ns_status_item()?;
        unsafe {
            let button: Thing = msg_send![&*item, button];
            if button.is_null() { return None; }
            let place: Thing = msg_send![button, window];
            if place.is_null() { return None; }
            let scale: f64 = msg_send![place, backingScaleFactor];
            Some(scale)
        }
    }).ok().flatten());
    found.filter(|scale| *scale > 0.0).unwrap_or(1.0)
}
