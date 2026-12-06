const invoke = window.__TAURI__.core.invoke;

const colorSchemeMeta = document.querySelector('meta[name="color-scheme"]');
const statusPill = document.getElementById("status");
const statusIcon = document.getElementById("status-icon");
const statusLabel = document.getElementById("status-label");
const themeToggleBtn = document.getElementById("theme-toggle");

const candidateEl = document.getElementById("candidate");
const candidateName = document.getElementById("candidate-name");
const allowBtn = document.getElementById("allow");
const denyBtn = document.getElementById("deny");

const devicesEl = document.getElementById("devices");
const devicesEmptyEl = document.getElementById("devices-empty");
const pairBtn = document.getElementById("pair");
const pairUsbBtn = document.getElementById("pair-usb");
const settingsForm = document.getElementById("settings");
const startupInput = document.getElementById("startup");
const closeToTrayInput = document.getElementById("close-to-tray");
const portInput = document.getElementById("port");
const errorEl = document.getElementById("error");
const errorTextEl = document.getElementById("error-text");

const dialog = document.getElementById("pairing");
const pairTitleIcon = document.getElementById("pair-title-icon");
const pairTitle = document.getElementById("pair-title");
const closePairingBtn = document.getElementById("close-pairing");
const pairLoading = document.getElementById("pair-loading");
const qrStage = document.getElementById("qr-stage");
const qrImg = document.getElementById("qr");
const pairInstruction = document.getElementById("pair-instruction");
const pairErrorState = document.getElementById("pair-error-state");
const pairError = document.getElementById("pair-error");
const pairRetry = document.getElementById("pair-retry");

let currentCandidateId = null;
let lastPairMode = "lan";

function biIcon(name) {
  const icon = document.createElement("i");
  icon.className = `bi ${name}`;
  icon.setAttribute("aria-hidden", "true");
  return icon;
}

// Bootstrap 5 theme initialization & toggle (system default + explicit override)
const THEME_KEY = "dekta-theme";

function systemTheme() {
  return window.matchMedia("(prefers-color-scheme: light)").matches ? "light" : "dark";
}

function storedTheme() {
  try {
    const stored = localStorage.getItem(THEME_KEY);
    return stored === "light" || stored === "dark" ? stored : null;
  } catch {
    return null;
  }
}

function applyTheme(override = storedTheme()) {
  const resolved = override ?? systemTheme();
  if (colorSchemeMeta) {
    colorSchemeMeta.content = override ?? "light dark";
  }
  document.documentElement.setAttribute("data-bs-theme", resolved);
}

applyTheme();

themeToggleBtn.addEventListener("click", () => {
  const current = document.documentElement.getAttribute("data-bs-theme") ?? systemTheme();
  const target = current === "dark" ? "light" : "dark";
  const nextOverride = target === systemTheme() ? null : target;
  try {
    if (nextOverride) {
      localStorage.setItem(THEME_KEY, nextOverride);
    } else {
      localStorage.removeItem(THEME_KEY);
    }
  } catch {
    // Theme still applies for the current session even if persistence fails
  }
  applyTheme(nextOverride ?? target);
  if (!nextOverride && colorSchemeMeta) {
    colorSchemeMeta.content = "light dark";
  }
});

window.matchMedia("(prefers-color-scheme: light)").addEventListener("change", () => {
  applyTheme();
});

window.addEventListener("storage", (e) => {
  if (e.key === THEME_KEY || e.key === null) {
    applyTheme();
  }
});

function showError(message) {
  errorEl.classList.toggle("d-none", !message);
  errorTextEl.textContent = message ?? "";
}

const STATUS_VARIANTS = {
  error: {
    classes: ["bg-danger-subtle", "text-danger-emphasis", "border-danger-subtle"],
    icon: "bi bi-exclamation-circle-fill",
    label: "Error",
  },
  paused: {
    classes: ["bg-warning-subtle", "text-warning-emphasis", "border-warning-subtle"],
    icon: "bi bi-pause-circle-fill",
    label: "Paused",
  },
  ready: {
    classes: ["bg-success-subtle", "text-success-emphasis", "border-success-subtle"],
    icon: "bi bi-check-circle-fill",
    label: "Ready",
  },
};

const ALL_STATUS_CLASSES = Object.values(STATUS_VARIANTS).flatMap((v) => [...v.classes]);

const statusPopover = new window.bootstrap.Popover(statusPill, {
  trigger: "hover focus",
  html: true,
  customClass: "shadow-lg",
  title: "Dekta Desktop Host",
  content: "Starting...",
});
let lastPopoverKey = "";

function buildStatusPopoverBody(view) {
  const list = document.createElement("div");
  list.className = "vstack gap-1 small";

  const ipText = view.ips.length > 0 ? view.ips.slice(0, 2).join(", ") : "Unavailable";
  const fpText = view.fingerprint ? `${view.fingerprint.slice(0, 12)}…` : "—";

  const rows = [
    ["PC", view.host_name],
    ["IP address", ipText],
    [
      "Status",
      view.error ? view.error : view.paused ? `Paused (port ${view.port})` : `Listening on port ${view.port}`,
    ],
    ["Connected", `${view.connected} active`],
    ["Paired devices", String(view.devices.length)],
    ["TLS key", fpText],
    ["Startup", view.startup ? "Starts with Windows" : "Manual launch"],
    ["Tray", view.close_to_tray ? "Closes to tray" : "Exits on close"],
  ];

  for (const [label, value] of rows) {
    const item = document.createElement("div");
    item.className = "d-flex justify-content-between gap-3";
    const keyEl = document.createElement("span");
    keyEl.className = "text-body-secondary flex-shrink-0";
    keyEl.textContent = label;
    const valEl = document.createElement("span");
    valEl.className = "fw-medium text-end text-break";
    valEl.textContent = value;
    item.append(keyEl, valEl);
    list.append(item);
  }
  return list;
}

function setStatus(view) {
  const key = view.error ? "error" : view.paused ? "paused" : "ready";
  const variant = STATUS_VARIANTS[key];
  statusPill.classList.remove(...ALL_STATUS_CLASSES);
  statusPill.classList.add(...variant.classes);
  statusIcon.className = variant.icon;
  statusLabel.textContent = variant.label;

  const popoverKey = JSON.stringify([
    key,
    view.error,
    view.paused,
    view.port,
    view.host_name,
    view.ips,
    view.connected,
    view.fingerprint,
    view.devices.length,
    view.startup,
    view.close_to_tray,
  ]);
  if (popoverKey !== lastPopoverKey) {
    lastPopoverKey = popoverKey;
    statusPopover.setContent({
      ".popover-header": "Dekta Desktop Host",
      ".popover-body": buildStatusPopoverBody(view),
    });
  }
}

function renderDevices(devices) {
  const active = document.activeElement;
  if (active && devicesEl.contains(active) && active.tagName === "INPUT") {
    return;
  }

  devicesEl.textContent = "";
  devicesEmptyEl.classList.toggle("d-none", devices.length > 0);

  for (const device of devices) {
    const row = document.createElement("div");
    row.className = "list-group-item px-0";

    const group = document.createElement("div");
    group.className = "input-group input-group-sm";

    const badge = document.createElement("span");
    badge.className = "input-group-text bg-primary-subtle text-primary-emphasis";
    badge.append(biIcon("bi-phone"));

    const input = document.createElement("input");
    input.className = "form-control fw-medium";
    input.value = device.name;
    input.maxLength = 40;
    input.enterKeyHint = "done";
    input.ariaLabel = `Name for ${device.name}`;

    const commitRename = async () => {
      try {
        await invoke("device_rename", { id: device.id, name: input.value });
        showError(null);
        await refresh();
      } catch (e) {
        showError(String(e));
      }
    };

    input.addEventListener("keydown", (e) => {
      if (e.key === "Enter" && !e.isComposing) {
        e.preventDefault();
        void commitRename();
      }
    });

    const saveBtn = document.createElement("button");
    saveBtn.type = "button";
    saveBtn.className = "btn btn-outline-success";
    saveBtn.title = "Save name";
    saveBtn.ariaLabel = `Save name for ${device.name}`;
    saveBtn.append(biIcon("bi-check-lg"));
    saveBtn.addEventListener("click", () => {
      void commitRename();
    });

    const revokeBtn = document.createElement("button");
    revokeBtn.type = "button";
    revokeBtn.className = "btn btn-outline-danger";
    revokeBtn.title = "Revoke device";
    revokeBtn.ariaLabel = `Revoke ${device.name}`;
    revokeBtn.append(biIcon("bi-trash"));
    let armed = false;
    let armTimer;
    revokeBtn.addEventListener("click", async () => {
      if (!armed) {
        armed = true;
        revokeBtn.classList.remove("btn-outline-danger");
        revokeBtn.classList.add("btn-danger");
        revokeBtn.textContent = "Revoke?";
        armTimer = window.setTimeout(() => {
          armed = false;
          revokeBtn.classList.remove("btn-danger");
          revokeBtn.classList.add("btn-outline-danger");
          revokeBtn.textContent = "";
          revokeBtn.append(biIcon("bi-trash"));
        }, 2800);
        return;
      }
      if (armTimer !== undefined) {
        window.clearTimeout(armTimer);
      }
      try {
        await invoke("device_revoke", { id: device.id });
        showError(null);
        await refresh();
      } catch (e) {
        showError(String(e));
      }
    });

    group.append(badge, input, saveBtn, revokeBtn);
    row.append(group);
    devicesEl.append(row);
  }
}

function setPairingState(state) {
  pairLoading.classList.toggle("d-none", state !== "loading");
  qrStage.classList.toggle("d-none", state !== "qr");
  pairErrorState.classList.toggle("d-none", state !== "error");
  pairRetry.classList.toggle("d-none", state !== "error");
}

let supportsDisplayTransition;
function canTransitionDisplay() {
  if (supportsDisplayTransition !== undefined) return supportsDisplayTransition;
  if (!window.CSS?.supports?.("transition-behavior", "allow-discrete") || !document.body) {
    return false;
  }
  const probe = document.createElement("div");
  probe.style.cssText = "transition: display 1s allow-discrete !important; display: block;";
  document.body.appendChild(probe);
  getComputedStyle(probe).display;
  probe.style.display = "none";
  supportsDisplayTransition = getComputedStyle(probe).display === "block";
  probe.remove();
  return supportsDisplayTransition;
}

function supportsTopLayerExit() {
  return Boolean(window.CSS?.supports?.("overlay", "auto") && canTransitionDisplay());
}

async function closeTopLayer(element) {
  if (!element.open) return;
  if (!supportsTopLayerExit()) {
    element.setAttribute("data-closing", "");
    const animations = element.getAnimations({ subtree: true });
    if (animations.length > 0) {
      await Promise.race([
        Promise.allSettled(animations.map((a) => a.finished)),
        new Promise((r) => setTimeout(r, 2000)),
      ]);
    }
    if (!element.hasAttribute("data-closing")) return;
    element.removeAttribute("data-closing");
  }
  element.close();
}

function render(view) {
  setStatus(view);
  if (document.activeElement !== portInput) {
    portInput.value = String(view.port);
  }
  startupInput.checked = view.startup;
  closeToTrayInput.checked = view.close_to_tray;
  showError(view.error);
  renderDevices(view.devices);

  if (view.candidate) {
    currentCandidateId = view.candidate.id;
    candidateName.textContent = view.candidate.name;
    candidateEl.classList.remove("d-none");
    if (dialog.open) {
      void closeTopLayer(dialog);
    }
  } else {
    currentCandidateId = null;
    candidateEl.classList.add("d-none");
  }
}

async function refresh() {
  const view = await invoke("host_view");
  render(view);
}

async function openPairing(mode) {
  lastPairMode = mode;
  pairTitleIcon.className =
    mode === "usb" ? "bi bi-usb-symbol text-primary fs-5" : "bi bi-wifi text-primary fs-5";
  pairTitle.textContent = mode === "usb" ? "Pair over USB" : "Pair over LAN";
  setPairingState("loading");
  dialog.removeAttribute("data-closing");
  if (!dialog.open) {
    dialog.showModal();
  }
  try {
    const command = mode === "usb" ? "usb_pairing_qr" : "pairing_qr";
    qrImg.src = await invoke(command);
    pairInstruction.textContent =
      mode === "usb"
        ? "Connect USB, enable USB debugging, then scan with Dekta"
        : "Scan this code with Dekta on your phone";
    setPairingState("qr");
  } catch (e) {
    pairError.textContent = String(e);
    setPairingState("error");
  }
}

dialog.addEventListener("cancel", (e) => {
  e.preventDefault();
  void closeTopLayer(dialog);
});

dialog.addEventListener("close", () => {
  dialog.returnValue = "";
  dialog.removeAttribute("data-closing");
});

// Fallback light-dismiss for browsers without native <dialog closedby="any">
if (!("closedBy" in HTMLDialogElement.prototype)) {
  const outsideDialog = (e) => {
    const r = dialog.getBoundingClientRect();
    return e.clientX < r.left || e.clientX > r.right || e.clientY < r.top || e.clientY > r.bottom;
  };
  let pressedOutside = false;
  dialog.addEventListener("pointerdown", (e) => {
    pressedOutside = outsideDialog(e);
  });
  dialog.addEventListener("pointerup", (e) => {
    if (pressedOutside && outsideDialog(e)) {
      void closeTopLayer(dialog);
    }
    pressedOutside = false;
  });
}

pairBtn.addEventListener("click", () => {
  void openPairing("lan");
});
pairUsbBtn.addEventListener("click", () => {
  void openPairing("usb");
});
pairRetry.addEventListener("click", () => {
  void openPairing(lastPairMode);
});
closePairingBtn.addEventListener("click", () => {
  void closeTopLayer(dialog);
});

allowBtn.addEventListener("click", async () => {
  if (!currentCandidateId) return;
  await invoke("pairing_decide", { id: currentCandidateId, allow: true });
  await refresh();
});

denyBtn.addEventListener("click", async () => {
  if (!currentCandidateId) return;
  await invoke("pairing_decide", { id: currentCandidateId, allow: false });
  await refresh();
});

portInput.addEventListener("input", () => {
  portInput.removeAttribute("aria-invalid");
  portInput.classList.remove("is-invalid");
});

async function saveSettings() {
  const port = Number(portInput.value);
  if (!Number.isInteger(port) || port < 1024 || port > 65535) {
    portInput.setAttribute("aria-invalid", "true");
    portInput.classList.add("is-invalid");
    showError("Port must be between 1024 and 65535");
    portInput.focus();
    return;
  }
  portInput.removeAttribute("aria-invalid");
  portInput.classList.remove("is-invalid");
  try {
    await invoke("configure", {
      port,
      startup: startupInput.checked,
      closeToTray: closeToTrayInput.checked,
    });
    showError(null);
    await refresh();
  } catch (e) {
    showError(String(e));
  }
}

settingsForm.addEventListener("submit", (e) => {
  e.preventDefault();
  void saveSettings();
});
startupInput.addEventListener("change", () => {
  void saveSettings();
});
closeToTrayInput.addEventListener("change", () => {
  void saveSettings();
});

void refresh();
window.setInterval(() => {
  void refresh().catch(() => undefined);
}, 1000);
