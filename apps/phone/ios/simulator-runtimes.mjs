// Some iOS runtimes on a Mac support a single device family. Pick a runtime
// that actually has a conventional iPhone, even if a newer runtime is present.
export function portraitRuntimes(devices) {
  return Object.keys(devices)
    .filter(id => id.includes(".iOS-") && devices[id].some(device =>
      device.isAvailable && /^iPhone (?:\d+|Air)/.test(device.name)))
    .sort((a, b) => b.localeCompare(a, "en", { numeric: true }));
}
