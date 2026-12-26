//! Where a link goes: stays in the window, opens in the browser, the phone app or WhatsApp, or goes nowhere.
use url::Url;

/// What the site's own pages may show in a frame (the site's content policy names the same four). On a Mac the window
/// is also asked about frames, so they have to be known here; as a whole page they never open in the window.
const FRAMES: [&str; 3] = ["challenges.cloudflare.com", "docs.google.com", "content.googleapis.com"];
/// The two more that a payment runs in. A payment shows the bank's page in a window of its own.
const PAYS: [&str; 2] = ["https://api.razorpay.com", "https://checkout.razorpay.com"];
/// What a payment's frame calls its second window (src-tauri/payment.js), so that it is known when it comes.
pub const PAYMENT: &str = "about:blank#payment";
/// The only places the page may open for a sign-in of its own (connecting ads, forms, WhatsApp, Instagram).
const CONNECTS: [&str; 5] = ["accounts.google.com", "www.facebook.com", "web.facebook.com", "m.facebook.com", "facebook.com"];
const LONGEST: usize = 8192;

#[derive(Debug, Clone, PartialEq, Eq)]
pub enum Goes {
    /// One of the app's own pages or the site itself.
    Here,
    /// Allowed as a part of a page, never as the page.
    Frame,
    /// The second window of a payment: the bank's own page, tied to the payment that opened it.
    Payment,
    /// Google, Facebook or Apple refuse to sign in inside an app: the person's own browser does it.
    SignIn,
    Browser(String),
    Mail(String),
    Phone(String),
    /// WhatsApp on this computer, or the same chat in the browser where it isn't installed.
    WhatsApp { app: String, web: String },
    Nowhere,
}

pub fn same_site(url: &Url, site: &Url) -> bool { url.origin() == site.origin() }

/// The app's own bundled pages: tauri://localhost on a Mac, http://tauri.localhost on Windows.
pub fn own_page(url: &Url) -> bool {
    // With a port it is some other program on this computer.
    url.port().is_none() && ((url.scheme() == "tauri" && url.host_str() == Some("localhost")) || (matches!(url.scheme(), "http" | "https") && url.host_str() == Some("tauri.localhost")))
}

/// `new_window`: the page asked for a window of its own.
pub fn goes(url: &Url, site: &Url, new_window: bool) -> Goes {
    if url.as_str().len() > LONGEST { return Goes::Nowhere; }
    if own_page(url) { return if new_window { Goes::Nowhere } else { Goes::Here }; }
    match url.scheme() {
        // The empty start of a frame. A new empty window has nothing to show; the site then signs in on its own page.
        "about" if new_window => if url.as_str() == PAYMENT { Goes::Payment } else { Goes::Nowhere },
        "about" => Goes::Here,
        "blob" => if same_site(url, site) { Goes::Here } else { Goes::Nowhere },
        "tel" => phone(url),
        "mailto" => Goes::Mail(url.to_string()),
        "whatsapp" => whatsapp(url),
        "https" | "http" => web(url, site, new_window),
        // file:, javascript:, data:, smb: and every program's own scheme.
        _ => Goes::Nowhere,
    }
}

fn web(url: &Url, site: &Url, new_window: bool) -> Goes {
    if same_site(url, site) { return if starts_sign_in(url) { Goes::SignIn } else { Goes::Here }; }
    // "https://bank.example@other.example" shows one name and opens another.
    if !url.username().is_empty() || url.password().is_some() { return Goes::Nowhere; }
    if pays(url, site) { return if new_window { Goes::Payment } else { Goes::Frame }; }
    match url.host_str() {
        Some("wa.me" | "api.whatsapp.com" | "web.whatsapp.com") => whatsapp(url),
        Some(host) if url.scheme() == "https" && FRAMES.contains(&host) => Goes::Frame,
        Some(_) => Goes::Browser(url.to_string()),
        None => Goes::Nowhere,
    }
}

/// These two show the pages of others inside themselves (a bank's, a Google sign-in), under addresses nobody can list.
/// On a Mac a frame can't be told from the page, so while one of them is on screen a strange address may be theirs; the
/// window looks again once the page has changed.
pub fn holds_others(url: &Url, site: &Url) -> bool { pays(url, site) || matches!(url.host_str(), Some("docs.google.com" | "content.googleapis.com")) }

/// Where a payment's frame comes from. The made-up site of check/ has a made-up payment beside it.
pub fn payment_sites(site: &Url) -> Vec<String> {
    let made_up = (site.host_str() == Some("localhost")).then(|| "http://localhost:4174".to_string());
    PAYS.iter().map(|one| one.to_string()).chain(made_up).collect()
}
pub fn pays(url: &Url, site: &Url) -> bool { payment_sites(site).contains(&url.origin().ascii_serialization()) }

/// "/v1/auth/google/start": the site's own start of a sign-in, before the app's challenge is on it.
fn starts_sign_in(url: &Url) -> bool {
    matches!(url.path(), "/v1/auth/google/start" | "/v1/auth/facebook/start" | "/v1/auth/apple/start" | "/v1/auth/pulse/start") && !url.query_pairs().any(|(key, _)| key == "app_challenge")
}

/// An address the page may hand to the browser to connect an account: Google's or Facebook's sign-in, nothing else.
pub fn connects(raw: &str) -> Option<String> {
    let url = Url::parse(raw).ok().filter(|_| raw.len() <= LONGEST)?;
    let good = url.scheme() == "https" && url.port().is_none() && url.username().is_empty() && url.password().is_none() && url.host_str().is_some_and(|host| CONNECTS.contains(&host));
    good.then(|| url.to_string())
}

fn number(raw: &str) -> String { raw.chars().filter(char::is_ascii_digit).collect() }

fn phone(url: &Url) -> Goes {
    let raw = url.path().replace("%20", "").replace("%2B", "+");
    let digits = number(&raw);
    // A number, not a code: "*21*…#" would change how a phone behaves.
    if !(3..=15).contains(&digits.len()) || raw.contains(['*', '#', '%']) || url.fragment().is_some() { return Goes::Nowhere; }
    Goes::Phone(format!("tel:{}{digits}", if raw.trim_start().starts_with('+') { "+" } else { "" }))
}

/// wa.me/91…?text=…, api.whatsapp.com/send?phone=…&text=…, whatsapp://send?…: a chat with a number, a text, or both.
fn whatsapp(url: &Url) -> Goes {
    let value = |name: &str| url.query_pairs().find(|(key, _)| key == name).map(|(_, value)| value.into_owned());
    let named = if url.host_str() == Some("wa.me") { url.path_segments().and_then(|mut parts| parts.next().map(str::to_string)) } else { value("phone") };
    let digits = number(&named.clone().unwrap_or_default());
    let text = value("text").filter(|text| !text.is_empty());
    if digits.is_empty() && text.is_none() {
        // wa.me/message/…, a group or a catalogue: WhatsApp's own page knows what to do with it.
        return if matches!(url.scheme(), "https") { Goes::Browser(url.to_string()) } else { Goes::Nowhere };
    }
    if !digits.is_empty() && !(6..=15).contains(&digits.len()) { return Goes::Nowhere; }
    let mut app = Url::parse("whatsapp://send").expect("fixed");
    let mut web = Url::parse(&format!("https://wa.me/{digits}")).expect("digits only");
    if !digits.is_empty() { app.query_pairs_mut().append_pair("phone", &digits); }
    if let Some(text) = &text {
        app.query_pairs_mut().append_pair("text", text);
        web.query_pairs_mut().append_pair("text", text);
    }
    // WhatsApp shows a plus sign as it stands, so a space has to travel as %20.
    Goes::WhatsApp { app: app.as_str().replace('+', "%20"), web: web.as_str().replace('+', "%20") }
}

/// The name of a downloaded file: without what Windows or a Mac can't keep, never hidden, never a path.
pub fn file_name(raw: &str) -> String {
    let name: String = raw.chars().filter(|c| !c.is_control() && !matches!(c, '/' | '\\' | ':' | '*' | '?' | '"' | '<' | '>' | '|')).collect();
    let name = name.trim_matches(|c: char| c == '.' || c.is_whitespace());
    let (stem, end) = match name.rsplit_once('.') { Some((stem, end)) if end.chars().count() <= 10 => (stem, format!(".{end}")), _ => (name, String::new()) };
    let stem: String = stem.chars().take(100).collect();
    if stem.is_empty() { "Sales XRay file".into() } else { format!("{stem}{end}") }
}

/// A place on the site, as the page or a notice names it: "/chats#chat=whatsapp:…". Never another address, never the API.
pub fn place(raw: &str, site: &Url) -> Option<String> {
    if raw.len() > 600 || !raw.starts_with('/') || raw.starts_with("//") || raw.chars().any(|c| c.is_control() || matches!(c, '\\' | '<' | '>' | '"' | '\'' | '`')) { return None; }
    let url = site.join(raw).ok().filter(|url| same_site(url, site) && !url.path().starts_with("/v1/"))?;
    let mut place = url.path().to_string();
    if let Some(query) = url.query() { place.push('?'); place.push_str(query); }
    if let Some(hash) = url.fragment() { place.push('#'); place.push_str(hash); }
    (!place.starts_with("//")).then_some(place)
}

#[cfg(test)]
mod tests {
    use super::*;
    fn site() -> Url { crate::site() }
    fn go(raw: &str) -> Goes { goes(&Url::parse(raw).unwrap(), &site(), false) }
    fn new(raw: &str) -> Goes { goes(&Url::parse(raw).unwrap(), &site(), true) }

    #[test]
    fn the_site_and_the_apps_own_pages_stay() {
        for raw in ["https://app.salesxray.in/", "https://app.salesxray.in/chats#chat=whatsapp:1", "tauri://localhost/start.html", "http://tauri.localhost/start.html", "about:blank", "about:srcdoc", "blob:https://app.salesxray.in/1b2c"] { assert_eq!(go(raw), Goes::Here, "{raw}"); }
        assert_eq!(new("https://app.salesxray.in/reports"), Goes::Here);
    }
    #[test]
    fn a_name_that_only_looks_like_the_site_does_not_stay() {
        for raw in ["https://app.salesxray.in.example.com/", "https://salesxray.in/", "http://app.salesxray.in/", "https://app.salesxray.in:8443/", "https://xapp.salesxray.in/"] { assert_eq!(go(raw), Goes::Browser(raw.to_string()), "{raw}"); }
        assert_eq!(go("https://app.salesxray.in@example.com/"), Goes::Nowhere);
        assert_eq!(go("tauri://example.com/start.html"), Goes::Nowhere);
        assert_eq!(go("blob:https://example.com/1b2c"), Goes::Nowhere);
    }
    #[test]
    fn nothing_opens_a_file_or_another_program() {
        for raw in ["file:///etc/hosts", "javascript:alert(1)", "data:text/html,hi", "smb://server/share", "ms-settings:privacy", "x-apple.systempreferences:com.apple.preference.security", "vscode://file/x", "com.authorityclosers.salesxray:/auth/return#code=x"] {
            assert_eq!(go(raw), Goes::Nowhere, "{raw}");
            assert_eq!(new(raw), Goes::Nowhere, "{raw}");
        }
    }
    #[test]
    fn a_new_empty_window_is_not_made() {
        for raw in ["about:blank", "about:blank#", "about:blank#payments", "about:srcdoc"] { assert_eq!(new(raw), Goes::Nowhere, "{raw}"); }
        assert_eq!(new("tauri://localhost/panel.html"), Goes::Nowhere);
    }
    #[test]
    fn sign_in_goes_to_the_browser_once() {
        for who in ["google", "facebook", "apple", "pulse"] { assert_eq!(go(&format!("https://app.salesxray.in/v1/auth/{who}/start?action=authenticate")), Goes::SignIn); }
        assert_eq!(go("https://app.salesxray.in/v1/auth/google/start?app_challenge=abc"), Goes::Here);
        assert_eq!(go("https://example.com/v1/auth/google/start"), Goes::Browser("https://example.com/v1/auth/google/start".into()));
    }
    #[test]
    fn known_frames_are_frames_and_no_more() {
        assert_eq!(go("https://api.razorpay.com/v1/checkout/public"), Goes::Frame);
        assert_eq!(go("http://api.razorpay.com/"), Goes::Browser("http://api.razorpay.com/".into()));
        assert_eq!(go("https://razorpay.com/"), Goes::Browser("https://razorpay.com/".into()));
    }
    #[test]
    fn only_a_payment_and_a_file_picker_hold_others() {
        let holds = |raw: &str| holds_others(&Url::parse(raw).unwrap(), &site());
        assert!(holds("https://api.razorpay.com/v1/checkout") && holds("https://docs.google.com/picker"));
        for raw in ["https://challenges.cloudflare.com/x", "https://example.com/", "http://localhost:4174/pay"] { assert!(!holds(raw), "{raw}"); }
    }
    #[test]
    fn a_payment_gets_its_second_window_and_nobody_else_does() {
        assert_eq!(new(PAYMENT), Goes::Payment);
        assert_eq!(new("https://api.razorpay.com/v1/payments/create/checkout"), Goes::Payment);
        assert_eq!(new("https://docs.google.com/document/d/1"), Goes::Frame);
        for raw in ["https://razorpay.com/", "https://api.razorpay.com.example.com/", "http://api.razorpay.com/", "https://api.razorpay.com:8443/"] { assert_eq!(new(raw), Goes::Browser(raw.to_string()), "{raw}"); }
        // The made-up payment belongs to the made-up site only.
        let tried = Url::parse("http://localhost:4173/").unwrap();
        let made_up = Url::parse("http://localhost:4174/pay").unwrap();
        assert_eq!((goes(&made_up, &tried, false), goes(&made_up, &tried, true)), (Goes::Frame, Goes::Payment));
        assert_eq!(goes(&made_up, &site(), true), Goes::Browser(made_up.to_string()));
        assert_eq!(payment_sites(&site()).len(), 2);
    }
    #[test]
    fn another_program_on_this_computer_is_not_the_app() {
        for raw in ["http://tauri.localhost:8080/", "https://tauri.localhost:8443/"] { assert_eq!(go(raw), Goes::Browser(raw.to_string()), "{raw}"); }
        assert!(!own_page(&Url::parse("tauri://localhost:1/x").unwrap()));
    }
    #[test]
    fn phone_links_are_numbers_only() {
        assert_eq!(go("tel:+919800000000"), Goes::Phone("tel:+919800000000".into()));
        assert_eq!(go("tel:098-000%2000000"), Goes::Phone("tel:09800000000".into()));
        for raw in ["tel:*21*9800000000#", "tel:%2A21%2A9800000000%23", "tel:", "tel:12", "tel:12345678901234567"] { assert_eq!(go(raw), Goes::Nowhere, "{raw}"); }
    }
    #[test]
    fn whatsapp_links_open_whatsapp() {
        let both = Goes::WhatsApp { app: "whatsapp://send?phone=919800000000&text=Namaste%20Asha%20%26%20team".into(), web: "https://wa.me/919800000000?text=Namaste%20Asha%20%26%20team".into() };
        assert_eq!(go("https://wa.me/919800000000?text=Namaste%20Asha%20%26%20team"), both);
        assert_eq!(new("https://api.whatsapp.com/send?phone=%2B919800000000&text=Namaste+Asha+%26+team"), both);
        assert_eq!(go("https://wa.me/?text=Hi"), Goes::WhatsApp { app: "whatsapp://send?text=Hi".into(), web: "https://wa.me/?text=Hi".into() });
        assert_eq!(go("https://wa.me/message/ABC"), Goes::Browser("https://wa.me/message/ABC".into()));
        assert_eq!(go("whatsapp://settings"), Goes::Nowhere);
        assert_eq!(go("https://wa.me/12"), Goes::Nowhere);
    }
    #[test]
    fn a_text_with_a_plus_sign_keeps_it() {
        let Goes::WhatsApp { app, .. } = go("https://wa.me/919800000000?text=5%2B2") else { panic!() };
        assert_eq!(app, "whatsapp://send?phone=919800000000&text=5%2B2");
    }
    #[test]
    fn only_googles_and_facebooks_sign_in_may_be_opened_for_the_page() {
        assert!(connects("https://accounts.google.com/o/oauth2/v2/auth?client_id=1").is_some());
        assert!(connects("https://www.facebook.com/v23.0/dialog/oauth?x=1").is_some());
        for raw in ["http://accounts.google.com/", "https://accounts.google.com.example.com/", "https://accounts.google.com:444/", "https://a@accounts.google.com/", "https://example.com/", "file:///x", ""] { assert!(connects(raw).is_none(), "{raw}"); }
    }
    #[test]
    fn a_file_keeps_its_name_and_no_path() {
        assert_eq!(file_name("Leads 26 Dec.csv"), "Leads 26 Dec.csv");
        assert_eq!(file_name("../../.ssh/config"), "sshconfig");
        assert_eq!(file_name("a:b|c?.pdf"), "abc.pdf");
        assert_eq!(file_name(".."), "Sales XRay file");
        assert_eq!(file_name(&format!("{}.pdf", "a".repeat(300))), format!("{}.pdf", "a".repeat(100)));
    }
    #[test]
    fn places_stay_on_the_site() {
        for raw in ["/", "/chats#chat=whatsapp:5b1c", "/leads?tab=tasks", "/leads#lead=5b1c"] { assert_eq!(place(raw, &site()).as_deref(), Some(raw)); }
        for raw in ["", "chats", "//example.com", "/\\example.com", "https://example.com", "/v1/me", "/x/../v1/me", "/a<b", "/a\nb", "/.//example.com"] { assert_eq!(place(raw, &site()), None, "{raw}"); }
        assert_eq!(place(&format!("/{}", "a".repeat(700)), &site()), None);
    }
}
