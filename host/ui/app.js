const invoke = window.__TAURI__.core.invoke;
const element = (id) => document.getElementById(id);
const settings = element("settings");
const devices = element("devices");
const startup = element("startup");
const port = element("port");
const status = element("status");
const dialog = element("pairing");
const qr = element("qr");
const candidate = element("candidate");
const pair = element("pair");
const pairUsb = element("pair-usb");
const retryPairing = element("pair-retry");
const allow = element("allow");
const deny = element("deny");
let current;
let shownDevices = "";
let editingPort = false;
let submitting = false;
let expires = 0;
let pairingMode = "lan";
let preparing = false;
function updatePairButtons() {
    pair.disabled = pairUsb.disabled = preparing || !!current?.error;
}
function notice(id, message) {
    const target = element(id);
    target.textContent = message;
    target.hidden = !message;
}
function iconButton(label, path) {
    const button = document.createElement("button");
    button.type = "button";
    button.className = "icon";
    button.title = label;
    button.setAttribute("aria-label", label);
    const svg = document.createElementNS("http://www.w3.org/2000/svg", "svg");
    const drawing = document.createElementNS(svg.namespaceURI, "path");
    svg.setAttribute("viewBox", "0 0 24 24");
    drawing.setAttribute("d", path);
    svg.append(drawing);
    button.append(svg);
    return button;
}
function renderDevices(list) {
    const key = JSON.stringify(list);
    if (key === shownDevices || devices.contains(document.activeElement))
        return;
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
        row.addEventListener("submit", async (event) => {
            event.preventDefault();
            try {
                await invoke("device_rename", { id: device.id, name: name.value });
                document.activeElement?.blur();
                await refresh();
            }
            catch (error) {
                notice("error", String(error));
            }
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
            }
            catch (error) {
                notice("error", String(error));
            }
        });
        row.append(name, save, revoke);
        return row;
    });
    devices.replaceChildren(...rows);
}
async function refresh() {
    try {
        current = await invoke("host_view");
        if (!editingPort && !submitting)
            port.value = String(current.port);
        if (!submitting)
            startup.checked = current.startup;
        updatePairButtons();
        if (current.error)
            notice("error", current.error);
        status.classList.toggle("warning", current.paused || !!current.error);
        status.setAttribute("aria-label", current.error ?? (current.paused ? "Paused" : "Ready"));
        renderDevices(current.devices);
        if (current.candidate && !dialog.open)
            dialog.showModal();
        candidate.hidden = preparing || !current.candidate;
        qr.hidden = !!current.candidate || !qr.getAttribute("src") || Date.now() >= expires;
        element("candidate-name").textContent = current.candidate?.name ?? "";
        if (dialog.open && expires > 0 && Date.now() >= expires && !current.candidate) {
            notice("pair-error", "Pairing expired");
            retryPairing.hidden = false;
        }
    }
    catch (error) {
        notice("error", String(error));
    }
}
async function startPairing(mode) {
    if (preparing)
        return;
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
    if (!dialog.open)
        dialog.showModal();
    try {
        const source = await invoke(mode === "usb" ? "usb_pairing_qr" : "pairing_qr");
        if (dialog.open) {
            qr.src = source;
            expires = Date.now() + 120_000;
        }
    }
    catch (error) {
        if (dialog.open) {
            notice("pair-error", String(error));
            retryPairing.hidden = false;
        }
    }
    finally {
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
async function decide(accepted) {
    const id = current?.candidate?.id;
    if (!id)
        return;
    allow.disabled = deny.disabled = true;
    try {
        await invoke("pairing_decide", { id, allow: accepted });
        dialog.close();
        await refresh();
    }
    catch (error) {
        notice("pair-error", String(error));
    }
    finally {
        allow.disabled = deny.disabled = false;
    }
}
allow.addEventListener("click", () => void decide(true));
deny.addEventListener("click", () => void decide(false));
port.addEventListener("input", () => { editingPort = true; });
async function saveSettings() {
    if (submitting || !settings.reportValidity())
        return;
    submitting = true;
    try {
        await invoke("configure", { port: port.valueAsNumber, startup: startup.checked });
        editingPort = false;
        notice("error", null);
    }
    catch (error) {
        notice("error", String(error));
    }
    finally {
        submitting = false;
        await refresh();
    }
}
startup.addEventListener("change", () => void saveSettings());
settings.addEventListener("submit", event => {
    event.preventDefault();
    void saveSettings();
});
async function watch() {
    if (document.visibilityState === "visible")
        await refresh();
    window.setTimeout(watch, dialog.open ? 350 : 1000);
}
document.addEventListener("visibilitychange", () => {
    if (!document.hidden)
        void refresh();
});
void watch();
export {};
