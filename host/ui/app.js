"use strict";
const invoke = window.__TAURI__.core.invoke;
const listen = window.__TAURI__.event.listen;
const colorSchemeMeta = document.querySelector('meta[name="color-scheme"]');
const hostNameEl = document.getElementById("host-name");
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
const certIcon = document.getElementById("cert-icon");
const certStatusText = document.getElementById("cert-status-text");
const regenerateBtn = document.getElementById("regenerate-identity");
const errorEl = document.getElementById("error");
const errorTextEl = document.getElementById("error-text");
const dialog = document.getElementById("pairing");
const pairTitleIcon = document.getElementById("pair-title-icon");
const pairTitle = document.getElementById("pair-title");
const closePairingBtn = document.getElementById("close-pairing");
const pairLoading = document.getElementById("pair-loading");
const pairDevicePicker = document.getElementById("pair-device-picker");
const pairDeviceList = document.getElementById("pair-device-list");
const qrStage = document.getElementById("qr-stage");
const qrImg = document.getElementById("qr");
const pairInstruction = document.getElementById("pair-instruction");
const pairErrorState = document.getElementById("pair-error-state");
const pairError = document.getElementById("pair-error");
const pairRetry = document.getElementById("pair-retry");
const revokeDialog = document.getElementById("revoke-dialog");
const revokeDeviceName = document.getElementById("revoke-device-name");
const closeRevokeBtn = document.getElementById("close-revoke");
const cancelRevokeBtn = document.getElementById("cancel-revoke");
const confirmRevokeBtn = document.getElementById("confirm-revoke");
const regenerateDialog = document.getElementById("regenerate-dialog");
const closeRegenerateBtn = document.getElementById("close-regenerate");
const cancelRegenerateBtn = document.getElementById("cancel-regenerate");
const confirmRegenerateBtn = document.getElementById("confirm-regenerate");
let currentCandidateId = null;
let pendingRevokeDevice = null;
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
    }
    catch {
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
    const current = document.documentElement.getAttribute("data-bs-theme") ??
        systemTheme();
    const target = current === "dark" ? "light" : "dark";
    const nextOverride = target === systemTheme() ? null : target;
    try {
        if (nextOverride) {
            localStorage.setItem(THEME_KEY, nextOverride);
        }
        else {
            localStorage.removeItem(THEME_KEY);
        }
    }
    catch {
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
function formatDays(days) {
    if (days === null || days <= 0)
        return "today";
    return days === 1 ? "in 1 day" : `in ${days} days`;
}
function certSummary(view) {
    const dateSuffix = view.cert_expires ? ` (${view.cert_expires})` : "";
    switch (view.cert_status) {
        case "expired":
            return `Expired${dateSuffix}`;
        case "invalid":
            return "Unavailable";
        case "expiring":
            return `Expires ${formatDays(view.cert_days_remaining)}${dateSuffix}`;
        default:
            return view.cert_expires ? `Valid until ${view.cert_expires}` : "Valid";
    }
}
function renderCertSettings(view) {
    const fpShort = view.fingerprint ? `${view.fingerprint.slice(0, 8)}…` : "—";
    if (view.cert_status === "expired" || view.cert_status === "invalid") {
        certIcon.className = "bi bi-shield-exclamation fs-5 text-danger flex-shrink-0";
        certStatusText.className = "small text-danger-emphasis text-truncate";
        certStatusText.textContent = "Certificate expired — regenerate to pair";
        regenerateBtn.className = "btn btn-danger btn-sm flex-shrink-0";
    }
    else if (view.cert_status === "expiring") {
        certIcon.className = "bi bi-shield-exclamation fs-5 text-warning flex-shrink-0";
        certStatusText.className = "small text-warning-emphasis text-truncate";
        certStatusText.textContent = `Expires ${formatDays(view.cert_days_remaining)} · ${fpShort}`;
        regenerateBtn.className = "btn btn-warning btn-sm flex-shrink-0";
    }
    else {
        certIcon.className = "bi bi-shield-check fs-5 text-body-secondary flex-shrink-0";
        certStatusText.className = "small text-body-secondary text-truncate";
        certStatusText.textContent = view.cert_expires
            ? `Valid until ${view.cert_expires} · ${fpShort}`
            : `TLS key · ${fpShort}`;
        regenerateBtn.className = "btn btn-outline-secondary btn-sm flex-shrink-0";
    }
}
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
        ["Certificate", certSummary(view)],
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
    const certBad = view.cert_status === "expired" || view.cert_status === "invalid";
    const key = view.error || certBad ? "error" : view.paused || view.cert_status === "expiring" ? "paused" : "ready";
    const variant = STATUS_VARIANTS[key];
    statusPill.classList.remove(...ALL_STATUS_CLASSES);
    statusPill.classList.add(...variant.classes);
    statusIcon.className = variant.icon;
    if (view.error) {
        statusLabel.textContent = variant.label;
    }
    else if (certBad) {
        statusLabel.textContent = "Cert expired";
    }
    else if (view.paused) {
        statusLabel.textContent = variant.label;
    }
    else if (view.cert_status === "expiring") {
        statusLabel.textContent = "Cert expiring";
    }
    else {
        statusLabel.textContent = variant.label;
    }
    const popoverKey = JSON.stringify([
        key,
        view.error,
        view.paused,
        view.port,
        view.host_name,
        view.ips,
        view.connected,
        view.fingerprint,
        view.cert_status,
        view.cert_expires,
        view.cert_days_remaining,
        view.devices.length,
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
        badge.className = device.online
            ? "input-group-text bg-success-subtle text-success-emphasis d-inline-flex align-items-center gap-1"
            : "input-group-text text-body-secondary d-inline-flex align-items-center gap-1";
        badge.append(biIcon(device.online ? "bi-circle-fill device-dot" : "bi-circle device-dot"));
        const badgeText = document.createElement("span");
        badgeText.textContent = device.online ? "Online" : "Offline";
        badge.append(badgeText);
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
            }
            catch (e) {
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
        revokeBtn.addEventListener("click", () => {
            openRevokeDialog(device);
        });
        group.append(badge, input, saveBtn, revokeBtn);
        row.append(group);
        devicesEl.append(row);
    }
}
function setPairingState(state) {
    pairLoading.classList.toggle("d-none", state !== "loading");
    pairDevicePicker.classList.toggle("d-none", state !== "pick");
    qrStage.classList.toggle("d-none", state !== "qr");
    pairErrorState.classList.toggle("d-none", state !== "error");
    pairRetry.classList.toggle("d-none", state !== "error");
}
let supportsDisplayTransition;
function canTransitionDisplay() {
    if (supportsDisplayTransition !== undefined)
        return supportsDisplayTransition;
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
    if (!element.open)
        return;
    if (!supportsTopLayerExit()) {
        element.setAttribute("data-closing", "");
        const animations = element.getAnimations({ subtree: true });
        if (animations.length > 0) {
            await Promise.race([
                Promise.allSettled(animations.map((a) => a.finished)),
                new Promise((r) => setTimeout(r, 2000)),
            ]);
        }
        if (!element.hasAttribute("data-closing"))
            return;
        element.removeAttribute("data-closing");
    }
    element.close();
}
function render(view) {
    hostNameEl.textContent = view.host_name || "Desktop Host";
    setStatus(view);
    renderCertSettings(view);
    if (document.activeElement !== portInput) {
        portInput.value = String(view.port);
    }
    startupInput.checked = view.startup;
    closeToTrayInput.checked = view.close_to_tray;
    showError(view.error ??
        (view.cert_status === "expired" || view.cert_status === "invalid"
            ? "Host TLS certificate expired. Regenerate host identity below to pair or connect devices."
            : null));
    renderDevices(view.devices);
    if (view.candidate) {
        currentCandidateId = view.candidate.id;
        candidateName.textContent = view.candidate.name;
        candidateEl.classList.remove("d-none");
        if (dialog.open) {
            void closeTopLayer(dialog);
        }
    }
    else {
        currentCandidateId = null;
        candidateEl.classList.add("d-none");
    }
}
async function refresh() {
    const view = (await invoke("host_view"));
    render(view);
}
function renderUsbPicker(devices) {
    pairDeviceList.textContent = "";
    for (const device of devices) {
        const item = document.createElement("button");
        item.type = "button";
        item.className = "list-group-item list-group-item-action d-flex align-items-center justify-content-between gap-2";
        const info = document.createElement("div");
        info.className = "d-flex align-items-center gap-2 min-w-0";
        info.append(biIcon("bi-phone text-primary flex-shrink-0"));
        const textWrap = document.createElement("div");
        textWrap.className = "min-w-0";
        const nameEl = document.createElement("div");
        nameEl.className = "fw-medium text-truncate";
        nameEl.textContent = device.model ?? "Android phone";
        const serialEl = document.createElement("div");
        serialEl.className = "small text-body-secondary font-monospace text-truncate";
        serialEl.textContent = device.serial;
        textWrap.append(nameEl, serialEl);
        info.append(textWrap);
        item.append(info, biIcon("bi-chevron-right text-body-secondary flex-shrink-0"));
        item.addEventListener("click", () => {
            void openPairing("usb", device.serial);
        });
        pairDeviceList.append(item);
    }
}
async function openPairing(mode, serial) {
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
        if (mode === "usb") {
            const result = (await invoke("usb_pairing_qr", {
                serial: serial ?? null,
            }));
            if (result.kind === "select_device") {
                renderUsbPicker(result.devices);
                setPairingState("pick");
                return;
            }
            qrImg.src = result.image;
            pairInstruction.textContent = "Connect USB, enable USB debugging, then scan with Dekta";
        }
        else {
            qrImg.src = (await invoke("pairing_qr"));
            pairInstruction.textContent = "Scan this code with Dekta on your phone";
        }
        setPairingState("qr");
    }
    catch (e) {
        pairError.textContent = String(e);
        setPairingState("error");
    }
}
function openRevokeDialog(device) {
    pendingRevokeDevice = device;
    revokeDeviceName.textContent = device.name;
    revokeDialog.removeAttribute("data-closing");
    if (!revokeDialog.open) {
        revokeDialog.showModal();
    }
}
function wireDialog(dialogEl, closeButtons, onClose) {
    dialogEl.addEventListener("cancel", (e) => {
        e.preventDefault();
        void closeTopLayer(dialogEl);
    });
    dialogEl.addEventListener("close", () => {
        dialogEl.returnValue = "";
        dialogEl.removeAttribute("data-closing");
        onClose?.();
    });
    if (!("closedBy" in HTMLDialogElement.prototype)) {
        const outsideDialog = (e) => {
            const r = dialogEl.getBoundingClientRect();
            return e.clientX < r.left || e.clientX > r.right || e.clientY < r.top || e.clientY > r.bottom;
        };
        let pressedOutside = false;
        dialogEl.addEventListener("pointerdown", (e) => {
            pressedOutside = outsideDialog(e);
        });
        dialogEl.addEventListener("pointerup", (e) => {
            if (pressedOutside && outsideDialog(e)) {
                void closeTopLayer(dialogEl);
            }
            pressedOutside = false;
        });
    }
    for (const btn of closeButtons) {
        btn.addEventListener("click", () => {
            void closeTopLayer(dialogEl);
        });
    }
}
wireDialog(dialog, [closePairingBtn]);
wireDialog(revokeDialog, [closeRevokeBtn, cancelRevokeBtn], () => {
    pendingRevokeDevice = null;
});
wireDialog(regenerateDialog, [closeRegenerateBtn, cancelRegenerateBtn]);
regenerateBtn.addEventListener("click", () => {
    regenerateDialog.removeAttribute("data-closing");
    if (!regenerateDialog.open) {
        regenerateDialog.showModal();
    }
});
confirmRegenerateBtn.addEventListener("click", async () => {
    confirmRegenerateBtn.disabled = true;
    try {
        await invoke("regenerate_identity");
        showError(null);
        await closeTopLayer(regenerateDialog);
    }
    catch (e) {
        showError(String(e));
        await closeTopLayer(regenerateDialog);
    }
    finally {
        confirmRegenerateBtn.disabled = false;
    }
});
confirmRevokeBtn.addEventListener("click", async () => {
    if (!pendingRevokeDevice)
        return;
    const target = pendingRevokeDevice;
    confirmRevokeBtn.disabled = true;
    try {
        await invoke("device_revoke", { id: target.id });
        showError(null);
        await closeTopLayer(revokeDialog);
    }
    catch (e) {
        showError(String(e));
        await closeTopLayer(revokeDialog);
    }
    finally {
        confirmRevokeBtn.disabled = false;
    }
});
pairBtn.addEventListener("click", () => {
    void openPairing("lan");
});
pairUsbBtn.addEventListener("click", () => {
    void openPairing("usb");
});
pairRetry.addEventListener("click", () => {
    void openPairing(lastPairMode);
});
allowBtn.addEventListener("click", async () => {
    if (!currentCandidateId)
        return;
    await invoke("pairing_decide", { id: currentCandidateId, allow: true });
    await refresh();
});
denyBtn.addEventListener("click", async () => {
    if (!currentCandidateId)
        return;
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
    }
    catch (e) {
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
document.addEventListener("contextmenu", (e) => {
    e.preventDefault();
});
void refresh().catch(() => undefined);
void listen("host-view", (event) => {
    render(event.payload);
}).catch(() => undefined);
document.addEventListener("visibilitychange", () => {
    if (!document.hidden) {
        void refresh().catch(() => undefined);
    }
});
