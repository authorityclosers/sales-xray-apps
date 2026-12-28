import assert from "node:assert/strict";
import test from "node:test";
import { heading, initials, more, start, tone } from "../www/words.js";

const chat = (name) => ({ name, said: "", since: "", open: `/chats#${name}` });
const state = (more) => ({ signedIn: true, waiting: 0, chats: [], next: null, ...more });

test("the first line answers who waits", () => {
  assert.equal(heading(state({ signedIn: false })), "Sign in to see who waits");
  assert.equal(heading(state()), "Nobody waits");
  assert.equal(heading(state({ waiting: 1 })), "1 chat waits");
  assert.equal(heading(state({ waiting: 12 })), "12 chats wait");
});

test("before the app knows, it says nothing about who waits", () => {
  for (const unknown of [{ signedIn: null, waiting: null }, { waiting: null }]) {
    assert.equal(heading(state(unknown)), "Sales XRay");
    assert.equal(more(state(unknown)), 0);
    assert.deepEqual(start(state(unknown)), { words: "Open Sales XRay", open: "/" });
  }
});

test("the green button starts the follow-up first, then the chat that waits longest", () => {
  const next = { name: "Sunil Jadhav", open: "/leads#lead=1" };
  assert.deepEqual(start(state({ next, chats: [chat("Asha Rao")] })), { words: "Start with Sunil", open: "/leads#lead=1" });
  assert.deepEqual(start(state({ chats: [chat("Asha Rao"), chat("Ravi")] })), { words: "Answer Asha", open: "/chats#Asha Rao" });
  assert.deepEqual(start(state()), { words: "Open Sales XRay", open: "/" });
  assert.deepEqual(start(state({ signedIn: false })), { words: "Sign in", open: "/" });
});

test("a number or a single letter is not cut to a first name", () => {
  for (const [name, words] of [["+91 98000 00000", "Start with +91 98000 00000"], ["A Rao", "Start with A Rao"], ["श्रेया पाटील", "Start with श्रेया"]])
    assert.equal(start(state({ next: { name, open: "/" } })).words, words);
});

test("the rest of the chats is a number, never below nothing", () => {
  assert.equal(more(state({ waiting: 9, chats: [chat("A"), chat("B")] })), 7);
  assert.equal(more(state()), 0);
});

test("faces: two letters, none for a number, always the same colour", () => {
  assert.deepEqual(["Asha Rao", "Ravi", "asha  d. rao", "+91 98000 00000", "श्रेया पाटील"].map(initials), ["AR", "R", "AR", "", "शप"]);
  assert.equal(tone("Asha Rao"), tone("Asha Rao"));
});
