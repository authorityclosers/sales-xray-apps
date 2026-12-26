//! What the page may tell the app: the number, who waits, the next follow-up and a notice. Every word is checked and cut
//! here, so a broken or bad page can at worst show the wrong short text in its own app.
use crate::links::place;
use serde::{Deserialize, Serialize};
use std::collections::VecDeque;
use std::time::{Duration, Instant};
use url::Url;

const SHOWN: usize = 4;
const MOST: u32 = 9999;
const NOTICES_A_MINUTE: usize = 6;

#[derive(Debug, Clone, Default, PartialEq, Serialize, Deserialize)]
#[serde(default, rename_all = "camelCase", deny_unknown_fields)]
pub struct State {
    /// Whether somebody is signed in; without it everything else is dropped. `None`: no page has said it yet (the start, no internet).
    pub signed_in: Option<bool>,
    /// Chats that wait for this person: the number on the icon. `None`: not read yet, which is not the same as nobody.
    pub waiting: Option<u32>,
    pub chats: Vec<Chat>,
    pub next: Option<Next>,
    /// Light or dark, as the person has the app; the title bar takes the same.
    pub dark: Option<bool>,
}
#[derive(Debug, Clone, Default, PartialEq, Serialize, Deserialize)]
#[serde(default, deny_unknown_fields)]
pub struct Chat { pub name: String, pub said: String, /** "4 min", as the page says it. */ pub since: String, pub open: String }
#[derive(Debug, Clone, Default, PartialEq, Serialize, Deserialize)]
#[serde(default, deny_unknown_fields)]
pub struct Next { pub name: String, pub what: String, pub due: String, pub late: bool, pub open: String }
#[derive(Debug, Clone, Default, PartialEq, Deserialize)]
#[serde(default, deny_unknown_fields)]
pub struct Notice { pub key: String, pub title: String, pub body: String, pub open: String }

/// One line of plain words: no control or direction signs, no line breaks, never longer than `most` letters.
pub fn words(raw: &str, most: usize) -> String {
    let clean: String = raw.chars().map(|c| if c.is_whitespace() { ' ' } else { c }).filter(|c| !c.is_control() && !matches!(c, '\u{200e}' | '\u{200f}' | '\u{202a}'..='\u{202e}' | '\u{2066}'..='\u{2069}' | '\u{feff}')).collect();
    let line = clean.split(' ').filter(|word| !word.is_empty()).collect::<Vec<_>>().join(" ");
    if line.chars().count() <= most { return line; }
    let mut cut: String = line.chars().take(most - 1).collect();
    if let Some(space) = cut.rfind(' ').filter(|at| *at > most / 2) { cut.truncate(space); }
    format!("{}…", cut.trim_end())
}

impl State {
    pub fn is_signed_in(&self) -> bool { self.signed_in == Some(true) }
    pub fn checked(self, site: &Url) -> State {
        if !self.is_signed_in() { return State { signed_in: Some(false), dark: self.dark, ..State::default() }; }
        let chats: Vec<Chat> = self.chats.into_iter().filter_map(|chat| {
            let (name, open) = (words(&chat.name, 40), place(&chat.open, site)?);
            (!name.is_empty()).then(|| Chat { name, said: words(&chat.said, 90), since: words(&chat.since, 12), open })
        }).take(SHOWN).collect();
        let next = self.next.and_then(|next| {
            let (name, open) = (words(&next.name, 40), place(&next.open, site)?);
            (!name.is_empty()).then(|| Next { name, what: words(&next.what, 60), due: words(&next.due, 24), late: next.late, open })
        });
        State { signed_in: Some(true), waiting: self.waiting.map(|waiting| waiting.clamp(chats.len() as u32, MOST)), chats, next, dark: self.dark }
    }
}
impl Notice {
    pub fn checked(self, site: &Url) -> Option<Notice> {
        let title = words(&self.title, 60);
        let open = place(&self.open, site)?;
        (!title.is_empty() && !self.key.is_empty() && self.key.len() <= 120).then(|| Notice { key: self.key, title, body: words(&self.body, 160), open })
    }
}

/// The number as the icon shows it. A Mac draws it itself; on Windows there is room for one letter more than "9".
pub fn badge(waiting: u32) -> Option<String> { match waiting { 0 => None, 1..=9 => Some(waiting.to_string()), _ => Some("9+".into()) } }

/// The same thing is told once, and never more than a few a minute.
#[derive(Default)]
pub struct Told { keys: VecDeque<String>, times: VecDeque<Instant> }
impl Told {
    pub fn may(&mut self, key: &str, now: Instant) -> bool {
        while self.times.front().is_some_and(|at| now.duration_since(*at) >= Duration::from_secs(60)) { self.times.pop_front(); }
        if self.keys.iter().any(|known| known == key) || self.times.len() >= NOTICES_A_MINUTE { return false; }
        self.keys.push_back(key.to_string());
        if self.keys.len() > 200 { self.keys.pop_front(); }
        self.times.push_back(now);
        true
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    fn site() -> Url { crate::site() }
    fn chat(name: &str, open: &str) -> Chat { Chat { name: name.into(), said: "Is the flat free?".into(), since: "4 min".into(), open: open.into() } }
    #[test]
    fn signed_out_shows_nothing_of_the_person_before() {
        let state = State { signed_in: Some(false), waiting: Some(3), chats: vec![chat("Asha", "/chats")], next: None, dark: None };
        assert_eq!(state.checked(&site()), State { signed_in: Some(false), ..State::default() });
    }
    #[test]
    fn only_whole_rows_with_a_place_on_the_site_are_shown() {
        let state = State { signed_in: Some(true), waiting: Some(1), chats: vec![chat("", "/chats"), chat("Asha", "https://example.com"), chat("Ravi", "/chats#chat=whatsapp:1"), chat("Meera", "/chats")], next: Some(Next { name: "Sunil".into(), open: "javascript:1".into(), ..Next::default() }), dark: None }.checked(&site());
        assert_eq!(state.chats.iter().map(|c| c.name.as_str()).collect::<Vec<_>>(), ["Ravi", "Meera"]);
        assert_eq!(state.waiting, Some(2), "never fewer than the rows on show");
        assert_eq!(state.next, None);
    }
    #[test]
    fn four_rows_at_most_and_the_number_stays_true() {
        let state = State { signed_in: Some(true), waiting: Some(12), chats: (0..9).map(|n| chat(&format!("Lead {n}"), "/chats")).collect(), next: None, dark: None }.checked(&site());
        assert_eq!((state.chats.len(), state.waiting), (4, Some(12)));
    }
    #[test]
    fn not_read_yet_is_not_nobody() {
        assert_eq!((State::default().signed_in, State::default().waiting), (None, None));
        let state = serde_json::from_str::<State>(r#"{"signedIn":true,"waiting":null,"chats":[],"next":null,"dark":true}"#).unwrap().checked(&site());
        assert_eq!((state.signed_in, state.waiting), (Some(true), None));
        assert_eq!(serde_json::to_value(State::default()).unwrap()["signedIn"], serde_json::Value::Null);
    }
    #[test]
    fn words_are_one_clean_line_cut_at_a_word() {
        assert_eq!(words("  Hi\n\tthere\u{202e} \u{0007}you ", 40), "Hi there you");
        assert_eq!(words("Can you send the final price today", 20), "Can you send the…");
        assert_eq!(words("नमस्ते", 10), "नमस्ते");
        assert_eq!(words(&"a".repeat(50), 10).chars().count(), 10);
    }
    #[test]
    fn a_strange_message_is_refused_whole() {
        assert!(serde_json::from_str::<State>(r#"{"signedIn":true,"waiting":2,"run":"x"}"#).is_err());
        assert!(serde_json::from_str::<State>(r#"{"signedIn":true,"waiting":-2}"#).is_err());
        assert!(serde_json::from_str::<Notice>(r#"{"key":"a","title":"Asha","body":"Hi","open":"/chats","sound":"x"}"#).is_err());
        let good: State = serde_json::from_str(r#"{"signedIn":true,"waiting":2,"next":{"name":"Sunil","what":"Send the price","due":"11:00 am","late":false,"open":"/leads#lead=1"}}"#).unwrap();
        assert_eq!(good.checked(&site()).next.unwrap().name, "Sunil");
    }
    #[test]
    fn a_notice_needs_a_name_a_key_and_a_place() {
        let notice = |key: &str, title: &str, open: &str| Notice { key: key.into(), title: title.into(), body: String::new(), open: open.into() }.checked(&site());
        assert!(notice("a", "Asha", "/chats#chat=whatsapp:1").is_some());
        assert!(notice("", "Asha", "/chats").is_none() && notice("a", " ", "/chats").is_none() && notice("a", "Asha", "//example.com").is_none());
    }
    #[test]
    fn the_same_thing_is_told_once_and_a_flood_is_not() {
        let (mut told, now) = (Told::default(), Instant::now());
        assert!(told.may("a", now) && !told.may("a", now));
        for n in 0..5 { assert!(told.may(&n.to_string(), now)); }
        assert!(!told.may("more", now));
        assert!(told.may("more", now + Duration::from_secs(61)));
        assert!(!told.may("a", now + Duration::from_secs(200)));
    }
    #[test]
    fn the_number_on_the_icon() {
        assert_eq!((badge(0), badge(7), badge(10)), (None, Some("7".into()), Some("9+".into())));
    }
}
