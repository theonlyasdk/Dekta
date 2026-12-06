use crate::{
    desktop,
    wire::{self, Action, Audio, Event, Inbound, NowPlaying, Pairing, Request, Stats},
};
use anyhow::{Context, Result, bail, ensure};
use base64::{Engine as _, engine::general_purpose::STANDARD};
use futures_util::{SinkExt, StreamExt};
use mdns_sd::{ServiceDaemon, ServiceInfo};
use rustls::pki_types::{PrivateKeyDer, PrivatePkcs8KeyDer};
use serde::{Deserialize, Serialize};
use sha2::{Digest, Sha256};
use std::{
    collections::{HashMap, HashSet},
    fs,
    net::{IpAddr, Ipv4Addr, TcpListener as StdListener},
    path::{Path, PathBuf},
    sync::{
        Arc, Mutex, MutexGuard,
        atomic::{AtomicBool, AtomicU64, AtomicUsize, Ordering},
    },
    time::{Duration, Instant, SystemTime, UNIX_EPOCH},
};
use subtle::ConstantTimeEq;
use tauri::{AppHandle, Emitter};
use tokio::{
    net::{TcpListener, TcpStream},
    sync::{Notify, Semaphore, broadcast, mpsc, oneshot, watch},
    time,
};
use tokio_rustls::{TlsAcceptor, server::TlsStream};
use tokio_tungstenite::{
    WebSocketStream,
    tungstenite::{
        Message, Utf8Bytes,
        handshake::server::{ErrorResponse, Request as Upgrade, Response},
        protocol::WebSocketConfig,
    },
};
use windows::{
    Win32::{
        Foundation::{HLOCAL, LocalFree},
        Security::Cryptography::{
            CRYPT_INTEGER_BLOB, CRYPTPROTECT_UI_FORBIDDEN, CryptProtectData, CryptUnprotectData,
        },
    },
    core::PWSTR,
};

const SERVICE: &str = "_dekta._tcp.local.";
const PAIRING_LIFETIME: Duration = Duration::from_secs(120);
const HANDSHAKE_LIMIT: Duration = Duration::from_secs(5);
type Socket = WebSocketStream<TlsStream<TcpStream>>;

#[derive(Clone, Deserialize, Serialize)]
struct Device {
    id: String,
    name: String,
    secret: String,
}

fn default_close_to_tray() -> bool {
    true
}

#[derive(Clone, Deserialize, Serialize)]
struct Config {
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

struct Invitation {
    id: String,
    token: String,
    usb_only: bool,
    until: Instant,
    candidate: Option<Candidate>,
}

struct Candidate {
    name: String,
    decision: oneshot::Sender<bool>,
}

struct Listener {
    abort: tauri::async_runtime::JoinHandle<()>,
    service: Option<ServiceDaemon>,
    fullname: String,
}

impl Listener {
    fn update_mdns(&mut self, id: &str, port: u16) {
        if let Some(service) = self.service.take() {
            let _ = service.unregister(&self.fullname);
            let _ = service.shutdown();
        }
        self.fullname = format!("{id}.{SERVICE}");
        self.service = register_mdns(id, port);
    }
}

impl Drop for Listener {
    fn drop(&mut self) {
        self.abort.abort();
        if let Some(service) = self.service.take() {
            let _ = service.unregister(&self.fullname);
            let _ = service.shutdown();
        }
    }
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

struct Identity {
    fingerprint: String,
    tls: TlsAcceptor,
    validity: Option<(i64, i64, String)>,
}

pub struct Host {
    config: Mutex<Config>,
    path: PathBuf,
    app: Mutex<Option<AppHandle>>,
    identity: Mutex<Identity>,
    paused: AtomicBool,
    pause_epoch: AtomicU64,
    startup: AtomicBool,
    invitation: Mutex<Option<Invitation>>,
    listener: Mutex<Option<Listener>>,
    configure_lock: Mutex<()>,
    snapshot: Mutex<Snapshot>,
    events: broadcast::Sender<Arc<Broadcast>>,
    permissions: watch::Sender<u64>,
    active_devices: Mutex<HashMap<String, usize>>,
    pub listeners: AtomicUsize,
    pub wake: Notify,
    pub media_wake: Notify,
    connections: Arc<Semaphore>,
}

struct ActionJob {
    id: String,
    action: Action,
    acknowledge: bool,
    pause_epoch: u64,
}

fn lock<T>(mutex: &Mutex<T>) -> MutexGuard<'_, T> {
    mutex
        .lock()
        .unwrap_or_else(std::sync::PoisonError::into_inner)
}

fn random_hex<const N: usize>() -> Result<String> {
    let mut bytes = [0; N];
    getrandom::fill(&mut bytes).map_err(|error| anyhow::anyhow!("{error}"))?;
    Ok(hex::encode(bytes))
}

fn digest(bytes: &[u8]) -> String {
    hex::encode(Sha256::digest(bytes))
}

const PROTECTED_KEY_PREFIX: &str = "dpapi:";

/// Encrypts the TLS private key for the current Windows user with DPAPI, so
/// host.json on its own is not enough to impersonate the host.
fn protect_key(key: &str) -> Result<String> {
    let input = CRYPT_INTEGER_BLOB {
        cbData: u32::try_from(key.len())?,
        pbData: key.as_ptr() as *mut u8,
    };
    let mut output = CRYPT_INTEGER_BLOB::default();
    unsafe {
        CryptProtectData(
            &input,
            None,
            None,
            None,
            None,
            CRYPTPROTECT_UI_FORBIDDEN,
            &mut output,
        )
        .context("Could not protect host key")?;
        Ok(format!(
            "{PROTECTED_KEY_PREFIX}{}",
            STANDARD.encode(blob_bytes(&output))
        ))
    }
}

/// Returns the plain hex key. Settings saved before DPAPI protection are plain
/// hex already and are returned unchanged so they can be migrated by the caller.
fn unprotect_key(stored: &str) -> Result<String> {
    let Some(encoded) = stored.strip_prefix(PROTECTED_KEY_PREFIX) else {
        return Ok(stored.to_owned());
    };
    let protected = STANDARD
        .decode(encoded)
        .context("Invalid protected host key")?;
    let input = CRYPT_INTEGER_BLOB {
        cbData: u32::try_from(protected.len())?,
        pbData: protected.as_ptr() as *mut u8,
    };
    let mut output = CRYPT_INTEGER_BLOB::default();
    unsafe {
        CryptUnprotectData(
            &input,
            None::<*mut PWSTR>,
            None,
            None,
            None,
            CRYPTPROTECT_UI_FORBIDDEN,
            &mut output,
        )
        .context("Could not unprotect host key")?;
        String::from_utf8(blob_bytes(&output)).context("Invalid host key")
    }
}

/// Copies a DPAPI output blob and releases the LocalAlloc memory behind it.
unsafe fn blob_bytes(blob: &CRYPT_INTEGER_BLOB) -> Vec<u8> {
    let bytes = unsafe { std::slice::from_raw_parts(blob.pbData, blob.cbData as usize) }.to_vec();
    unsafe {
        let _ = LocalFree(Some(HLOCAL(blob.pbData as *mut core::ffi::c_void)));
    }
    bytes
}

fn save(path: &Path, config: &Config) -> Result<()> {
    let temp = path.with_extension("tmp");
    fs::write(&temp, serde_json::to_vec(config)?).context("Could not save settings")?;
    fs::rename(temp, path).context("Could not replace settings")
}

fn is_lan(ip: Ipv4Addr) -> bool {
    ip.is_private() || ip.is_link_local() || ip.is_loopback()
}

fn addresses() -> Vec<Ipv4Addr> {
    let primary = local_ip_address::local_ip().ok();
    let mut addresses = local_ip_address::list_afinet_netifas()
        .unwrap_or_default()
        .into_iter()
        .filter_map(|(_, address)| match address {
            IpAddr::V4(ip) if is_lan(ip) && !ip.is_loopback() => Some(ip),
            _ => None,
        })
        .collect::<Vec<_>>();
    addresses.sort_unstable();
    addresses.dedup();
    addresses.sort_by_key(|ip| Some(IpAddr::V4(*ip)) != primary);
    addresses.truncate(12);
    addresses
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
        let key_hex = unprotect_key(&config.key)?;
        if !config.key.starts_with(PROTECTED_KEY_PREFIX) {
            config.key = protect_key(&key_hex)?;
            save(&path, &config)?;
        }
        let der = hex::decode(&config.certificate)?;
        let identity = build_identity(&der, &key_hex)?;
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
            active_devices: Mutex::new(HashMap::new()),
            listeners: AtomicUsize::new(0),
            wake: Notify::new(),
            media_wake: Notify::new(),
            connections: Arc::new(Semaphore::new(32)),
        });
        if let Ok(socket) = bind(port) {
            *lock(&host.listener) = Some(host.start_listener(socket, port));
        }
        desktop::start_telemetry(host.clone());
        Ok(host)
    }

    pub fn set_app(&self, app: AppHandle) {
        *lock(&self.app) = Some(app);
    }

    pub fn emit_view(&self) {
        let app = lock(&self.app).clone();
        if let Some(app) = app {
            let _ = app.emit("host-view", self.view());
        }
    }

    pub fn regenerate_identity(self: &Arc<Self>) -> Result<()> {
        let _guard = lock(&self.configure_lock);
        let generated = rcgen::generate_simple_self_signed(vec!["dekta.local".into()])?;
        let der = generated.cert.der().to_vec();
        let key_hex = hex::encode(generated.signing_key.serialize_der());
        let protected_key = protect_key(&key_hex)?;
        let new_id = random_hex::<16>()?;
        let new_identity = build_identity(&der, &key_hex)?;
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

    fn start_listener(self: &Arc<Self>, socket: StdListener, port: u16) -> Listener {
        let id = lock(&self.config).id.clone();
        let instance = format!("{id}.{SERVICE}");
        let service = register_mdns(&id, port);
        let host = self.clone();
        let abort = tauri::async_runtime::spawn(async move {
            let Ok(listener) = TcpListener::from_std(socket) else {
                return;
            };
            loop {
                match listener.accept().await {
                    Ok((stream, addr)) => {
                        if !matches!(addr.ip(), IpAddr::V4(ip) if is_lan(ip))
                            || !matches!(stream.local_addr().map(|addr| addr.ip()), Ok(IpAddr::V4(ip)) if is_lan(ip))
                        {
                            continue;
                        }
                        if let Ok(permit) = host.connections.clone().try_acquire_owned() {
                            let host = host.clone();
                            tokio::spawn(async move {
                                let _permit = permit;
                                let _ = host.connect(stream).await;
                            });
                        }
                    }
                    Err(_) => time::sleep(Duration::from_millis(100)).await,
                }
            }
        });
        Listener {
            abort,
            service,
            fullname: instance,
        }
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
        let socket = change_port.then(|| bind(port)).transpose()?;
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

    fn update_config(&self, update: impl FnOnce(&mut Config) -> Result<()>) -> Result<()> {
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
            let (status, expires, days) = cert_status_at(identity.validity.as_ref(), now);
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

    pub fn new_pairing(&self, usb_port: Option<u16>) -> Result<String> {
        let listener = lock(&self.listener);
        ensure!(listener.is_some(), "Port unavailable");
        let id = random_hex::<16>()?;
        let token = random_hex::<32>()?;
        let fingerprint = lock(&self.identity).fingerprint.clone();
        let config = lock(&self.config);
        ensure!(
            usb_port.is_none_or(|port| port == config.port),
            "Port changed. Try again."
        );
        let usb_only = usb_port.is_some();
        let pairing = serde_json::to_string(&Pairing {
            v: wire::VERSION,
            kind: "pairing",
            host_id: &config.id,
            addresses: if usb_only { Vec::new() } else { addresses() },
            transport: usb_only.then_some("usb"),
            port: config.port,
            fingerprint: &fingerprint,
            device_id: &id,
            token: &token,
        })?;
        drop(config);
        drop(listener);
        *lock(&self.invitation) = Some(Invitation {
            id,
            token,
            usb_only,
            until: Instant::now() + PAIRING_LIFETIME,
            candidate: None,
        });
        self.emit_view();
        Ok(pairing)
    }

    pub fn decide(&self, id: &str, allow: bool) -> Result<()> {
        let mut invitation = lock(&self.invitation);
        let current = invitation.as_ref().context("Pairing expired")?;
        ensure!(
            current.id == id && current.until > Instant::now(),
            "Pairing expired"
        );
        let candidate = current.candidate.as_ref().context("No pairing request")?;
        if allow {
            ensure!(!candidate.decision.is_closed(), "Phone disconnected");
            self.update_config(|config| {
                config.devices.push(Device {
                    id: id.into(),
                    name: candidate.name.clone(),
                    secret: digest(current.token.as_bytes()),
                });
                Ok(())
            })?;
        }
        if let Some(candidate) = invitation.take().and_then(|item| item.candidate) {
            let _ = candidate.decision.send(allow);
        }
        drop(invitation);
        self.emit_view();
        Ok(())
    }

    pub fn rename(&self, id: &str, name: &str) -> Result<()> {
        let name = name.trim();
        ensure!(
            !name.is_empty() && name.chars().count() <= 48,
            "Use 1–48 characters"
        );
        self.update_config(|config| {
            config
                .devices
                .iter_mut()
                .find(|device| device.id == id)
                .context("Device unavailable")?
                .name = name.into();
            Ok(())
        })?;
        self.emit_view();
        Ok(())
    }

    pub fn revoke(&self, id: &str) -> Result<()> {
        self.update_config(|config| {
            config.devices.retain(|device| device.id != id);
            Ok(())
        })?;
        self.permissions
            .send_modify(|current| *current = current.wrapping_add(1));
        self.emit_view();
        Ok(())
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
                snapshot.stats = value.clone();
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
            Event::Stats(state.stats.clone()),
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

    fn request_pairing(
        &self,
        id: &str,
        token: &str,
        name: String,
        loopback: bool,
    ) -> Option<(oneshot::Receiver<bool>, Instant)> {
        let mut invitation = lock(&self.invitation);
        let current = invitation.as_mut()?;
        if current.until <= Instant::now()
            || (current.usb_only && !loopback)
            || current.id != id
            || !bool::from(current.token.as_bytes().ct_eq(token.as_bytes()))
        {
            return None;
        }
        if current
            .candidate
            .as_ref()
            .is_some_and(|candidate| !candidate.decision.is_closed())
        {
            return None;
        }
        let until = current.until;
        let (decision, response) = oneshot::channel();
        current.candidate = Some(Candidate { name, decision });
        drop(invitation);
        self.emit_view();
        Some((response, until))
    }

    fn clear_candidate(&self, id: &str) {
        let mut invitation = lock(&self.invitation);
        if invitation.as_ref().is_some_and(|item| item.id == id) {
            invitation.take();
            drop(invitation);
            self.emit_view();
        }
    }

    async fn connect(self: Arc<Self>, stream: TcpStream) -> Result<()> {
        let loopback = stream.peer_addr()?.ip().is_loopback();
        stream.set_nodelay(true)?;
        let tls_acceptor = lock(&self.identity).tls.clone();
        let mut socket: Socket = time::timeout(HANDSHAKE_LIMIT, async {
            let tls = tls_acceptor.accept(stream).await?;
            let config = WebSocketConfig::default()
                .max_message_size(Some(wire::MAX_MESSAGE))
                .max_frame_size(Some(wire::MAX_MESSAGE));
            let socket = tokio_tungstenite::accept_hdr_async_with_config(
                tls,
                |request: &Upgrade, response: Response| {
                    if request.uri().path() == "/deck" {
                        Ok(response)
                    } else {
                        let mut response = ErrorResponse::new(None);
                        *response.status_mut() = tauri::http::StatusCode::NOT_FOUND;
                        Err(response)
                    }
                },
                Some(config),
            )
            .await?;
            Ok::<_, anyhow::Error>(socket)
        })
        .await??;

        let message = time::timeout(HANDSHAKE_LIMIT, socket.next()).await?;
        let Some(Ok(Message::Text(message))) = message else {
            bail!("Missing hello")
        };
        let request = serde_json::from_str::<Inbound>(&message).ok();
        let Some(Inbound {
            v: wire::VERSION,
            message:
                Request::Hello {
                    device_id,
                    token,
                    name,
                },
        }) = request
        else {
            return deny(&mut socket, "bad_message", "Invalid hello").await;
        };
        let name = name.trim().to_owned();
        if !hex_id(&device_id, 32)
            || !hex_id(&token, 64)
            || name.is_empty()
            || name.chars().count() > 48
            || name.chars().any(char::is_control)
        {
            return deny(&mut socket, "bad_message", "Invalid device").await;
        }
        if !self.registered(&device_id, Some(&digest(token.as_bytes()))) {
            let Some((response, until)) = self.request_pairing(&device_id, &token, name, loopback)
            else {
                return deny(&mut socket, "unauthorized", "Pair again").await;
            };
            send(&mut socket, Event::PairingPending).await?;
            let mut response = std::pin::pin!(time::timeout_at(until.into(), response));
            let decision = loop {
                tokio::select! {
                    decision = &mut response => break decision,
                    incoming = socket.next() => match incoming {
                        Some(Ok(Message::Ping(_) | Message::Pong(_))) => {
                            time::timeout(Duration::from_secs(3), socket.flush()).await??;
                        }
                        _ => {
                            self.clear_candidate(&device_id);
                            return Ok(());
                        }
                    },
                }
            };
            match decision {
                Ok(Ok(true)) => {}
                Ok(Ok(false)) => {
                    return deny(&mut socket, "pairing_denied", "Pairing denied").await;
                }
                _ => {
                    self.clear_candidate(&device_id);
                    return deny(&mut socket, "pairing_expired", "Pairing expired").await;
                }
            }
        }
        let mut permissions = self.permissions.subscribe();
        if !self.registered(&device_id, None) {
            return deny(&mut socket, "revoked", "Device revoked").await;
        }
        let host_id = lock(&self.config).id.clone();
        let mut events = self.events.subscribe();
        let live = Arc::new(AtomicBool::new(true));
        let _session = Active::new(self.clone(), live.clone(), device_id.clone());
        send(&mut socket, Event::Welcome { host_id }).await?;
        for event in self.snapshot() {
            send(&mut socket, event).await?;
        }

        let (errors, mut output) = mpsc::channel(32);
        let (actions, mut work) = mpsc::channel::<ActionJob>(32);
        let host = self.clone();
        let auth = device_id.clone();
        let enabled = live.clone();
        let feedback = errors.clone();
        tokio::spawn(async move {
            while let Some(job) = work.recv().await {
                if !enabled.load(Ordering::Acquire) {
                    break;
                }
                host.execute(&auth, &enabled, &feedback, job).await;
            }
        });
        let running_sequences = Arc::new(Semaphore::new(4));
        let mut pressed = HashSet::new();
        let mut quota = 80.0_f64;
        let mut last = Instant::now();
        let mut ping = time::interval(Duration::from_secs(10));
        ping.tick().await;
        let mut last_message = Instant::now();
        loop {
            tokio::select! {
                changed = permissions.changed() => {
                    if changed.is_err() { return Ok(()); }
                    if !self.registered(&device_id, None) { return deny(&mut socket, "revoked", "Device revoked").await; }
                }
                _ = ping.tick() => {
                    if last_message.elapsed() >= Duration::from_secs(30) { return Ok(()); }
                    time::timeout(Duration::from_secs(3), socket.send(Message::Ping(Vec::new().into()))).await??;
                }
                event = events.recv() => match event {
                    Ok(message) => send_text(&mut socket, message.text.clone()).await?,
                    Err(broadcast::error::RecvError::Lagged(_)) => {
                        for event in self.snapshot() { send(&mut socket, event).await?; }
                    }
                    Err(broadcast::error::RecvError::Closed) => return Ok(()),
                },
                Some(event) = output.recv() => send(&mut socket, event).await?,
                incoming = socket.next() => {
                    let Some(Ok(incoming)) = incoming else { return Ok(()) };
                    last_message = Instant::now();
                    let elapsed = last.elapsed().as_secs_f64();
                    last = Instant::now();
                    quota = (quota + 50.0 * elapsed).min(80.0);
                    if quota < 1.0 { return deny(&mut socket, "rate_limit", "Too many messages").await; }
                    quota -= 1.0;
                    let message = match incoming {
                        Message::Text(message) => message,
                        Message::Close(_) => return Ok(()),
                        Message::Ping(_) => {
                            time::timeout(Duration::from_secs(3), socket.flush()).await??;
                            continue;
                        }
                        Message::Pong(_) => continue,
                        _ => { send(&mut socket, error("bad_message", "Invalid message", None)).await?; continue; }
                    };
                    let Ok(Inbound { v: wire::VERSION, message }) = serde_json::from_str::<Inbound>(&message) else {
                        send(&mut socket, error("bad_message", "Invalid message", None)).await?;
                        continue;
                    };
                    let (id, action, acknowledge) = match message {
                        Request::RequestState => {
                            self.wake.notify_one();
                            self.media_wake.notify_one();
                            for event in self.snapshot() { send(&mut socket, event).await?; }
                            continue;
                        }
                        Request::Release { id } if wire::valid_id(&id) => { pressed.remove(&id); continue; }
                        Request::Press { id, action } if wire::valid_id(&id) && action.validate(false) => {
                            if pressed.contains(&id) { continue; }
                            if pressed.len() >= 128 {
                                send(&mut socket, error("busy", "Too many active presses", Some(id))).await?;
                                continue;
                            }
                            pressed.insert(id.clone());
                            (id, action, true)
                        }
                        Request::Slider { id, mut action, value } if wire::valid_id(&id) => {
                            if !action.slider(value) {
                                send(&mut socket, error("invalid_action", "Invalid fader action", Some(id))).await?;
                                continue;
                            }
                            (id, action, false)
                        }
                        Request::Press { id, .. } | Request::Slider { id, .. } | Request::Release { id } => {
                            send(&mut socket, error("invalid_action", "Invalid action", wire::valid_id(&id).then_some(id))).await?;
                            continue;
                        }
                        Request::Hello { .. } => {
                            send(&mut socket, error("bad_message", "Already connected", None)).await?;
                            continue;
                        }
                    };
                    let pause_epoch = self.pause_epoch.load(Ordering::Acquire);
                    if self.paused.load(Ordering::Acquire) {
                        send(&mut socket, error("paused", "Host paused", Some(id))).await?;
                        continue;
                    }
                    let job = ActionJob { id, action, acknowledge, pause_epoch };
                    if let Action::Sequence { .. } = job.action {
                        let Ok(permit) = running_sequences.clone().try_acquire_owned() else {
                            send(&mut socket, error("busy", "Too many sequences", Some(job.id))).await?;
                            continue;
                        };
                        let (host, device_id, live, errors) = (self.clone(), device_id.clone(), live.clone(), errors.clone());
                        tokio::spawn(async move {
                            let _permit = permit;
                            host.execute(&device_id, &live, &errors, job).await;
                        });
                    } else if let Err(failure) = actions.try_send(job) {
                        send(&mut socket, error("busy", "Host busy", Some(failure.into_inner().id))).await?;
                    }
                }
            }
        }
    }

    async fn execute(
        self: &Arc<Self>,
        device: &str,
        live: &Arc<AtomicBool>,
        feedback: &mpsc::Sender<Event>,
        job: ActionJob,
    ) {
        let ActionJob {
            id,
            action,
            acknowledge,
            pause_epoch,
        } = job;
        let steps = match action {
            Action::Sequence { steps } => steps,
            action => vec![action],
        };
        for action in steps {
            let result = if let Action::Delay { ms } = action {
                time::sleep(Duration::from_millis(ms.into())).await;
                self.can_act(device, live, pause_epoch)
            } else {
                let host = self.clone();
                let device = device.to_owned();
                let live = live.clone();
                tokio::task::spawn_blocking(move || {
                    host.can_act(&device, &live, pause_epoch)?;
                    desktop::run(action)
                        .map_err(|err| ("action_failed", sanitize_action_error(&err)))
                })
                .await
                .unwrap_or_else(|_| Err(("action_failed", "Action failed".into())))
            };
            if let Err((code, message)) = result {
                let _ = feedback.try_send(error(code, message, Some(id)));
                return;
            }
        }
        if acknowledge {
            let _ = feedback.try_send(Event::ActionApplied { id });
        }
        self.wake.notify_one();
    }

    fn can_act(
        &self,
        device: &str,
        live: &AtomicBool,
        pause_epoch: u64,
    ) -> std::result::Result<(), (&'static str, String)> {
        if !live.load(Ordering::Acquire) || !self.registered(device, None) {
            Err(("revoked", "Device disconnected".into()))
        } else if self.paused.load(Ordering::Acquire)
            || self.pause_epoch.load(Ordering::Acquire) != pause_epoch
        {
            Err(("paused", "Host paused".into()))
        } else {
            Ok(())
        }
    }
}

struct Active {
    host: Arc<Host>,
    live: Arc<AtomicBool>,
    device_id: String,
}

impl Active {
    fn new(host: Arc<Host>, live: Arc<AtomicBool>, device_id: String) -> Self {
        {
            let mut active = lock(&host.active_devices);
            *active.entry(device_id.clone()).or_default() += 1;
        }
        host.listeners.fetch_add(1, Ordering::AcqRel);
        host.wake.notify_one();
        host.media_wake.notify_one();
        host.emit_view();
        Self {
            host,
            live,
            device_id,
        }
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
        self.host.wake.notify_one();
        self.host.media_wake.notify_one();
        self.host.emit_view();
    }
}

fn register_mdns(id: &str, port: u16) -> Option<ServiceDaemon> {
    ServiceDaemon::new().ok().and_then(|daemon| {
        let info = ServiceInfo::new(
            SERVICE,
            id,
            &format!("{id}.local."),
            &[] as &[IpAddr],
            port,
            &[("id", id), ("v", "1")][..],
        )
        .ok()?
        .enable_addr_auto();
        daemon.register(info).ok()?;
        Some(daemon)
    })
}

fn build_identity(der: &[u8], key_hex: &str) -> Result<Identity> {
    let fingerprint = digest(der);
    let key = PrivateKeyDer::Pkcs8(PrivatePkcs8KeyDer::from(hex::decode(key_hex)?));
    let tls = rustls::ServerConfig::builder_with_provider(Arc::new(
        rustls::crypto::ring::default_provider(),
    ))
    .with_safe_default_protocol_versions()?
    .with_no_client_auth()
    .with_single_cert(vec![der.to_vec().into()], key)?;
    Ok(Identity {
        fingerprint,
        tls: TlsAcceptor::from(Arc::new(tls)),
        validity: parse_cert_validity(der),
    })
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

fn read_tlv(input: &[u8]) -> Option<(u8, &[u8], &[u8])> {
    let (&tag, rest) = input.split_first()?;
    if tag & 0x1F == 0x1F {
        return None;
    }
    let (&len_byte, mut rest) = rest.split_first()?;
    let len = if len_byte < 0x80 {
        len_byte as usize
    } else {
        let count = (len_byte & 0x7F) as usize;
        if count == 0 || count > 4 || rest.len() < count {
            return None;
        }
        let mut len = 0usize;
        for &b in &rest[..count] {
            len = (len << 8) | (b as usize);
        }
        rest = &rest[count..];
        len
    };
    if rest.len() < len {
        return None;
    }
    let (value, tail) = rest.split_at(len);
    Some((tag, value, tail))
}

fn days_in_month(year: i64, month: i64) -> i64 {
    match month {
        1 | 3 | 5 | 7 | 8 | 10 | 12 => 31,
        4 | 6 | 9 | 11 => 30,
        2 => {
            let leap = (year % 4 == 0 && year % 100 != 0) || year % 400 == 0;
            if leap { 29 } else { 28 }
        }
        _ => 0,
    }
}

fn days_from_civil(y: i64, m: i64, d: i64) -> i64 {
    let y = y - if m <= 2 { 1 } else { 0 };
    let era = y.div_euclid(400);
    let yoe = y.rem_euclid(400);
    let doy = (153 * (m + if m > 2 { -3 } else { 9 }) + 2) / 5 + d - 1;
    let doe = yoe * 365 + yoe / 4 - yoe / 100 + doy;
    era * 146_097 + doe - 719_468
}

fn parse_digits(bytes: &[u8]) -> Option<i64> {
    let text = std::str::from_utf8(bytes).ok()?;
    if !text.bytes().all(|b| b.is_ascii_digit()) {
        return None;
    }
    text.parse().ok()
}

fn parse_der_time(tag: u8, bytes: &[u8]) -> Option<(i64, String)> {
    let (year, rest) = match tag {
        0x17 if bytes.len() == 13 && bytes[12] == b'Z' => {
            let yy = parse_digits(&bytes[..2])?;
            let year = if yy >= 50 { 1900 + yy } else { 2000 + yy };
            (year, &bytes[2..12])
        }
        0x18 if bytes.len() == 15 && bytes[14] == b'Z' => {
            (parse_digits(&bytes[..4])?, &bytes[4..14])
        }
        _ => return None,
    };
    let month = parse_digits(&rest[0..2])?;
    let day = parse_digits(&rest[2..4])?;
    let hour = parse_digits(&rest[4..6])?;
    let minute = parse_digits(&rest[6..8])?;
    let second = parse_digits(&rest[8..10])?;
    if !(1..=12).contains(&month)
        || !(1..=days_in_month(year, month)).contains(&day)
        || !(0..=23).contains(&hour)
        || !(0..=59).contains(&minute)
        || !(0..=60).contains(&second)
    {
        return None;
    }
    let secs = days_from_civil(year, month, day) * 86_400
        + hour * 3_600
        + minute * 60
        + second.min(59);
    Some((secs, format!("{year:04}-{month:02}-{day:02}")))
}

fn parse_cert_validity(der: &[u8]) -> Option<(i64, i64, String)> {
    let (tag, cert_seq, _) = read_tlv(der)?;
    if tag != 0x30 {
        return None;
    }
    let (tag, mut tbs, _) = read_tlv(cert_seq)?;
    if tag != 0x30 {
        return None;
    }
    let (first_tag, _, rest) = read_tlv(tbs)?;
    tbs = if first_tag == 0xA0 {
        // Explicit [0] version present; next field is serialNumber.
        let (serial_tag, _, rest) = read_tlv(rest)?;
        if serial_tag != 0x02 {
            return None;
        }
        rest
    } else if first_tag == 0x02 {
        rest
    } else {
        return None;
    };
    // Skip signature AlgorithmIdentifier and issuer Name.
    let (sig_tag, _, tbs) = read_tlv(tbs)?;
    if sig_tag != 0x30 {
        return None;
    }
    let (issuer_tag, _, tbs) = read_tlv(tbs)?;
    if issuer_tag != 0x30 {
        return None;
    }
    let (val_tag, validity, _) = read_tlv(tbs)?;
    if val_tag != 0x30 {
        return None;
    }
    let (nb_tag, nb_bytes, validity) = read_tlv(validity)?;
    let (na_tag, na_bytes, _) = read_tlv(validity)?;
    let (not_before, _) = parse_der_time(nb_tag, nb_bytes)?;
    let (not_after, expires) = parse_der_time(na_tag, na_bytes)?;
    Some((not_before, not_after, expires))
}

fn cert_status_at(
    validity: Option<&(i64, i64, String)>,
    now: i64,
) -> (CertStatus, Option<String>, Option<i64>) {
    let Some((not_before, not_after, expires)) = validity else {
        return (CertStatus::Invalid, None, None);
    };
    let remaining_secs = not_after.saturating_sub(now);
    let days = remaining_secs.div_euclid(86_400);
    let status = if now < *not_before || now >= *not_after {
        CertStatus::Expired
    } else if remaining_secs <= 30 * 86_400 {
        CertStatus::Expiring
    } else {
        CertStatus::Valid
    };
    (status, Some(expires.clone()), Some(days))
}

fn bind(port: u16) -> Result<StdListener> {
    let socket = StdListener::bind((Ipv4Addr::UNSPECIFIED, port)).context("Port unavailable")?;
    socket.set_nonblocking(true)?;
    Ok(socket)
}

fn hex_id(value: &str, len: usize) -> bool {
    value.len() == len
        && value
            .bytes()
            .all(|byte| byte.is_ascii_digit() || (b'a'..=b'f').contains(&byte))
}

fn error(code: &'static str, message: impl Into<String>, id: Option<String>) -> Event {
    Event::Error {
        code,
        message: message.into(),
        id,
    }
}

async fn send(socket: &mut Socket, event: Event) -> Result<()> {
    send_text(socket, event.json().into()).await
}

async fn send_text(socket: &mut Socket, text: Utf8Bytes) -> Result<()> {
    time::timeout(Duration::from_secs(3), socket.send(Message::Text(text))).await??;
    Ok(())
}

async fn deny(socket: &mut Socket, code: &'static str, message: &'static str) -> Result<()> {
    send(socket, error(code, message, None)).await?;
    let _ = time::timeout(Duration::from_secs(1), socket.close(None)).await;
    Ok(())
}

#[cfg(test)]
mod tests {
    use super::*;
    use rustls::pki_types::ServerName;
    use serde_json::{Value, json};
    use tokio_rustls::{TlsConnector, client::TlsStream};

    type Phone = WebSocketStream<TlsStream<TcpStream>>;

    async fn phone(port: u16, certificate: Option<Vec<u8>>) -> Result<Phone> {
        let mut roots = rustls::RootCertStore::empty();
        if let Some(der) = certificate {
            roots.add(der.into())?;
        }
        let config = rustls::ClientConfig::builder_with_provider(Arc::new(
            rustls::crypto::ring::default_provider(),
        ))
        .with_safe_default_protocol_versions()?
        .with_root_certificates(roots)
        .with_no_client_auth();
        let tcp = TcpStream::connect((Ipv4Addr::LOCALHOST, port)).await?;
        tcp.set_nodelay(true)?;
        let tls = TlsConnector::from(Arc::new(config))
            .connect(ServerName::try_from("dekta.local")?, tcp)
            .await?;
        Ok(
            tokio_tungstenite::client_async(format!("wss://127.0.0.1:{port}/deck"), tls)
                .await?
                .0,
        )
    }

    async fn request(phone: &mut Phone, value: Value) -> Result<()> {
        phone.send(Message::Text(value.to_string().into())).await?;
        Ok(())
    }

    async fn receive(phone: &mut Phone, kind: &str) -> Result<Value> {
        time::timeout(Duration::from_secs(4), async {
            while let Some(message) = phone.next().await {
                if let Message::Text(value) = message? {
                    let value: Value = serde_json::from_str(&value)?;
                    ensure!(value["v"] == wire::VERSION);
                    if value["type"] == kind {
                        return Ok(value);
                    }
                }
            }
            bail!("Missing {kind}");
        })
        .await?
    }

    #[test]
    fn authenticated_websocket_applies_actions_and_revokes_live_sessions() -> Result<()> {
        tauri::async_runtime::block_on(async {
            let dir = std::env::temp_dir().join(format!("dekta-test-{}", random_hex::<12>()?));
            let host = Host::open(dir.clone())?;
            let probe = bind(0)?;
            let port = probe.local_addr()?.port();
            drop(probe);
            host.configure(port, host.view().startup, host.view().close_to_tray)?;
            let certificate = hex::decode(&lock(&host.config).certificate)?;
            assert!(phone(port, None).await.is_err());

            let mut unpaired = phone(port, Some(certificate.clone())).await?;
            request(&mut unpaired, json!({
                "v":1, "type":"hello", "device_id":"0".repeat(32), "token":"0".repeat(64), "name":"Test"
            })).await?;
            assert_eq!(
                receive(&mut unpaired, "error").await?["code"],
                "unauthorized"
            );

            let qr: Value = serde_json::from_str(&host.new_pairing(Some(port))?)?;
            assert_eq!(qr["transport"], "usb");
            assert_eq!(qr["addresses"], json!([]));
            assert_eq!(qr["fingerprint"], digest(&certificate));
            let id = qr["device_id"].as_str().context("device ID")?;
            assert!(
                host.request_pairing(id, qr["token"].as_str().unwrap(), "Test".into(), false)
                    .is_none()
            );
            let hello = json!({"v":1, "type":"hello", "device_id": id, "token":qr["token"], "name":"Test phone"});
            let mut paired = phone(port, Some(certificate.clone())).await?;
            request(&mut paired, hello.clone()).await?;
            receive(&mut paired, "pairing_pending").await?;
            paired.send(Message::Ping(vec![1].into())).await?;
            assert!(matches!(
                time::timeout(HANDSHAKE_LIMIT, paired.next()).await?,
                Some(Ok(Message::Pong(_)))
            ));
            host.decide(id, true)?;
            assert_eq!(
                receive(&mut paired, "welcome").await?["host_id"],
                qr["host_id"]
            );
            receive(&mut paired, "state").await?;
            receive(&mut paired, "stats").await?;

            let press =
                json!({"v":1, "type":"press", "id":"tap", "action":{"kind":"text", "text":""}});
            let release = json!({"v":1, "type":"release", "id":"tap"});
            let started = Instant::now();
            request(&mut paired, press.clone()).await?;
            request(&mut paired, release.clone()).await?;
            assert_eq!(receive(&mut paired, "action_applied").await?["id"], "tap");
            eprintln!("Local action round trip: {:?}", started.elapsed());

            assert!(host.toggle_pause());
            request(&mut paired, press).await?;
            request(&mut paired, release).await?;
            assert_eq!(receive(&mut paired, "error").await?["code"], "paused");
            assert!(!host.toggle_pause());
            host.revoke(id)?;
            assert_eq!(receive(&mut paired, "error").await?["code"], "revoked");

            let mut reconnect = phone(port, Some(certificate)).await?;
            request(&mut reconnect, hello).await?;
            assert_eq!(
                receive(&mut reconnect, "error").await?["code"],
                "unauthorized"
            );
            lock(&host.listener).take();
            fs::remove_file(dir.join("host.json"))?;
            fs::remove_dir(dir)?;
            Ok(())
        })
    }

    #[test]
    fn migrates_plaintext_key_to_dpapi_without_changing_identity() -> Result<()> {
        tauri::async_runtime::block_on(async {
            let dir = std::env::temp_dir().join(format!("dekta-test-key-{}", random_hex::<12>()?));
            fs::create_dir_all(&dir)?;
            let identity = rcgen::generate_simple_self_signed(vec!["dekta.local".into()])?;
            let legacy = Config {
                id: random_hex::<16>()?,
                certificate: hex::encode(identity.cert.der()),
                key: hex::encode(identity.signing_key.serialize_der()),
                devices: Vec::new(),
                port: wire::PORT,
                close_to_tray: true,
                tray_notice_shown: false,
            };
            fs::write(dir.join("host.json"), serde_json::to_vec(&legacy)?)?;
            let fingerprint = digest(&hex::decode(&legacy.certificate)?);

            let host = Host::open(dir.clone())?;
            assert_eq!(lock(&host.identity).fingerprint, fingerprint);
            let probe = bind(0)?;
            let port = probe.local_addr()?.port();
            drop(probe);
            host.configure(port, host.view().startup, host.view().close_to_tray)?;
            let qr: Value = serde_json::from_str(&host.new_pairing(None)?)?;
            assert_eq!(qr["fingerprint"], fingerprint);
            assert_eq!(qr["host_id"], legacy.id);

            let stored: Config = serde_json::from_slice(&fs::read(dir.join("host.json"))?)?;
            assert!(stored.key.starts_with(PROTECTED_KEY_PREFIX));
            assert_ne!(stored.key, legacy.key);
            assert!(!stored.key.contains(&legacy.key));
            assert_eq!(unprotect_key(&stored.key)?, legacy.key);

            drop(host);
            let reopened = Host::open(dir.clone())?;
            assert_eq!(lock(&reopened.identity).fingerprint, fingerprint);
            assert_eq!(lock(&reopened.config).id, legacy.id);
            assert_eq!(lock(&reopened.config).key, stored.key);
            drop(reopened);
            fs::remove_file(dir.join("host.json"))?;
            fs::remove_dir(dir)?;
            Ok(())
        })
    }

    #[test]
    fn tracks_online_status_preserves_action_errors_and_regenerates_identity() -> Result<()> {
        tauri::async_runtime::block_on(async {
            let dir = std::env::temp_dir().join(format!("dekta-test-polish-{}", random_hex::<12>()?));
            let host = Host::open(dir.clone())?;
            let probe = bind(0)?;
            let port = probe.local_addr()?.port();
            drop(probe);
            host.configure(port, host.view().startup, host.view().close_to_tray)?;

            let initial_view = host.view();
            assert_eq!(initial_view.cert_status, CertStatus::Valid);
            assert_eq!(initial_view.cert_expires.as_deref(), Some("4096-01-01"));

            let certificate = hex::decode(&lock(&host.config).certificate)?;
            let qr: Value = serde_json::from_str(&host.new_pairing(None)?)?;
            let id = qr["device_id"].as_str().context("device ID")?.to_owned();
            let hello = json!({"v":1, "type":"hello", "device_id": id, "token":qr["token"], "name":"Pixel"});
            let mut paired = phone(port, Some(certificate.clone())).await?;
            request(&mut paired, hello).await?;
            receive(&mut paired, "pairing_pending").await?;
            host.decide(&id, true)?;
            receive(&mut paired, "welcome").await?;

            // Wait briefly for Active registration if needed, then verify per-device online status.
            let online_view = host.view();
            assert_eq!(online_view.connected, 1);
            assert_eq!(online_view.devices.len(), 1);
            assert!(online_view.devices[0].online);

            // Verify actionable error message from desktop::run is preserved.
            request(
                &mut paired,
                json!({
                    "v":1,
                    "type":"press",
                    "id":"err1",
                    "action":{"kind":"app_volume","app":"definitely-not-running-app.exe","operation":"mute"}
                }),
            )
            .await?;
            request(&mut paired, json!({"v":1, "type":"release", "id":"err1"})).await?;
            let err = receive(&mut paired, "error").await?;
            assert_eq!(err["code"], "action_failed");
            assert_eq!(err["id"], "err1");
            assert_ne!(err["message"], "Action failed");
            assert!(
                err["message"].as_str().is_some_and(|m| !m.is_empty()),
                "expected descriptive action error, got {err}"
            );

            // Regenerating identity clears devices, rotates fingerprint/host_id, and revokes live phone.
            let old_fp = online_view.fingerprint;
            host.regenerate_identity()?;
            assert_eq!(receive(&mut paired, "error").await?["code"], "revoked");
            let after = host.view();
            assert_ne!(after.fingerprint, old_fp);
            assert!(after.devices.is_empty());
            assert_eq!(after.cert_status, CertStatus::Valid);

            lock(&host.listener).take();
            fs::remove_file(dir.join("host.json"))?;
            fs::remove_dir(dir)?;
            Ok(())
        })
    }

    #[test]
    fn parses_certificate_validity_states_and_sanitizes_errors() -> Result<()> {
        let mut expired_params = rcgen::CertificateParams::new(vec!["dekta.local".into()])?;
        expired_params.not_before = rcgen::date_time_ymd(2020, 1, 1);
        expired_params.not_after = rcgen::date_time_ymd(2025, 1, 1);
        let key = rcgen::KeyPair::generate()?;
        let expired_cert = expired_params.self_signed(&key)?;
        let parsed = parse_cert_validity(expired_cert.der());
        assert!(parsed.is_some());
        let now_2026 = days_from_civil(2026, 12, 6) * 86_400;
        let (status, expires, days) = cert_status_at(parsed.as_ref(), now_2026);
        assert_eq!(status, CertStatus::Expired);
        assert_eq!(expires.as_deref(), Some("2025-01-01"));
        assert!(days.unwrap_or(0) < 0);

        let now_2024_dec_20 = days_from_civil(2024, 12, 20) * 86_400;
        let (expiring_status, _, exp_days) = cert_status_at(parsed.as_ref(), now_2024_dec_20);
        assert_eq!(expiring_status, CertStatus::Expiring);
        assert_eq!(exp_days, Some(12));

        assert_eq!(
            sanitize_action_error(&anyhow::anyhow!("No active\n\taudio   session (os error 2)")),
            "No active audio session"
        );
        assert_eq!(
            sanitize_action_error(&anyhow::anyhow!("C:\\Users\\Alice\\secret.exe failed")),
            "Action failed"
        );
        assert_eq!(
            sanitize_action_error(&anyhow::anyhow!("   \n\t ")),
            "Action failed"
        );
        Ok(())
    }
}
