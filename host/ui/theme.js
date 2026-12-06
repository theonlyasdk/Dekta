(() => {
  const THEME_KEY = "dekta-theme";
  let stored = null;
  try {
    const raw = localStorage.getItem(THEME_KEY);
    if (raw === "light" || raw === "dark") {
      stored = raw;
    }
  } catch {
    // Ignore storage access errors and fall back to system preference
  }

  const meta = document.querySelector('meta[name="color-scheme"]');
  if (meta) {
    meta.content = stored ?? "light dark";
  }

  const resolved =
    stored ??
    (window.matchMedia("(prefers-color-scheme: light)").matches ? "light" : "dark");
  document.documentElement.setAttribute("data-bs-theme", resolved);
})();
