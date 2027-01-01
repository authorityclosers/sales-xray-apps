// The dialer build has no recording sheet. Keep the phone channel and page signals.
(function () {
  if (window !== window.top || !window.SXPhone || window.__sxPhone) return;
  const health = () => ({
    v: 1, state: "unsupported", lastCheckedAt: null, lastLoggedAt: null,
    waiting: 0, sim: "single", sims: [],
  });
  const phone = window.SXPhone;
  phone.callLogHealth = health;
  phone.checkCallsNow = health;
  phone.chooseSim = health;

  let id = 0;
  function send(method, args = {}) {
    phone.postMessage(JSON.stringify({ id: "d" + ++id, method, args }));
  }
  function visit() {
    if (/^\/(login|register|auth)(\/|$)/.test(location.pathname)) send("pushReset");
  }
  for (const name of ["pushState", "replaceState"]) {
    const original = history[name];
    history[name] = function (...args) {
      const result = original.apply(this, args);
      visit();
      return result;
    };
  }
  addEventListener("popstate", visit);
  window.__sxPhone = {
    onNative(event) {
      window.dispatchEvent(new CustomEvent("sx-phone", { detail: { event } }));
    },
  };
  visit();
})();
