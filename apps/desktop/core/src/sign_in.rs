//! Sign-in and Connect through the person's own browser, and the way back.
//!
//! The app keeps a random word and sends only its fingerprint along. What comes back is of no use without that word, so
//! a link made by somebody else can't sign anyone in, and one that is read on the way opens nothing.
use base64::{engine::general_purpose::URL_SAFE_NO_PAD, Engine as _};
use sha2::{Digest, Sha256};
use std::time::{Duration, Instant};
use url::Url;

pub const SCHEME: &str = "com.authorityclosers.salesxray";
/// As long as the server keeps a sign-in open.
pub const OPEN_FOR: Duration = Duration::from_secs(10 * 60);
/// Where a finished Connect may land; each one is a page that knows how to finish it.
const CONNECT_PAGES: [&str; 4] = ["/leads?tab=sources", "/settings/apps", "/reports/campaigns", "/organisation?tab=leads&part=sources"];
const PROVIDERS: [(&str, &str); 4] = [("meta", "/leads?tab=sources"), ("google", "/leads?tab=sources"), ("whatsapp", "/settings/apps"), ("messaging", "/settings/apps")];

/// A sign-in that is open in the browser now.
pub struct Started { pub browser: String, pub flow: Option<String>, verifier: String, at: Instant }

#[derive(Debug, PartialEq, Eq)]
pub enum Back {
    /// Signed in: swap this one-time code for the session.
    Redeem { code: String, verifier: String },
    /// Signed in on the browser's side with another end, or not at all: this page says it.
    Open(String),
    /// Not for this app, not now, or not whole.
    Ignore,
}

pub fn verifier() -> String {
    let mut bytes = [0_u8; 48];
    getrandom::fill(&mut bytes).expect("the system gives random bytes");
    URL_SAFE_NO_PAD.encode(bytes)
}
pub fn challenge(verifier: &str) -> String { URL_SAFE_NO_PAD.encode(Sha256::digest(verifier.as_bytes())) }

/// The site's own start of a sign-in, made ready for the browser. `now` is passed in so the ten minutes can be tested.
pub fn start(url: &Url, now: Instant) -> Started {
    let verifier = verifier();
    let mut browser = url.clone();
    let kept: Vec<(String, String)> = url.query_pairs().filter(|(key, _)| key != "app_challenge").map(|(key, value)| (key.into_owned(), value.into_owned())).collect();
    browser.query_pairs_mut().clear().extend_pairs(kept.iter()).append_pair("app_challenge", &challenge(&verifier));
    let flow = kept.iter().find(|(key, _)| key == "return_path").and_then(|(_, path)| url.join(path).ok()).and_then(|path| path.query_pairs().find(|(key, _)| key == "flow").map(|(_, flow)| flow.into_owned())).filter(|flow| is_flow(flow));
    Started { browser: browser.into(), flow, verifier, at: now }
}

fn is_flow(raw: &str) -> bool { raw.len() == 36 && raw.chars().all(|c| c.is_ascii_hexdigit() || c == '-') }
fn is_word(raw: &str) -> bool { (1..=32).contains(&raw.len()) && raw.chars().all(|c| c.is_ascii_lowercase() || c == '_') }
fn is_code(raw: &str, most: usize) -> bool { (20..=most).contains(&raw.len()) && raw.chars().all(|c| c.is_ascii_alphanumeric() || matches!(c, '-' | '_' | '.' | '~' | '=')) }

/// A sign-in that didn't work out: the site's own page for it.
pub fn failed(flow: Option<&str>) -> String { result(flow, "failed") }
fn result(flow: Option<&str>, word: &str) -> String {
    match flow { Some(flow) => format!("/auth/complete?flow={flow}&auth_result={word}"), None => format!("/auth/complete?auth_result={word}") }
}

/// What a `com.authorityclosers.salesxray:` link means. `open` is taken away once it was used or is too old.
pub fn back(raw: &str, open: &mut Option<Started>, now: Instant) -> Back {
    let Ok(url) = Url::parse(raw) else { return Back::Ignore };
    if url.scheme() != SCHEME || raw.len() > 12_000 { return Back::Ignore; }
    let parts: Vec<(String, String)> = url::form_urlencoded::parse(url.fragment().unwrap_or("").as_bytes()).into_owned().collect();
    let part = |name: &str| parts.iter().find(|(key, _)| key == name).map(|(_, value)| value.as_str());
    match url.path() {
        "/auth/return" => {
            if open.as_ref().is_some_and(|started| now.duration_since(started.at) > OPEN_FOR) { *open = None; }
            let Some(started) = open.as_ref() else { return Back::Ignore };
            if let Some(code) = part("code") {
                if !is_code(code, 3800) { return Back::Ignore; }
                let verifier = started.verifier.clone();
                return Back::Redeem { code: code.into(), verifier };
            }
            // Another sign-in's end says nothing about this one.
            if let (Some(theirs), Some(ours)) = (part("flow"), started.flow.as_deref()) { if theirs != ours { return Back::Ignore; } }
            let Some(word) = part("result").filter(|word| is_word(word)) else { return Back::Ignore };
            let page = result(started.flow.as_deref(), word);
            *open = None;
            Back::Open(page)
        }
        // The page itself holds the word for a Connect and checks it; the app only brings the answer to that page.
        "/connect/return" => {
            let Some((provider, home)) = PROVIDERS.iter().find(|(name, _)| Some(*name) == part("provider")) else { return Back::Ignore };
            let page = part("path").and_then(|path| CONNECT_PAGES.iter().find(|page| **page == path)).copied().unwrap_or(*home);
            let end = match part("handoff") {
                Some(sealed) if is_code(sealed, 8192) && !sealed.contains(['.', '~', '=']) => format!("handoff={sealed}"),
                _ => format!("result={}", part("result").filter(|word| is_word(word)).unwrap_or("failed")),
            };
            Back::Open(format!("{page}#connect={provider}&{end}"))
        }
        _ => Back::Ignore,
    }
}

/// The answer to the swap: its cookies may only be the site's own, its next page only the site's end of a sign-in.
pub fn next_page(location: Option<&str>, site: &Url, flow: Option<&str>) -> String {
    location.and_then(|raw| site.join(raw).ok()).filter(|url| url.origin() == site.origin() && url.path() == "/auth/complete").map(|url| match url.query() { Some(query) => format!("/auth/complete?{query}"), None => "/auth/complete".into() }).unwrap_or_else(|| failed(flow))
}
pub fn own_cookie(name: &str) -> bool { name.starts_with("__Host-") && name.len() < 80 && name.chars().all(|c| c.is_ascii_alphanumeric() || matches!(c, '-' | '_')) }

#[cfg(test)]
mod tests {
    use super::*;
    const FLOW: &str = "5b1c0d3e-1111-4222-8333-444455556666";
    fn begin(now: Instant) -> Started {
        start(&Url::parse(&format!("https://app.salesxray.in/v1/auth/google/start?action=authenticate&return_path=%2Fauth%2Fcomplete%3Fflow%3D{FLOW}")).unwrap(), now)
    }
    #[test]
    fn the_browser_gets_the_fingerprint_and_never_the_word() {
        let started = begin(Instant::now());
        let url = Url::parse(&started.browser).unwrap();
        let sent = url.query_pairs().find(|(key, _)| key == "app_challenge").unwrap().1.into_owned();
        assert_eq!(sent, challenge(&started.verifier));
        assert_eq!(sent.len(), 43);
        assert!(!started.browser.contains(&started.verifier));
        assert!(url.query_pairs().any(|(key, value)| key == "action" && value == "authenticate"));
        assert_eq!(started.flow.as_deref(), Some(FLOW));
        assert_ne!(begin(Instant::now()).verifier, started.verifier);
    }
    #[test]
    fn a_known_word_has_its_known_fingerprint() {
        // RFC 7636, appendix B.
        assert_eq!(challenge("dBjftJeZ4CVP-mB92K27uhbUJU1p1r_wW1gFWFOEjXk"), "E9Melhoa2OwvFrEMTJguCHaoeK1t8URWbuGJSstw-cM");
    }
    #[test]
    fn a_link_nobody_asked_for_does_nothing() {
        let link = format!("{SCHEME}:/auth/return#code={}", "a".repeat(40));
        assert_eq!(back(&link, &mut None, Instant::now()), Back::Ignore);
        let now = Instant::now();
        let mut open = Some(begin(now));
        assert_eq!(back(&link, &mut open, now + OPEN_FOR + Duration::from_secs(1)), Back::Ignore);
        assert!(open.is_none(), "an old sign-in is over");
        for raw in ["https://app.salesxray.in/auth/return#code=aaaaaaaaaaaaaaaaaaaaaaaa", "com.authorityclosers.salesxray:/chats", "com.authorityclosers.salesxray:/auth/return", "com.authorityclosers.salesxray:/auth/return#code=short", "not a link"] {
            assert_eq!(back(raw, &mut Some(begin(now)), now), Back::Ignore, "{raw}");
        }
    }
    #[test]
    fn a_code_comes_back_with_the_word_kept_here() {
        let now = Instant::now();
        let mut open = Some(begin(now));
        let word = open.as_ref().unwrap().verifier.clone();
        let code = "a".repeat(40);
        assert_eq!(back(&format!("{SCHEME}:/auth/return#code={code}"), &mut open, now), Back::Redeem { code, verifier: word });
    }
    #[test]
    fn another_sign_ins_end_is_left_alone() {
        let now = Instant::now();
        let mut open = Some(begin(now));
        assert_eq!(back(&format!("{SCHEME}:/auth/return#result=no_email&flow=00000000-0000-4000-8000-000000000000"), &mut open, now), Back::Ignore);
        assert!(open.is_some());
        assert_eq!(back(&format!("{SCHEME}:/auth/return#result=no_email&flow={FLOW}"), &mut open, now), Back::Open(format!("/auth/complete?flow={FLOW}&auth_result=no_email")));
        assert!(open.is_none());
    }
    #[test]
    fn connect_lands_only_on_its_own_pages() {
        let sealed = "b".repeat(60);
        let end = |raw: String| back(&raw, &mut None, Instant::now());
        assert_eq!(end(format!("{SCHEME}:/connect/return#provider=google&path=/reports/campaigns&handoff={sealed}")), Back::Open(format!("/reports/campaigns#connect=google&handoff={sealed}")));
        assert_eq!(end(format!("{SCHEME}:/connect/return#provider=meta&path=/organisation%3Ftab%3Dleads%26part%3Dsources&handoff={sealed}")), Back::Open(format!("/organisation?tab=leads&part=sources#connect=meta&handoff={sealed}")));
        assert_eq!(end(format!("{SCHEME}:/connect/return#provider=whatsapp&path=//example.com&result=cancelled")), Back::Open("/settings/apps#connect=whatsapp&result=cancelled".into()));
        assert_eq!(end(format!("{SCHEME}:/connect/return#provider=meta&handoff=no&result=<b>")), Back::Open("/leads?tab=sources#connect=meta&result=failed".into()));
        assert_eq!(end(format!("{SCHEME}:/connect/return#provider=other&handoff={sealed}")), Back::Ignore);
    }
    #[test]
    fn after_the_swap_only_the_sites_own_page_opens() {
        let site = crate::site();
        assert_eq!(next_page(Some("https://app.salesxray.in/auth/complete?flow=1&auth_result=success"), &site, None), "/auth/complete?flow=1&auth_result=success");
        assert_eq!(next_page(Some("https://example.com/auth/complete"), &site, Some(FLOW)), failed(Some(FLOW)));
        assert_eq!(next_page(Some("/v1/me"), &site, None), failed(None));
        assert_eq!(next_page(None, &site, None), failed(None));
        assert!(own_cookie("__Host-ac_session"));
        assert!(!own_cookie("other") && !own_cookie("__Host-a b"));
    }
}
