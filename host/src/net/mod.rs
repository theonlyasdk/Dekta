mod mdns;
mod pairing;
mod server;
#[cfg(test)]
mod tests;
mod tls;

use crate::{
    desktop,
    wire::{self, Action, Audio, Event, NowPlaying, Stats},
};
use anyhow::{Context, Result, ensure};
use mdns::{Listener, addresses};
use pairing::Invitation;
use serde::{Deserialize, Serialize};
use sha2::{Digest, Sha256};
use std::{
    collections::HashMap,
    fs,
    path::{Path, PathBuf},
    sync::{
        Arc, Mutex, MutexGuard,
        atomic::{AtomicBool, AtomicU64, AtomicUsize, Ordering},
    },
    time::{Instant, SystemTime, UNIX_EPOCH},
};
use subtle::ConstantTimeEq;
use tauri::{AppHandle, Emitter, Manager};
use tokio::sync::{Notify, Semaphore, broadcast, watch};
use tokio_tungstenite::tungstenite::Utf8Bytes;

#[derive(Clone, Deserialize, Serialize)]
pub(super) struct Device {
    id: String,
    name: String,
    secret: String,
}

fn default_close_to_tray() -> bool {
    true
}

#[derive(Clone, Deserialize, Serialize)]
pub(super) struct Config {
    id: String,
    certificate: String,
    key: String,
    port: u16,
    devices: Vec<Device>,
    #[serde(default = "default_close_to_tray")]
    close_to_tray: bool,
    #[serde(default)]
    tray_notice_shown: bool,
}

#[derive(Clone, Serialize)]
pub struct DeviceView {
    id: String,
    name: String,
    online: bool,
}

#[derive(Clone, Copy, Debug, PartialEq, Eq, Serialize)]
#[serde(rename_all = "snake_case")]
pub enum CertStatus {
    Valid,
    Expiring,
    Expired,
    Invalid,
}

#[derive(Clone, Serialize)]
pub struct View {
    pub port: u16,
    pub(crate) startup: bool,
    pub(crate) close_to_tray: bool,
    pub(crate) paused: bool,
    host_name: String,
    ips: Vec<String>,
    connected: usize,
    fingerprint: String,
    cert_status: CertStatus,
    cert_expires: Option<String>,
    cert_days_remaining: Option<i64>,
    devices: Vec<DeviceView>,
    candidate: Option<DeviceView>,
    pub error: Option<String>,
}

/// A broadcast event serialized once and shared by every connected phone.
struct Broadcast {
    text: Utf8Bytes,
}

impl Broadcast {
    fn new(event: Event) -> Arc<Self> {
        Arc::new(Self {
            text: event.json().into(),
        })
    }
}

#[derive(Default)]
struct Snapshot {
    audio: Audio,
    stats: Stats,
    media: NowPlaying,
    foreground: String,
}

pub struct Host {
    config: Mutex<Config>,
    path: PathBuf,
    app: Mutex<Option<AppHandle>>,
    identity: Mutex<tls::Identity>,
    paused: AtomicBool,
    pause_epoch: AtomicU64,
    startup: AtomicBool,
    invitation: Mutex<Option<Invitation>>,
    listener: Mutex<Option<Listener>>,
    configure_lock: Mutex<()>,
    snapshot: Mutex<Snapshot>,
    events: broadcast::Sender<Arc<Broadcast>>,
    permissions: watch::Sender<u64>,
    closing: watch::Sender<bool>,
    session_ended: Notify,
    active_devices: Mutex<HashMap<String, usize>>,
    pub listeners: AtomicUsize,
    pub wake: Notify,
    pub audio_wake: Notify,
    pub media_wake: Notify,
    connections: Arc<Semaphore>,
}

#[derive(Clone, Copy)]
enum JobPhase {
    Normal,
    PressHeld,
    ReleaseHeld,
}

struct ActionJob {
    id: String,
    action: Action,
    phase: JobPhase,
    acknowledge: bool,
    pause_epoch: u64,
}

struct HeldGuard(Arc<Mutex<HashMap<String, Action>>>);

impl Drop for HeldGuard {
    fn drop(&mut self) {
        let held: Vec<Action> = lock(&self.0)
            .drain()
            .map(|(_, action)| action)
            .filter(Action::is_holdable)
            .collect();
        if !held.is_empty() {
            tokio::task::spawn_blocking(move || desktop::release_all(held));
        }
    }
}

pub(super) fn lock<T>(mutex: &Mutex<T>) -> MutexGuard<'_, T> {
    mutex
        .lock()
        .unwrap_or_else(std::sync::PoisonError::into_inner)
}

pub(super) fn random_hex<const N: usize>() -> Result<String> {
    let mut bytes = [0; N];
    getrandom::fill(&mut bytes).map_err(|error| anyhow::anyhow!("{error}"))?;
    Ok(hex::encode(bytes))
}

pub(super) fn digest(bytes: &[u8]) -> String {
    hex::encode(Sha256::digest(bytes))
}

fn save(path: &Path, config: &Config) -> Result<()> {
    let temp = path.with_extension("tmp");
    fs::write(&temp, serde_json::to_vec(config)?).context("Could not save settings")?;
    fs::rename(temp, path).context("Could not replace settings")
}

impl Host {
    pub fn open(dir: PathBuf) -> Result<Arc<Self>> {
        fs::create_dir_all(&dir)?;
        let path = dir.join("host.json");
        let mut config = match fs::read(&path) {
            Ok(bytes) => serde_json::from_slice(&bytes).context("Invalid host settings")?,
            Err(error) if error.kind() == std::io::ErrorKind::NotFound => {
                let identity = rcgen::generate_simple_self_signed(vec!["dekta.local".into()])?;
                Config {
                    id: random_hex::<16>()?,
                    certificate: hex::encode(identity.cert.der()),
                    key: hex::encode(identity.signing_key.serialize_der()),
                    devices: Vec::new(),
                    port: wire::PORT,
                    close_to_tray: true,
                    tray_notice_shown: false,
                }
            }
            Err(error) => return Err(error.into()),
        };
        // Older settings stored the key as plain hex; convert them in place.
        let key_hex = tls::unprotect_key(&config.key)?;
        if !config.key.starts_with(tls::PROTECTED_KEY_PREFIX) {
            config.key = tls::protect_key(&key_hex)?;
            save(&path, &config)?;
        }
        let der = hex::decode(&config.certificate)?;
        let identity = tls::build_identity(&der, &key_hex)?;
        let port = config.port;
        let host = Arc::new(Self {
            config: Mutex::new(config),
            path,
            app: Mutex::new(None),
            identity: Mutex::new(identity),
            paused: AtomicBool::new(false),
            pause_epoch: AtomicU64::new(0),
            startup: AtomicBool::new(desktop::startup_enabled()),
            invitation: Mutex::new(None),
            listener: Mutex::new(None),
            configure_lock: Mutex::new(()),
            snapshot: Mutex::new(Snapshot::default()),
            events: broadcast::channel(64).0,
            permissions: watch::channel(0).0,
            closing: watch::channel(false).0,
            session_ended: Notify::new(),
            active_devices: Mutex::new(HashMap::new()),
            listeners: AtomicUsize::new(0),
            wake: Notify::new(),
            audio_wake: Notify::new(),
            media_wake: Notify::new(),
            connections: Arc::new(Semaphore::new(32)),
        });
        if let Ok(socket) = server::bind(port) {
            *lock(&host.listener) = Some(host.start_listener(socket, port));
        }
        desktop::start_telemetry(host.clone());
        Ok(host)
    }

    pub fn set_app(&self, app: AppHandle) {
        *lock(&self.app) = Some(app);
    }

    pub async fn shutdown(&self) {
        {
            // Serialize shutdown with admission of authenticated sessions.
            let _active = lock(&self.active_devices);
            self.closing.send_replace(true);
        }
        lock(&self.listener).take();
        while self.listeners.load(Ordering::Acquire) > 0 {
            self.session_ended.notified().await;
        }
    }

    pub fn emit_view(&self) {
        if *self.closing.borrow() {
            return;
        }
        let app = lock(&self.app).clone();
        if let Some(app) = app
            && app.get_webview_window("main").is_some()
        {
            let _ = app.emit("host-view", self.view());
        }
    }

    pub fn regenerate_identity(self: &Arc<Self>) -> Result<()> {
        let _guard = lock(&self.configure_lock);
        let generated = rcgen::generate_simple_self_signed(vec!["dekta.local".into()])?;
        let der = generated.cert.der().to_vec();
        let key_hex = hex::encode(generated.signing_key.serialize_der());
        let protected_key = tls::protect_key(&key_hex)?;
        let new_id = random_hex::<16>()?;
        let new_identity = tls::build_identity(&der, &key_hex)?;
        let port = {
            let mut config = lock(&self.config);
            let mut next = config.clone();
            next.id = new_id.clone();
            next.certificate = hex::encode(&der);
            next.key = protected_key;
            next.devices.clear();
            save(&self.path, &next)?;
            *config = next;
            config.port
        };
        *lock(&self.identity) = new_identity;
        lock(&self.invitation).take();
        self.permissions
            .send_modify(|current| *current = current.wrapping_add(1));
        if let Some(listener) = lock(&self.listener).as_mut() {
            listener.update_mdns(&new_id, port);
        }
        self.emit_view();
        Ok(())
    }

    pub fn configure(
        self: &Arc<Self>,
        port: u16,
        startup: bool,
        close_to_tray: bool,
    ) -> Result<()> {
        let _guard = lock(&self.configure_lock);
        ensure!(port >= 1024, "Port must be 1024–65535");
        let original = lock(&self.config).port;
        let change_port = original != port || lock(&self.listener).is_none();
        let socket = change_port.then(|| server::bind(port)).transpose()?;
        let old_startup = self.startup.load(Ordering::Acquire);
        if startup != old_startup {
            desktop::set_startup(startup)?;
        }
        if let Err(error) = self.update_config(|config| {
            config.port = port;
            config.close_to_tray = close_to_tray;
            Ok(())
        }) {
            if startup != old_startup {
                let _ = desktop::set_startup(old_startup);
            }
            return Err(error);
        }
        self.startup.store(startup, Ordering::Release);
        if let Some(socket) = socket {
            let mut listener = lock(&self.listener);
            drop(listener.take());
            *listener = Some(self.start_listener(socket, port));
            lock(&self.invitation).take();
        }
        self.emit_view();
        Ok(())
    }

    pub(super) fn update_config(&self, update: impl FnOnce(&mut Config) -> Result<()>) -> Result<()> {
        let mut config = lock(&self.config);
        let mut next = config.clone();
        update(&mut next)?;
        save(&self.path, &next)?;
        *config = next;
        Ok(())
    }

    pub fn close_to_tray(&self) -> bool {
        lock(&self.config).close_to_tray
    }

    pub fn take_first_tray_notice(&self) -> bool {
        let mut first = false;
        let _ = self.update_config(|config| {
            if !config.tray_notice_shown {
                config.tray_notice_shown = true;
                first = true;
            }
            Ok(())
        });
        first
    }

    pub fn view(&self) -> View {
        let active = lock(&self.active_devices).clone();
        let (port, close_to_tray, devices) = {
            let config = lock(&self.config);
            (
                config.port,
                config.close_to_tray,
                config
                    .devices
                    .iter()
                    .map(|d| DeviceView {
                        id: d.id.clone(),
                        name: d.name.clone(),
                        online: active.contains_key(&d.id),
                    })
                    .collect(),
            )
        };
        let candidate = lock(&self.invitation)
            .as_ref()
            .filter(|invite| invite.until > Instant::now())
            .and_then(|invite| {
                invite
                    .candidate
                    .as_ref()
                    .filter(|candidate| !candidate.decision.is_closed())
                    .map(|candidate| DeviceView {
                        id: invite.id.clone(),
                        name: candidate.name.clone(),
                        online: false,
                    })
            });
        let (fingerprint, cert_status, cert_expires, cert_days_remaining) = {
            let identity = lock(&self.identity);
            let now = SystemTime::now()
                .duration_since(UNIX_EPOCH)
                .map_or(0, |d| i64::try_from(d.as_secs()).unwrap_or(i64::MAX));
            let (status, expires, days) = tls::cert_status_at(identity.validity.as_ref(), now);
            (identity.fingerprint.clone(), status, expires, days)
        };
        View {
            port,
            devices,
            candidate,
            startup: self.startup.load(Ordering::Acquire),
            close_to_tray,
            paused: self.paused.load(Ordering::Acquire),
            host_name: sysinfo::System::host_name().unwrap_or_else(|| "Windows PC".into()),
            ips: addresses().into_iter().map(|ip| ip.to_string()).collect(),
            connected: self.listeners.load(Ordering::Acquire),
            fingerprint,
            cert_status,
            cert_expires,
            cert_days_remaining,
            error: lock(&self.listener)
                .is_none()
                .then(|| "Port unavailable".into()),
        }
    }

    pub fn toggle_pause(&self) -> bool {
        let paused = !self.paused.fetch_xor(true, Ordering::AcqRel);
        if paused {
            self.pause_epoch.fetch_add(1, Ordering::AcqRel);
        }
        let mut snapshot = lock(&self.snapshot);
        snapshot.audio.paused = paused;
        let _ = self
            .events
            .send(Broadcast::new(Event::State(snapshot.audio.clone())));
        drop(snapshot);
        self.permissions
            .send_modify(|current| *current = current.wrapping_add(1));
        self.emit_view();
        paused
    }

    pub fn publish(&self, event: Event) {
        let mut snapshot = lock(&self.snapshot);
        let changed = match &event {
            Event::State(value) => {
                let mut value = value.clone();
                value.paused = self.paused.load(Ordering::Acquire);
                if snapshot.audio != value {
                    snapshot.audio = value.clone();
                    let _ = self.events.send(Broadcast::new(Event::State(value)));
                }
                return;
            }
            Event::Stats(value) => {
                let mut merged = value.as_ref().clone();
                if merged.cpu_brand.is_none() {
                    merged.cpu_brand = snapshot.stats.cpu_brand.clone();
                }
                if merged.disks.is_none() {
                    merged.disks = snapshot.stats.disks.clone();
                }
                snapshot.stats = merged;
                true
            }
            Event::NowPlaying(value) if snapshot.media != *value => {
                snapshot.media = value.clone();
                true
            }
            Event::ForegroundApp { name } if snapshot.foreground != *name => {
                snapshot.foreground = name.clone();
                true
            }
            _ => false,
        };
        if changed {
            let _ = self.events.send(Broadcast::new(event));
        }
    }

    fn snapshot(&self) -> [Event; 4] {
        let state = lock(&self.snapshot);
        [
            Event::State(state.audio.clone()),
            Event::Stats(Box::new(state.stats.clone())),
            Event::NowPlaying(state.media.clone()),
            Event::ForegroundApp {
                name: state.foreground.clone(),
            },
        ]
    }

    fn registered(&self, id: &str, secret: Option<&str>) -> bool {
        lock(&self.config).devices.iter().any(|device| {
            device.id == id
                && secret.is_none_or(|secret| {
                    bool::from(device.secret.as_bytes().ct_eq(secret.as_bytes()))
                })
        })
    }
}

struct Active {
    host: Arc<Host>,
    live: Arc<AtomicBool>,
    device_id: String,
}

impl Active {
    fn new(host: Arc<Host>, live: Arc<AtomicBool>, device_id: String) -> Option<Self> {
        {
            let mut active = lock(&host.active_devices);
            if *host.closing.borrow() {
                return None;
            }
            *active.entry(device_id.clone()).or_default() += 1;
            host.listeners.fetch_add(1, Ordering::AcqRel);
        }
        host.wake.notify_one();
        host.audio_wake.notify_one();
        host.media_wake.notify_one();
        host.emit_view();
        Some(Self {
            host,
            live,
            device_id,
        })
    }
}

impl Drop for Active {
    fn drop(&mut self) {
        self.live.store(false, Ordering::Release);
        {
            let mut active = lock(&self.host.active_devices);
            if let Some(count) = active.get_mut(&self.device_id) {
                *count = count.saturating_sub(1);
                if *count == 0 {
                    active.remove(&self.device_id);
                }
            }
        }
        self.host.listeners.fetch_sub(1, Ordering::AcqRel);
        self.host.session_ended.notify_one();
        self.host.wake.notify_one();
        self.host.audio_wake.notify_one();
        self.host.media_wake.notify_one();
        self.host.emit_view();
    }
}

fn sanitize_action_error(err: &anyhow::Error) -> String {
    let raw = err.to_string();
    let mut clean = String::with_capacity(raw.len().min(120));
    let mut last_space = true;
    for ch in raw.chars() {
        let mapped = if ch.is_control() { ' ' } else { ch };
        if mapped.is_whitespace() {
            if !last_space {
                clean.push(' ');
                last_space = true;
            }
        } else {
            clean.push(mapped);
            last_space = false;
        }
    }
    let trimmed = clean.trim();
    let stripped = trimmed
        .rsplit_once(" (os error ")
        .map(|(head, _)| head.trim())
        .unwrap_or(trimmed);
    if stripped.is_empty() || stripped.contains(":\\") || stripped.starts_with("\\\\") {
        return "Action failed".into();
    }
    if stripped.chars().count() > 120 {
        let mut truncated: String = stripped.chars().take(119).collect();
        while truncated.ends_with(' ') {
            truncated.pop();
        }
        truncated.push('…');
        truncated
    } else {
        stripped.to_owned()
    }
}

fn hex_id(value: &str, len: usize) -> bool {
    value.len() == len
        && value
            .bytes()
            .all(|byte| byte.is_ascii_digit() || (b'a'..=b'f').contains(&byte))
}
