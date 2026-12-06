interface PairedDevice {
  id: string;
  name: string;
}

interface HostView {
  port: number;
  startup: boolean;
  close_to_tray: boolean;
  paused: boolean;
  host_name: string;
  ips: string[];
  connected: number;
  fingerprint: string;
  devices: PairedDevice[];
  candidate: PairedDevice | null;
  error: string | null;
}

const invoke = window.__TAURI__.core.invoke;

const colorSchemeMeta = document.querySelector('meta[name="color-scheme"]') as HTMLMetaElement | null;
const statusPill = document.getElementById("status") as HTMLButtonElement;
const statusIcon = document.getElementById("status-icon") as HTMLElement;
const statusLabel = document.getElementById("status-label") as HTMLSpanElement;
const themeToggleBtn = document.getElementById("theme-toggle") as HTMLButtonElement;

const candidateEl = document.getElementById("candidate") as HTMLElement;
const candidateName = document.getElementById("candidate-name") as HTMLDivElement;
const allowBtn = document.getElementById("allow") as HTMLButtonElement;
const denyBtn = document.getElementById("deny") as HTMLButtonElement;

const devicesEl = document.getElementById("devices") as HTMLDivElement;
const devicesEmptyEl = document.getElementById("devices-empty") as HTMLDivElement;
const pairBtn = document.getElementById("pair") as HTMLButtonElement;
const pairUsbBtn = document.getElementById("pair-usb") as HTMLButtonElement;
const settingsForm = document.getElementById("settings") as HTMLFormElement;
const startupInput = document.getElementById("startup") as HTMLInputElement;
const closeToTrayInput = document.getElementById("close-to-tray") as HTMLInputElement;
const portInput = document.getElementById("port") as HTMLInputElement;
const errorEl = document.getElementById("error") as HTMLDivElement;
const errorTextEl = document.getElementById("error-text") as HTMLDivElement;

const dialog = document.getElementById("pairing") as HTMLDialogElement;
const pairTitleIcon = document.getElementById("pair-title-icon") as HTMLElement;
const pairTitle = document.getElementById("pair-title") as HTMLHeadingElement;
const closePairingBtn = document.getElementById("close-pairing") as HTMLButtonElement;
const pairLoading = document.getElementById("pair-loading") as HTMLDivElement;
const qrStage = document.getElementById("qr-stage") as HTMLDivElement;
const qrImg = document.getElementById("qr") as HTMLImageElement;
const pairInstruction = document.getElementById("pair-instruction") as HTMLParagraphElement;
const pairErrorState = document.getElementById("pair-error-state") as HTMLDivElement;
const pairError = document.getElementById("pair-error") as HTMLDivElement;
const pairRetry = document.getElementById("pair-retry") as HTMLButtonElement;

let currentCandidateId: string | null = null;
let lastPairMode: "lan" | "usb" = "lan";

function biIcon(name: string): HTMLElement {
  const icon = document.createElement("i");
  icon.className = `bi ${name}`;
  icon.setAttribute("aria-hidden", "true");
  return icon;
}

// Bootstrap 5 theme initialization & toggle (system default + explicit override)
const THEME_KEY = "dekta-theme";

function systemTheme(): "light" | "dark" {
  return window.matchMedia("(prefers-color-scheme: light)").matches ? "light" : "dark";
}

function storedTheme(): "light" | "dark" | null {
  try {
    const stored = localStorage.getItem(THEME_KEY);
    return stored === "light" || stored === "dark" ? stored : null;
  } catch {
    return null;
  }
}

function applyTheme(override: "light" | "dark" | null = storedTheme()) {
  const resolved = override ?? systemTheme();
  if (colorSchemeMeta) {
    colorSchemeMeta.content = override ?? "light dark";
  }
  document.documentElement.setAttribute("data-bs-theme", resolved);
}

applyTheme();

themeToggleBtn.addEventListener("click", () => {
  const current =
    (document.documentElement.getAttribute("data-bs-theme") as "light" | "dark" | null) ??
    systemTheme();
  const target: "light" | "dark" = current === "dark" ? "light" : "dark";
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

function showError(message: string | null) {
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
} as const;

const ALL_STATUS_CLASSES = Object.values(STATUS_VARIANTS).flatMap((v) => [...v.classes]);

const statusPopover = new window.bootstrap.Popover(statusPill, {
  trigger: "hover focus",
  html: true,
  customClass: "shadow-lg",
  title: "Dekta Desktop Host",
  content: "Starting...",
});
let lastPopoverKey = "";

function buildStatusPopoverBody(view: HostView): HTMLElement {
  const list = document.createElement("div");
  list.className = "vstack gap-1 small";

  const ipText = view.ips.length > 0 ? view.ips.slice(0, 2).join(", ") : "Unavailable";
  const fpText = view.fingerprint ? `${view.fingerprint.slice(0, 12)}…` : "—";

  const rows: Array<[string, string]> = [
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

function setStatus(view: HostView) {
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

function renderDevices(devices: PairedDevice[]) {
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
    let armTimer: number | undefined;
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

function setPairingState(state: "loading" | "qr" | "error") {
  pairLoading.classList.toggle("d-none", state !== "loading");
  qrStage.classList.toggle("d-none", state !== "qr");
  pairErrorState.classList.toggle("d-none", state !== "error");
  pairRetry.classList.toggle("d-none", state !== "error");
}

let supportsDisplayTransition: boolean | undefined;
function canTransitionDisplay(): boolean {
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

function supportsTopLayerExit(): boolean {
  return Boolean(window.CSS?.supports?.("overlay", "auto") && canTransitionDisplay());
}

async function closeTopLayer(element: HTMLDialogElement) {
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

function render(view: HostView) {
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
  const view = (await invoke("host_view")) as HostView;
  render(view);
}

async function openPairing(mode: "lan" | "usb") {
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
    qrImg.src = (await invoke(command)) as string;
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
  const outsideDialog = (e: PointerEvent) => {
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
