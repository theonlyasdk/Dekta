use super::Com;
use crate::{
    net::Host,
    wire::{Event, NowPlaying},
};
use anyhow::{Result, anyhow};
use base64::{Engine, engine::general_purpose::STANDARD};
use std::{
    sync::{Arc, Condvar, Mutex, atomic::Ordering},
    time::Duration,
};
use windows::{
    Foundation::TypedEventHandler,
    Media::Control::{
        CurrentSessionChangedEventArgs, GlobalSystemMediaTransportControlsSession,
        GlobalSystemMediaTransportControlsSessionManager,
        GlobalSystemMediaTransportControlsSessionPlaybackStatus, MediaPropertiesChangedEventArgs,
        PlaybackInfoChangedEventArgs, SessionsChangedEventArgs,
    },
    Storage::Streams::DataReader,
};

pub(super) fn seek_media(delta_secs: i64) -> Result<()> {
    let _com = Com::init()?;
    let manager = GlobalSystemMediaTransportControlsSessionManager::RequestAsync()?.join()?;
    let session = manager
        .GetCurrentSession()
        .map_err(|_| anyhow!("No active media session"))?;
    let timeline = session.GetTimelineProperties()?;
    let pos = timeline.Position()?.Duration;
    let start = timeline.StartTime()?.Duration;
    let end = timeline.EndTime()?.Duration;
    let delta_100ns = delta_secs.saturating_mul(10_000_000);
    let target = pos.saturating_add(delta_100ns).clamp(start, end.max(start));
    session.TryChangePlaybackPositionAsync(target)?.join()?;
    Ok(())
}

fn artwork(
    properties: &windows::Media::Control::GlobalSystemMediaTransportControlsSessionMediaProperties,
) -> Result<String> {
    let stream = properties.Thumbnail()?.OpenReadAsync()?.join()?;
    let size = stream.Size()?.min(2 * 1024 * 1024) as u32;
    let reader = DataReader::CreateDataReader(&stream.GetInputStreamAt(0)?)?;
    let count = reader.LoadAsync(size)?.join()?;
    let mut bytes = vec![0; count as usize];
    reader.ReadBytes(&mut bytes)?;
    let mut decoder = image::ImageReader::new(std::io::Cursor::new(bytes)).with_guessed_format()?;
    let mut limits = image::Limits::default();
    limits.max_image_width = Some(4096);
    limits.max_image_height = Some(4096);
    decoder.limits(limits);
    let art = decoder.decode()?.thumbnail(160, 160).to_rgb8();
    let mut jpeg = Vec::new();
    image::codecs::jpeg::JpegEncoder::new_with_quality(&mut jpeg, 82).encode_image(&art)?;
    Ok(STANDARD.encode(jpeg))
}

fn sample_media(
    manager: &GlobalSystemMediaTransportControlsSessionManager,
    last: &NowPlaying,
    last_source: &str,
) -> Result<(NowPlaying, String)> {
    let session = manager.GetCurrentSession()?;
    let source = session.SourceAppUserModelId()?.to_string();
    let properties = session.TryGetMediaPropertiesAsync()?.join()?;
    let title = properties.Title()?.to_string();
    let artist = properties.Artist()?.to_string();
    let playing = session.GetPlaybackInfo()?.PlaybackStatus()?
        == GlobalSystemMediaTransportControlsSessionPlaybackStatus::Playing;
    let art = if title == last.title
        && artist == last.artist
        && source == last_source
        && last.art.is_some()
    {
        last.art.clone()
    } else {
        artwork(&properties).ok()
    };
    Ok((
        NowPlaying {
            title,
            artist,
            playing,
            art,
        },
        source,
    ))
}

struct MediaSignal {
    refresh: bool,
    session_changed: bool,
}

fn signal_media(signal: &(Mutex<MediaSignal>, Condvar), session_changed: bool) {
    let mut guard = signal.0.lock().unwrap_or_else(std::sync::PoisonError::into_inner);
    guard.refresh = true;
    if session_changed {
        guard.session_changed = true;
    }
    signal.1.notify_one();
}

struct SessionHandlers {
    session: GlobalSystemMediaTransportControlsSession,
    media_token: i64,
    playback_token: i64,
}

impl Drop for SessionHandlers {
    fn drop(&mut self) {
        let _ = self.session.RemoveMediaPropertiesChanged(self.media_token);
        let _ = self.session.RemovePlaybackInfoChanged(self.playback_token);
    }
}

struct MediaSubscription {
    manager: GlobalSystemMediaTransportControlsSessionManager,
    current_token: i64,
    sessions_token: i64,
    session_handlers: Option<SessionHandlers>,
}

impl MediaSubscription {
    fn new(signal: &Arc<(Mutex<MediaSignal>, Condvar)>) -> Result<Self> {
        let manager = GlobalSystemMediaTransportControlsSessionManager::RequestAsync()?.join()?;
        let current_signal = signal.clone();
        let current_token = manager.CurrentSessionChanged(&TypedEventHandler::<
            GlobalSystemMediaTransportControlsSessionManager,
            CurrentSessionChangedEventArgs,
        >::new(move |_, _| {
            signal_media(&current_signal, true);
            Ok(())
        }))?;
        let sessions_signal = signal.clone();
        let sessions_token = manager.SessionsChanged(&TypedEventHandler::<
            GlobalSystemMediaTransportControlsSessionManager,
            SessionsChangedEventArgs,
        >::new(move |_, _| {
            signal_media(&sessions_signal, true);
            Ok(())
        }))?;
        let mut sub = Self {
            manager,
            current_token,
            sessions_token,
            session_handlers: None,
        };
        sub.rebind_session(signal);
        Ok(sub)
    }

    fn rebind_session(&mut self, signal: &Arc<(Mutex<MediaSignal>, Condvar)>) {
        self.session_handlers = None;
        let Ok(session) = self.manager.GetCurrentSession() else {
            return;
        };
        let media_signal = signal.clone();
        let Ok(media_token) = session.MediaPropertiesChanged(&TypedEventHandler::<
            GlobalSystemMediaTransportControlsSession,
            MediaPropertiesChangedEventArgs,
        >::new(move |_, _| {
            signal_media(&media_signal, false);
            Ok(())
        })) else {
            return;
        };
        let playback_signal = signal.clone();
        let Ok(playback_token) = session.PlaybackInfoChanged(&TypedEventHandler::<
            GlobalSystemMediaTransportControlsSession,
            PlaybackInfoChangedEventArgs,
        >::new(move |_, _| {
            signal_media(&playback_signal, false);
            Ok(())
        })) else {
            let _ = session.RemoveMediaPropertiesChanged(media_token);
            return;
        };
        self.session_handlers = Some(SessionHandlers {
            session,
            media_token,
            playback_token,
        });
    }
}

impl Drop for MediaSubscription {
    fn drop(&mut self) {
        self.session_handlers = None;
        let _ = self.manager.RemoveCurrentSessionChanged(self.current_token);
        let _ = self.manager.RemoveSessionsChanged(self.sessions_token);
    }
}

pub(super) fn spawn_media_monitor(host: Arc<Host>) {
    const MEDIA_FALLBACK_REFRESH: Duration = Duration::from_secs(30);

    let media_signal = Arc::new((
        Mutex::new(MediaSignal {
            refresh: true,
            session_changed: false,
        }),
        Condvar::new(),
    ));

    let wake_host = host.clone();
    let wake_signal = media_signal.clone();
    tauri::async_runtime::spawn(async move {
        loop {
            wake_host.media_wake.notified().await;
            signal_media(&wake_signal, false);
        }
    });

    let _ = std::thread::Builder::new()
        .name("dekta-media".into())
        .spawn(move || {
            let Ok(_com) = Com::init() else {
                return;
            };
            let mut subscription: Option<MediaSubscription> = None;
            let mut last = NowPlaying::default();
            let mut source = String::new();
            let mut force_publish = true;

            loop {
                if host.listeners.load(Ordering::Acquire) == 0 {
                    subscription = None;
                    last = NowPlaying::default();
                    source = String::new();
                    force_publish = true;
                    let mut guard = media_signal
                        .0
                        .lock()
                        .unwrap_or_else(std::sync::PoisonError::into_inner);
                    while host.listeners.load(Ordering::Acquire) == 0 {
                        guard.refresh = false;
                        guard.session_changed = false;
                        guard = media_signal
                            .1
                            .wait(guard)
                            .unwrap_or_else(std::sync::PoisonError::into_inner);
                    }
                    continue;
                }

                if subscription.is_none() {
                    subscription = MediaSubscription::new(&media_signal).ok();
                }

                let session_changed = {
                    let mut guard = media_signal
                        .0
                        .lock()
                        .unwrap_or_else(std::sync::PoisonError::into_inner);
                    guard.refresh = false;
                    std::mem::replace(&mut guard.session_changed, false)
                };

                if let Some(sub) = subscription.as_mut() {
                    if session_changed
                        || (sub.session_handlers.is_none() && sub.manager.GetCurrentSession().is_ok())
                    {
                        sub.rebind_session(&media_signal);
                    }
                    let (next, next_source) =
                        sample_media(&sub.manager, &last, &source).unwrap_or_default();
                    if force_publish || next != last || next_source != source {
                        last = next;
                        source = next_source;
                        force_publish = false;
                        host.publish(Event::NowPlaying(last.clone()));
                    }
                }

                let mut guard = media_signal
                    .0
                    .lock()
                    .unwrap_or_else(std::sync::PoisonError::into_inner);
                if !guard.refresh && host.listeners.load(Ordering::Acquire) > 0 {
                    let (g, _) = media_signal
                        .1
                        .wait_timeout(guard, MEDIA_FALLBACK_REFRESH)
                        .unwrap_or_else(std::sync::PoisonError::into_inner);
                    guard = g;
                }
                let woke_from_event = guard.refresh;
                drop(guard);
                if woke_from_event && host.listeners.load(Ordering::Acquire) > 0 {
                    // Coalesce paired MediaPropertiesChanged + PlaybackInfoChanged bursts.
                    std::thread::sleep(Duration::from_millis(35));
                }
            }
        });
}
