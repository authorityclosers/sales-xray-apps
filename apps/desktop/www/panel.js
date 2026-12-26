import { heading, initials, more, start, tone } from "./words.js";

const say = (word, args) => window.__TAURI_INTERNALS__?.invoke(word, args);
const at = (id) => document.getElementById(id);
const make = (tag, props = {}, ...inside) => {
  const element = Object.assign(document.createElement(tag), props);
  element.append(...inside.filter((one) => one !== ""));
  return element;
};
const open = (place) => () => say("place", { open: place });

function face(name) {
  const element = make("span", { className: "face", textContent: initials(name) || "#" });
  element.dataset.tone = tone(name);
  element.ariaHidden = "true";
  return element;
}
const row = (chat) =>
  make("button", { className: "row", onclick: open(chat.open) }, face(chat.name), make("span", { className: "who" }, make("b", { textContent: chat.name }), make("span", { textContent: chat.said })), make("span", { className: "since", textContent: chat.since }));

function show({ state, mac, version, hotkey, login, update }) {
  const { next } = state;
  at("heading").textContent = heading(state);
  at("find").hidden = !state.signedIn;

  const left = more(state);
  at("rows").replaceChildren(...state.chats.map(row), left ? make("button", { className: "more", textContent: state.chats.length ? `${left} more` : "Open chats", onclick: open("/chats") }) : "");
  at("rows").hidden = !state.chats.length && !left;

  // One green button: in the follow-up's card, or alone when there is none.
  const button = at("start");
  const first = start(state);
  button.textContent = first.words;
  button.onclick = open(first.open);
  at("next").hidden = !next;
  if (next) at("next").replaceChildren(make("b", { textContent: next.name }), make("p", {}, next.what ? make("span", { textContent: next.what }) : "", next.due ? make("span", { className: next.late ? "late" : "", textContent: next.due }) : ""), button);
  else at("next").after(button);

  at("update").hidden = !update;
  at("login").hidden = login === null;
  at("login").ariaChecked = String(login === true);
  at("login-words").textContent = mac ? "Start with this Mac" : "Start with this computer";
  at("hotkey").ariaChecked = String(hotkey);
  at("keys").textContent = mac ? "⌃⌥S" : "Ctrl Alt S";
  at("version").textContent = `Version ${version}`;
  fit();
}

/** The window is as high as what stands in it, and never higher than a small screen (640: src/panel.rs). */
for (const main of document.querySelectorAll("main")) main.style.maxHeight = `${Math.min(640, screen.availHeight - 16)}px`;
let height = 0;
function fit() {
  const now = [...document.querySelectorAll("main")].find((main) => !main.hidden).offsetHeight;
  if (now !== height) say("size", { height: (height = now) });
}
function turn(settings) {
  at("waits").hidden = settings;
  at("choices").hidden = !settings;
  fit();
}

at("find").onclick = () => say("find");
at("settings").onclick = () => turn(true);
at("back").onclick = () => turn(false);
at("update").onclick = () => say("update");
for (const id of ["login", "hotkey"]) at(id).onclick = () => say(id, { on: at(id).ariaChecked !== "true" });
addEventListener("keydown", (event) => {
  if (event.key !== "Escape") return;
  if (at("choices").hidden) say("close");
  else turn(false);
});
new ResizeObserver(fit).observe(document.body);

window.panel = Object.freeze({ show });
say("panel")?.then(show);
