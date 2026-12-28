// The start page and the sign-in page: one press, one word to the app.
const say = (word) => window.__TAURI_INTERNALS__?.invoke(word);
for (const button of document.querySelectorAll("[data-say]")) button.addEventListener("click", () => say(button.dataset.say));

const offline = document.getElementById("offline");
const look = () => {
  if (offline) offline.hidden = location.hash !== "#offline";
};
addEventListener("hashchange", look);
look();
