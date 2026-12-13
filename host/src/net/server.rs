use super::{
    ActionJob, Active, HeldGuard, Host, JobPhase, digest, hex_id, lock,
    mdns::{Listener, SERVICE, is_lan, register_mdns},
    sanitize_action_error,
};
use crate::{
    desktop,
    wire::{self, Action, Event, Inbound, Request},
};
use anyhow::{Context, Result, bail};
use futures_util::{SinkExt, StreamExt};
use std::{
    collections::{HashMap, VecDeque},
    net::{IpAddr, Ipv4Addr, TcpListener as StdListener},
    sync::{
        Arc, Mutex,
        atomic::{AtomicBool, Ordering},
    },
    time::{Duration, Instant},
};
use tokio::{
    net::{TcpListener, TcpStream},
    sync::{Semaphore, broadcast, mpsc},
    time,
};
use tokio_rustls::server::TlsStream;
use tokio_tungstenite::{
    WebSocketStream,
    tungstenite::{
        Message, Utf8Bytes,
        handshake::server::{ErrorResponse, Request as Upgrade, Response},
        protocol::WebSocketConfig,
    },
};

pub(super) const HANDSHAKE_LIMIT: Duration = Duration::from_secs(5);
type Socket = WebSocketStream<TlsStream<TcpStream>>;

pub(super) fn bind(port: u16) -> Result<StdListener> {
    let socket = StdListener::bind((Ipv4Addr::UNSPECIFIED, port)).context("Port unavailable")?;
    socket.set_nonblocking(true)?;
    Ok(socket)
}

impl Host {
    pub(super) fn start_listener(self: &Arc<Self>, socket: StdListener, port: u16) -> Listener {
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
        let mut closing = self.closing.subscribe();
        if !self.registered(&device_id, None) {
            return deny(&mut socket, "revoked", "Device revoked").await;
        }
        let host_id = lock(&self.config).id.clone();
        let mut events = self.events.subscribe();
        let live = Arc::new(AtomicBool::new(true));
        let Some(_session) = Active::new(self.clone(), live.clone(), device_id.clone()) else {
            return disconnect(&mut socket).await;
        };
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
            let mut pending = VecDeque::<ActionJob>::new();
            loop {
                let mut job = if let Some(queued) = pending.pop_front() {
                    queued
                } else {
                    match work.recv().await {
                        Some(next) => next,
                        None => break,
                    }
                };
                if !enabled.load(Ordering::Acquire) {
                    break;
                }
                if matches!(job.phase, JobPhase::Normal) && job.action.is_slider() {
                    while let Ok(next) = work.try_recv() {
                        pending.push_back(next);
                    }
                    let mut i = 0;
                    while i < pending.len() {
                        if pending[i].id == job.id
                            && matches!(pending[i].phase, JobPhase::Normal)
                            && pending[i].action.is_slider()
                        {
                            job = pending.remove(i).expect("queued slider");
                        } else {
                            i += 1;
                        }
                    }
                }
                host.execute(&auth, &enabled, &feedback, job).await;
            }
        });
        let running_sequences = Arc::new(Semaphore::new(4));
        let pressed = HeldGuard(Arc::new(Mutex::new(HashMap::new())));
        let mut quota = 80.0_f64;
        let mut last = Instant::now();
        let mut ping = time::interval(Duration::from_secs(10));
        ping.tick().await;
        let mut last_message = Instant::now();
        loop {
            tokio::select! {
                _ = async { let _ = closing.wait_for(|closing| *closing).await; } => {
                    live.store(false, Ordering::Release);
                    return disconnect(&mut socket).await;
                }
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
                    let (id, action, phase, acknowledge) = match message {
                        Request::RequestState => {
                            self.wake.notify_one();
                            self.audio_wake.notify_one();
                            self.media_wake.notify_one();
                            for event in self.snapshot() { send(&mut socket, event).await?; }
                            continue;
                        }
                        Request::Release { id } if wire::valid_id(&id) => {
                            let held = lock(&pressed.0).remove(&id);
                            if let Some(action) = held.filter(Action::is_holdable) {
                                (id, action, JobPhase::ReleaseHeld, false)
                            } else {
                                continue;
                            }
                        }
                        Request::Press { id, action } if wire::valid_id(&id) && action.validate(false) => {
                            let status = {
                                let mut map = lock(&pressed.0);
                                if map.contains_key(&id) {
                                    0
                                } else if map.len() >= 128 {
                                    1
                                } else {
                                    map.insert(id.clone(), action.clone());
                                    2
                                }
                            };
                            match status {
                                0 => continue,
                                1 => {
                                    send(&mut socket, error("busy", "Too many active presses", Some(id))).await?;
                                    continue;
                                }
                                _ => {}
                            }
                            let phase = if action.is_holdable() { JobPhase::PressHeld } else { JobPhase::Normal };
                            (id, action, phase, true)
                        }
                        Request::Slider { id, mut action, value } if wire::valid_id(&id) => {
                            if !action.slider(value) {
                                send(&mut socket, error("invalid_action", "Invalid fader action", Some(id))).await?;
                                continue;
                            }
                            (id, action, JobPhase::Normal, false)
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
                    if !matches!(phase, JobPhase::ReleaseHeld) && self.paused.load(Ordering::Acquire) {
                        send(&mut socket, error("paused", "Host paused", Some(id))).await?;
                        continue;
                    }
                    let job = ActionJob { id, action, phase, acknowledge, pause_epoch };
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
            phase,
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
                    if !matches!(phase, JobPhase::ReleaseHeld) {
                        host.can_act(&device, &live, pause_epoch)?;
                    }
                    let outcome = match phase {
                        JobPhase::Normal => desktop::run(action),
                        JobPhase::PressHeld => desktop::run_press(action),
                        JobPhase::ReleaseHeld => desktop::run_release(action),
                    };
                    outcome.map_err(|err| ("action_failed", sanitize_action_error(&err)))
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
        self.audio_wake.notify_one();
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

async fn disconnect(socket: &mut Socket) -> Result<()> {
    deny(socket, "host_disconnected", "PC host disconnected").await
}
