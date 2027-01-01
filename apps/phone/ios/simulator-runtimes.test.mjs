import assert from "node:assert/strict";
import test from "node:test";
import { portraitRuntimes } from "./simulator-runtimes.mjs";

test("choose compatible iOS runtimes, newest first", () => {
  const phone = { name: "iPhone 17", isAvailable: true };
  assert.deepEqual(portraitRuntimes({
    "runtime.iOS-27-0": [phone],
    "runtime.iOS-27-1": [{ name: "iPhone Duo", isAvailable: true }],
    "runtime.iOS-27-2": [{ name: "iPad", isAvailable: true }, phone],
    "runtime.iOS-27-3": [{ ...phone, isAvailable: false }],
    "runtime.tvOS-27-4": [phone],
    "runtime.iOS-27-5": [],
  }), ["runtime.iOS-27-2", "runtime.iOS-27-0"]);
});
