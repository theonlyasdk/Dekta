export {};

type Device = { id: string; name: string };
type HostView = {
  port: number;
  startup: boolean;
  paused: boolean;
  devices: Device[];
  candidate: Device | null;
  error: string | null;
};

declare global {
  interface Window {
    __TAURI__: { core: { invoke<T>(command: string, args?: object): Promise<T> } };
  }
}

const invoke = window.__TAURI__.core.invoke;
const element = <T extends HTMLElement>(id: string) => document.getElementById(id) as T;
const settings = element<HTMLFormElement>("settings");
const devices = element("devices");
const startup = element<HTMLInputElement>("startup");
const port = element<HTMLInputElement>("port");
const status = element("status");
const dialog = element<HTMLDialogElement>("pairing");
const qr = element<HTMLImageElement>("qr");
const candidate = element("candidate");
const pair = element<HTMLButtonElement>("pair");
const pairUsb = element<HTMLButtonElement>("pair-usb");
const retryPairing = element<HTMLButtonElement>("pair-retry");
const allow = element<HTMLButtonElement>("allow");
const deny = element<HTMLButtonElement>("deny");
let current: HostView | undefined;
let shownDevices = "";
let editingPort = false;
let submitting = false;
let expires = 0;
let pairingMode: "lan" | "usb" = "lan";
let preparing = false;

function updatePairButtons() {
  pair.disabled = pairUsb.disabled = preparing || !!current?.error;
}

function notice(id: string, message: string | null) {
  const target = element(id);
  target.textContent = message;
  target.hidden = !message;
}

function iconButton(label: string, path: string) {
  const button = document.createElement("button");
  button.type = "button";
  button.className = "icon";
  button.title = label;
  button.setAttribute("aria-label", label);
  const svg = document.createElementNS("http://www.w3.org/2000/svg", "svg");
  const drawing = document.createElementNS(svg.namespaceURI!, "path");
  svg.setAttribute("viewBox", "0 0 24 24");
  drawing.setAttribute("d", path);
  svg.append(drawing);
  button.append(svg);
  return button;
}

function renderDevices(list: Device[]) {
  const key = JSON.stringify(list);
  if (key === shownDevices || devices.contains(document.activeElement)) return;
  shownDevices = key;
  const rows = list.map(device => {
    const row = document.createElement("form");
    row.className = "row device";
    const name = document.createElement("input");
    name.value = device.name;
    name.required = true;
    name.maxLength = 48;
    name.setAttribute("aria-label", "Device name");
    const save = iconButton("Rename", "M5 12l4 4L19 6");
    save.type = "submit";
    const revoke = iconButton("Revoke", "M4 7h16M10 11v6m4-6v6M6 7l1 13h10l1-13M9 7V4h6v3");
    row.addEventListener("submit", async event => {
      event.preventDefault();
      try {
        await invoke("device_rename", { id: device.id, name: name.value });
        (document.activeElement as HTMLElement | null)?.blur();
        await refresh();
      } catch (error) { notice("error", String(error)); }
    });
    revoke.addEventListener("click", async () => {
      if (revoke.dataset.confirm !== "true") {
        revoke.dataset.confirm = "true";
        revoke.title = "Confirm revoke";
        revoke.setAttribute("aria-label", "Confirm revoke");
        revoke.classList.add("revoking");
        return;
      }
      try {
        await invoke("device_revoke", { id: device.id });
        revoke.blur();
        await refresh();
      } catch (error) { notice("error", String(error)); }
    });
    row.append(name, save, revoke);
    return row;
  });
  devices.replaceChildren(...rows);
}

async function refresh() {
  try {
    current = await invoke<HostView>("host_view");
    if (!editingPort && !submitting) port.value = String(current.port);
    if (!submitting) startup.checked = current.startup;
    updatePairButtons();
    if (current.error) notice("error", current.error);
    status.classList.toggle("warning", current.paused || !!current.error);
    status.setAttribute("aria-label", current.error ?? (current.paused ? "Paused" : "Ready"));
    renderDevices(current.devices);
    if (current.candidate && !dialog.open) dialog.showModal();
    candidate.hidden = preparing || !current.candidate;
    qr.hidden = !!current.candidate || !qr.getAttribute("src") || Date.now() >= expires;
    element("candidate-name").textContent = current.candidate?.name ?? "";
    if (dialog.open && expires > 0 && Date.now() >= expires && !current.candidate) {
      notice("pair-error", "Pairing expired");
      retryPairing.hidden = false;
    }
  } catch (error) { notice("error", String(error)); }
}

async function startPairing(mode: "lan" | "usb") {
  if (preparing) return;
  preparing = true;
  pairingMode = mode;
  expires = 0;
  retryPairing.hidden = true;
  candidate.hidden = true;
  qr.removeAttribute("src");
  qr.hidden = true;
  element("pair-title").textContent = mode === "usb" ? "Pair over USB" : "Pair over LAN";
  notice("pair-error", null);
  notice("pair-progress", mode === "usb" ? "Connecting to USB…" : "Generating QR…");
  updatePairButtons();
  if (!dialog.open) dialog.showModal();
  try {
    const source = await invoke<string>(mode === "usb" ? "usb_pairing_qr" : "pairing_qr");
    if (dialog.open) {
      qr.src = source;
      expires = Date.now() + 120_000;
    }
  } catch (error) {
    if (dialog.open) {
      notice("pair-error", String(error));
      retryPairing.hidden = false;
    }
  } finally {
    preparing = false;
    notice("pair-progress", null);
    updatePairButtons();
    await refresh();
  }
}

pair.addEventListener("click", () => void startPairing("lan"));
pairUsb.addEventListener("click", () => void startPairing("usb"));
retryPairing.addEventListener("click", () => void startPairing(pairingMode));

element("close-pairing").addEventListener("click", () => dialog.close());
dialog.addEventListener("close", () => {
  qr.removeAttribute("src");
  expires = 0;
  retryPairing.hidden = true;
  notice("pair-error", null);
});

async function decide(accepted: boolean) {
  const id = current?.candidate?.id;
  if (!id) return;
  allow.disabled = deny.disabled = true;
  try {
    await invoke("pairing_decide", { id, allow: accepted });
    dialog.close();
    await refresh();
  } catch (error) { notice("pair-error", String(error)); }
  finally { allow.disabled = deny.disabled = false; }
}

allow.addEventListener("click", () => void decide(true));
deny.addEventListener("click", () => void decide(false));
port.addEventListener("input", () => { editingPort = true; });

async function saveSettings() {
  if (submitting || !settings.reportValidity()) return;
  submitting = true;
  try {
    await invoke("configure", { port: port.valueAsNumber, startup: startup.checked });
    editingPort = false;
    notice("error", null);
  } catch (error) { notice("error", String(error)); }
  finally { submitting = false; await refresh(); }
}

startup.addEventListener("change", () => void saveSettings());
settings.addEventListener("submit", event => {
  event.preventDefault();
  void saveSettings();
});

async function watch() {
  if (document.visibilityState === "visible") await refresh();
  window.setTimeout(watch, dialog.open ? 350 : 1000);
}
document.addEventListener("visibilitychange", () => {
  if (!document.hidden) void refresh();
});
void watch();
