// Drive the installed pages through visible controls. No replacement screens.
(async () => {
  const pause = ms => new Promise(resolve => setTimeout(resolve, ms));
  const find = selector => document.querySelector(selector);
  const feature = key => find('[data-sx-feature="' + key + '"]');
  const ready = async test => {
    for (let i = 0; i < 400; ++i) {
      if (test()) return;
      await pause(150);
    }
    throw new Error("timeout");
  };
  const click = async key => {
    await ready(() => feature(key)?.getClientRects().length && !feature(key).disabled);
    feature(key).click();
  };
  let step = window.second ? "11-signed-out" : sessionStorage.getItem("step") || "01-sign-in";
  const shot = async (name, test) => {
    step = name;
    await ready(test);
    await document.fonts.ready;
    await pause(950);
    if (document.querySelector('nav[aria-label="Main"] a[href*="coaching"], nav[aria-label="Main"] a[href*="report"]') ||
        /time away from the app|call history|saved to leads automatically|ask dipak/i.test(document.body.innerText))
      throw new Error("unexpected feature");
    if (!test() || window.clarity || window.gtag || window.fbq) throw new Error("state");
    const result = await fetch("/__snap/" + name);
    if (!result.ok) throw new Error("capture");
  };
  const go = (next, url) => {
    sessionStorage.setItem("step", next);
    location.assign(url);
  };
  const onLead = () => find('[aria-label="Call Amber Kite"]')?.getClientRects().length;
  const home = () => document.querySelectorAll('article time:not([datetime^="PT"])').length === 2 &&
    document.body.innerText.includes("Example Company");
  try {
    await ready(() => document.body && window.SXPhone?.callLogHealth().state === "unsupported");
    if (window.restarted) {
      await shot("14-relaunched", () => find("#company-login") && !find("[data-after-call]"));
      await fetch("/__done");
      return;
    }
    if (window.updating) {
      step = "update";
      await ready(home);
      if (localStorage.getItem("fixture-workspace") !== "fixture" || find("#company-login"))
        throw new Error("session");
      await shot("15-updated", home);
      await fetch("/__done");
      return;
    }
    if (step === "11-signed-out" && sessionStorage.getItem("picture-session") !== "second") {
      await shot(step, () => find("#company-login") && !localStorage.getItem("sx.last-access"));
      find("#company-login").value = "second";
      find("#company-password").value = crypto.randomUUID();
      await click("company_sign_in");
    }
    if (step === "11-signed-out") {
      await shot("12-second-person", () => document.body.innerText.includes("Second Example") &&
        !document.body.innerText.includes("Amber Kite") && !find("[data-after-call]"));
      await fetch("/__done");
      return;
    }
    if (step === "01-sign-in") {
      await shot(step, () => find("#company-login") && find('[data-provider="google"]') &&
        find('[data-provider="apple"]') && matchMedia("(prefers-color-scheme: dark)").matches === window.expectDark);
      for (const dimension of ["width", "height"]) {
        const size = provider => find('[data-provider="' + provider + '"]').getBoundingClientRect()[dimension];
        if (size("apple") !== size("google") || !size("apple")) throw new Error("provider");
      }
      find("#company-login").value = "seller";
      find("#company-password").value = crypto.randomUUID();
      await click("company_sign_in");
      await shot("02-company-login", () => find("#own-password"));
      find("#own-password").value = crypto.randomUUID();
      sessionStorage.setItem("step", "03-calls");
      await click("company_sign_in");
      step = "03-calls";
    }
    if (step === "03-calls") {
      await shot(step, home);
      return go("04-leads", "/leads/");
    }
    if (step === "04-leads") {
      await shot(step, () => document.querySelectorAll("[data-lead-row]").length === 6);
      find("[data-lead-row]").click();
      await shot("05-lead", onLead);
      find('[aria-label="Call Amber Kite"]').click();
      // Simulator has no cellular Phone app. Capture the actual unavailable
      // alert, cancel it, then exercise manual entry without inventing a call.
      await ready(() => window.phoneUnavailable === true);
      await shot("06-phone-unavailable", () => onLead() && !writes.length);
      await window.webkit.messageHandlers.SXTools.postMessage({ method: "recordStop" });
      await pause(600);
      await click("lead_log_call");
      await shot("07-outcome", () => feature("wrap_up_talked") && !writes.length);
      await click("wrap_up_talked");
      await click("wrap_up_next_call-back");
      await shot("08-next-step", () => feature("wrap_up_next_call-back")?.getAttribute("aria-pressed") === "true" && !writes.length);
      const save = () => [...document.querySelectorAll("[data-after-call] button")].find(b => b.innerText.trim() === "Save");
      await ready(() => save() && !save().disabled);
      save().click();
      await ready(() => writes.length === 1 && writes[0].path.endsWith("/dispose") &&
        writes[0].body.connected && Date.parse(writes[0].body.follow_up_at) > Date.now());
      await click("wrap_up_back");
      await shot("09-saved-lead", () => onLead() && !feature("wrap_up_back") && /follow.up/i.test(document.body.innerText));
      return go("09b-follow-ups", "/leads/?view=follow_ups");
    }
    if (step === "09b-follow-ups") {
      await shot(step, () => find("main h1")?.innerText === "Follow-ups" && document.body.innerText.includes("Amber Kite"));
      return go("10-settings", "/settings/");
    }
    if (step === "10-settings") {
      await shot(step, () => find("#sx-call-question input:enabled") && document.body.innerText.includes("Delete account"));
      const follow = find('nav[aria-label="Main"] a[href*="follow_ups"]');
      if (!follow || document.querySelectorAll('nav[aria-label="Main"] a').length !== 4)
        throw new Error("tabs");
      const signOut = [...document.querySelectorAll("button")].find(b => b.innerText.trim() === "Sign out");
      signOut.click();
    }
  } catch {
    await fetch("/__fail/" + step);
  }
})();
