// What the panel says, without the page around it. test/words.test.mjs holds it to this.

const first = (name) => (/^[\p{L}\p{M}.'’-]+/u.exec(name)?.[0].length > 1 ? name.split(" ")[0] : name);

/** One line that answers "does anybody wait?". */
export function heading({ signedIn, waiting }) {
  if (signedIn === false) return "Sign in to see who waits";
  // Not read yet, or no internet: no word about who waits.
  if (!signedIn || typeof waiting !== "number") return "Sales XRay";
  if (!waiting) return "Nobody waits";
  return waiting === 1 ? "1 chat waits" : `${waiting} chats wait`;
}

/** The one green button: the next follow-up, else the chat that waits longest, else the app. */
export function start({ signedIn, chats, next }) {
  if (signedIn === false) return { words: "Sign in", open: "/" };
  if (next) return { words: `Start with ${first(next.name)}`, open: next.open };
  if (chats.length) return { words: `Answer ${first(chats[0].name)}`, open: chats[0].open };
  return { words: "Open Sales XRay", open: "/" };
}

export const more = ({ waiting, chats }) => Math.max(0, (waiting ?? 0) - chats.length);

export function initials(name) {
  const parts = name.split(/\s+/).filter((part) => /^\p{L}/u.test(part));
  if (!parts.length) return "";
  const letter = (part) => [...part][0].toLocaleUpperCase();
  return parts.length === 1 ? letter(parts[0]) : letter(parts[0]) + letter(parts.at(-1));
}

/** The same colour for the same name as in the app (chats/channel-mark.tsx). */
export function tone(name) {
  let sum = 0;
  for (const letter of name) sum = (sum * 31 + letter.charCodeAt(0)) >>> 0;
  return ["emerald", "sky", "orange", "violet", "rose"][sum % 5];
}
