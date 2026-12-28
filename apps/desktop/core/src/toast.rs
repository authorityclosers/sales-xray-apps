//! A notice on Windows. Its click comes back as a link to the app, the only way that works from the list of notices too.
//! The link carries a random number and no place: which chat it stands for is known here only, so a link made by somebody
//! else opens nothing.
use crate::sign_in::{verifier, SCHEME};
use std::collections::VecDeque;
use url::Url;

const MOST: usize = 50;

#[derive(Default)]
pub struct Kept(VecDeque<(String, String)>);
impl Kept {
    /// The link for a notice that opens this place, or only the window.
    pub fn keep(&mut self, place: Option<String>) -> String {
        let Some(place) = place else { return format!("{SCHEME}:/notice") };
        let number = verifier();
        let link = format!("{SCHEME}:/notice#{number}");
        self.0.push_back((number, place));
        if self.0.len() > MOST { self.0.pop_front(); }
        link
    }
    /// `None`: not the link of a notice. `Some(None)`: of one that is not known (any more).
    pub fn opened(&self, link: &str) -> Option<Option<String>> {
        let url = Url::parse(link).ok().filter(|url| url.scheme() == SCHEME && url.path() == "/notice")?;
        Some(url.fragment().and_then(|number| self.0.iter().find(|(known, _)| known == number)).map(|(_, place)| place.clone()))
    }
}

fn plain(raw: &str) -> String { raw.replace('&', "&amp;").replace('<', "&lt;").replace('>', "&gt;").replace('"', "&quot;").replace('\'', "&apos;") }
/// The notice as Windows wants it written.
pub fn write(title: &str, body: &str, link: &str) -> String {
    format!("<toast activationType=\"protocol\" launch=\"{}\"><visual><binding template=\"ToastGeneric\"><text>{}</text><text>{}</text></binding></visual></toast>", plain(link), plain(title), plain(body))
}

#[cfg(test)]
mod tests {
    use super::*;
    #[test]
    fn a_notice_opens_its_own_place_and_a_made_up_link_none() {
        let mut kept = Kept::default();
        let (one, two) = (kept.keep(Some("/chats#chat=whatsapp:1".into())), kept.keep(Some("/chats#chat=whatsapp:2".into())));
        assert_eq!(kept.opened(&one), Some(Some("/chats#chat=whatsapp:1".into())));
        assert_eq!(kept.opened(&two), Some(Some("/chats#chat=whatsapp:2".into())));
        assert!(!one.contains("chats"));
        for link in ["/notice", "/notice#x", "/notice#/chats"] { assert_eq!(kept.opened(&format!("{SCHEME}:{link}")), Some(None), "{link}"); }
        for link in [format!("{SCHEME}:/auth/return#code=x"), "https://example.com/notice".into(), "no link".into()] { assert_eq!(kept.opened(&link), None, "{link}"); }
    }
    #[test]
    fn a_notice_without_a_place_opens_the_window() {
        let mut kept = Kept::default();
        let link = kept.keep(None);
        assert_eq!(kept.opened(&link), Some(None));
    }
    #[test]
    fn old_notices_are_forgotten() {
        let mut kept = Kept::default();
        let first = kept.keep(Some("/chats".into()));
        for _ in 0..MOST { kept.keep(Some("/leads".into())); }
        assert_eq!(kept.opened(&first), Some(None));
    }
    #[test]
    fn words_stay_words() {
        let text = write("Asha & <b>", "\"Hi\" it's me", "a:/notice#1");
        assert!(text.contains("<text>Asha &amp; &lt;b&gt;</text><text>&quot;Hi&quot; it&apos;s me</text>"));
        assert!(text.starts_with("<toast activationType=\"protocol\" launch=\"a:/notice#1\">"));
    }
}
