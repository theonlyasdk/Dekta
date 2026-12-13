use super::{Com, updated_volume, wide, window};
use crate::{
    net::Host,
    wire::{AppAudio, Audio, Event, Output, VolumeOp},
};
use anyhow::{Result, anyhow, ensure};
use std::{
    collections::BTreeMap,
    sync::{Arc, Condvar, Mutex, atomic::Ordering},
    time::Duration,
};
use windows::{
    Win32::{
        Foundation::PROPERTYKEY,
        Media::Audio::{
            Endpoints::{
                IAudioEndpointVolume, IAudioEndpointVolumeCallback,
                IAudioEndpointVolumeCallback_Impl,
            },
            *,
        },
        System::Com::{
            CLSCTX_ALL, CoCreateInstance, CoTaskMemFree, STGM_READ,
            StructuredStorage::PropVariantToStringAlloc,
        },
    },
    core::{BOOL, GUID, HRESULT, IUnknown, IUnknown_Vtbl, Interface, PCWSTR, PWSTR, Ref, implement},
};

fn enumerator() -> Result<IMMDeviceEnumerator> {
    Ok(unsafe { CoCreateInstance(&MMDeviceEnumerator, None, CLSCTX_ALL) }?)
}

fn endpoint(enumerator: &IMMDeviceEnumerator, direction: EDataFlow) -> Result<IMMDevice> {
    Ok(unsafe { enumerator.GetDefaultAudioEndpoint(direction, eMultimedia) }?)
}

fn volume(device: &IMMDevice) -> Result<IAudioEndpointVolume> {
    Ok(unsafe { device.Activate(CLSCTX_ALL, None) }?)
}

fn allocated_string(value: PWSTR) -> Result<String> {
    let result = unsafe { value.to_string() };
    unsafe {
        CoTaskMemFree(Some(value.0.cast()));
    }
    Ok(result?)
}

fn device_id(device: &IMMDevice) -> Result<String> {
    allocated_string(unsafe { device.GetId() }?)
}

fn output_name(device: &IMMDevice) -> Result<String> {
    const FRIENDLY_NAME: PROPERTYKEY = PROPERTYKEY {
        fmtid: GUID::from_u128(0xa45c254e_df1c_4efd_8020_67d146a850e0),
        pid: 14,
    };
    let properties = unsafe { device.OpenPropertyStore(STGM_READ) }?;
    let value = unsafe { properties.GetValue(&FRIENDLY_NAME) }?;
    allocated_string(unsafe { PropVariantToStringAlloc(&value) }?)
}

fn sessions(device: &IMMDevice) -> Result<Vec<(String, ISimpleAudioVolume)>> {
    let manager: IAudioSessionManager2 = unsafe { device.Activate(CLSCTX_ALL, None) }?;
    let sessions = unsafe { manager.GetSessionEnumerator() }?;
    let count = unsafe { sessions.GetCount() }?;
    Ok((0..count)
        .filter_map(|index| {
            let session = unsafe { sessions.GetSession(index) }.ok()?;
            let control = session.cast::<IAudioSessionControl2>().ok()?;
            if unsafe { session.GetState() }.ok()? == AudioSessionStateExpired {
                return None;
            }
            let pid = unsafe { control.GetProcessId() }.ok()?;
            Some((window::process_name(pid)?, session.cast().ok()?))
        })
        .collect())
}

fn audio_state() -> Audio {
    let mut state = Audio::default();
    let Ok(enumerator) = enumerator() else {
        return state;
    };
    if let Ok(render) = endpoint(&enumerator, eRender) {
        state.output_id = device_id(&render).ok();
        if let Ok(master) = volume(&render) {
            state.volume = unsafe { master.GetMasterVolumeLevelScalar() }
                .ok()
                .filter(|v| v.is_finite())
                .map(|v| v.clamp(0.0, 1.0));
            state.muted = unsafe { master.GetMute() }
                .ok()
                .map(|value| value.as_bool());
        }
        if let Ok(sessions) = sessions(&render) {
            let mut apps: BTreeMap<String, (f32, bool)> = BTreeMap::new();
            for (app, session) in sessions {
                if let (Ok(level), Ok(muted)) =
                    unsafe { (session.GetMasterVolume(), session.GetMute()) }
                {
                    let values = apps.entry(app).or_insert((0.0, true));
                    values.0 = values.0.max(level.clamp(0.0, 1.0));
                    values.1 &= muted.as_bool();
                }
            }
            state.apps = apps
                .into_iter()
                .map(|(app, (volume, muted))| AppAudio { app, volume, muted })
                .collect();
        }
    }
    if let Ok(capture) = endpoint(&enumerator, eCapture) {
        state.input_id = device_id(&capture).ok();
        if let Ok(input) = volume(&capture) {
            state.mic_volume = unsafe { input.GetMasterVolumeLevelScalar() }
                .ok()
                .filter(|v| v.is_finite())
                .map(|v| v.clamp(0.0, 1.0));
            state.mic_muted = unsafe { input.GetMute() }
                .ok()
                .map(|value| value.as_bool());
        }
    }
    let list_endpoints = |flow: EDataFlow| -> Vec<Output> {
        let Ok(collection) = (unsafe { enumerator.EnumAudioEndpoints(flow, DEVICE_STATE_ACTIVE) })
        else {
            return Vec::new();
        };
        let Ok(count) = (unsafe { collection.GetCount() }) else {
            return Vec::new();
        };
        let mut items: Vec<Output> = (0..count)
            .filter_map(|index| {
                let device = unsafe { collection.Item(index) }.ok()?;
                let id = device_id(&device).ok()?;
                let name = output_name(&device).unwrap_or_else(|_| id.clone());
                Some(Output { id, name })
            })
            .collect();
        items.sort_by(|a, b| a.name.cmp(&b.name).then_with(|| a.id.cmp(&b.id)));
        items
    };
    state.outputs = list_endpoints(eRender);
    state.inputs = list_endpoints(eCapture);
    state
}

pub(super) fn adjust_volume(
    app: Option<&str>,
    operation: VolumeOp,
    value: Option<f32>,
) -> Result<()> {
    let _com = Com::init()?;
    let device = endpoint(&enumerator()?, eRender).map_err(|_| anyhow!("No active audio output"))?;
    let value = value.unwrap_or(0.05);
    let context = &GUID::zeroed();
    if let Some(app) = app {
        let sessions: Vec<_> = sessions(&device)?
            .into_iter()
            .filter(|(name, _)| name.eq_ignore_ascii_case(app))
            .collect();
        ensure!(!sessions.is_empty(), "No active audio session");
        if operation == VolumeOp::Mute {
            let unmuted = sessions
                .iter()
                .any(|(_, session)| unsafe { session.GetMute() }.is_ok_and(|mute| !mute.as_bool()));
            for (_, session) in sessions {
                unsafe {
                    session.SetMute(unmuted, context)?;
                }
            }
        } else {
            for (_, session) in sessions {
                unsafe {
                    session.SetMasterVolume(
                        updated_volume(operation, value, session.GetMasterVolume()?),
                        context,
                    )?;
                }
            }
        }
    } else {
        let master = volume(&device)?;
        unsafe {
            if operation == VolumeOp::Mute {
                master.SetMute(!master.GetMute()?.as_bool(), context)?;
            } else {
                master.SetMasterVolumeLevelScalar(
                    updated_volume(operation, value, master.GetMasterVolumeLevelScalar()?),
                    context,
                )?;
            }
        }
    }
    Ok(())
}

// Windows exposes the default-endpoint setter through the PolicyConfig COM service.
windows::core::imp::define_interface!(
    PolicyConfig,
    PolicyConfigVtable,
    0xf8679f50_850a_41cf_9c72_430f290290c8
);
windows::core::imp::interface_hierarchy!(PolicyConfig, IUnknown);
#[repr(C)]
pub struct PolicyConfigVtable {
    parent: IUnknown_Vtbl,
    format_and_property_methods: [usize; 10],
    set_default_endpoint:
        unsafe extern "system" fn(*mut core::ffi::c_void, PCWSTR, ERole) -> HRESULT,
}

pub(super) fn set_default_endpoint(id: &str, flow: EDataFlow) -> Result<()> {
    const POLICY_CONFIG_CLIENT: GUID = GUID::from_u128(0x870af99c_171d_4f9e_af0d_e63df40c2bc9);
    let _com = Com::init()?;
    let enumerator = enumerator()?;
    let id = wide(id);
    let id = PCWSTR(id.as_ptr());
    let endpoints = unsafe { enumerator.EnumAudioEndpoints(flow, DEVICE_STATE_ACTIVE) }?;
    let requested = unsafe { id.to_string() }?;
    let present = (0..unsafe { endpoints.GetCount() }?).any(|index| {
        unsafe { endpoints.Item(index) }
            .ok()
            .and_then(|endpoint| device_id(&endpoint).ok())
            .as_deref()
            == Some(&requested)
    });
    ensure!(present, "Audio device unavailable");
    let policy: PolicyConfig =
        unsafe { CoCreateInstance(&POLICY_CONFIG_CLIENT, None, CLSCTX_ALL) }?;
    for role in [eConsole, eMultimedia, eCommunications] {
        unsafe {
            (policy.vtable().set_default_endpoint)(policy.as_raw(), id, role).ok()?;
        }
    }
    Ok(())
}

pub(super) fn adjust_mic_volume(operation: VolumeOp, value: Option<f32>) -> Result<()> {
    let _com = Com::init()?;
    let device = endpoint(&enumerator()?, eCapture).map_err(|_| anyhow!("No active audio input"))?;
    let master = volume(&device)?;
    let value = value.unwrap_or(0.05);
    let context = &GUID::zeroed();
    unsafe {
        if operation == VolumeOp::Mute {
            master.SetMute(!master.GetMute()?.as_bool(), context)?;
        } else {
            master.SetMasterVolumeLevelScalar(
                updated_volume(operation, value, master.GetMasterVolumeLevelScalar()?),
                context,
            )?;
        }
    }
    Ok(())
}

pub(super) fn toggle_mic_mute() -> Result<()> {
    let _com = Com::init()?;
    let input = volume(
        &endpoint(&enumerator()?, eCapture).map_err(|_| anyhow!("No active audio input"))?,
    )?;
    unsafe {
        input.SetMute(!input.GetMute()?.as_bool(), &GUID::zeroed())?;
    }
    Ok(())
}

pub(super) fn set_mic_mute(muted: bool) -> Result<()> {
    let _com = Com::init()?;
    let input = volume(
        &endpoint(&enumerator()?, eCapture).map_err(|_| anyhow!("No active audio input"))?,
    )?;
    unsafe {
        input.SetMute(muted, &GUID::zeroed())?;
    }
    Ok(())
}

struct AudioSignal {
    refresh: bool,
    rebind_endpoints: bool,
    rebind_sessions: bool,
}

fn signal_audio(
    signal: &Arc<(Mutex<AudioSignal>, Condvar)>,
    rebind_endpoints: bool,
    rebind_sessions: bool,
) {
    let mut guard = signal
        .0
        .lock()
        .unwrap_or_else(std::sync::PoisonError::into_inner);
    guard.refresh = true;
    guard.rebind_endpoints |= rebind_endpoints;
    guard.rebind_sessions |= rebind_sessions;
    signal.1.notify_one();
}

#[implement(IMMNotificationClient)]
struct AudioDeviceCallback(Arc<(Mutex<AudioSignal>, Condvar)>);

impl IMMNotificationClient_Impl for AudioDeviceCallback_Impl {
    fn OnDeviceStateChanged(
        &self,
        _pwstrdeviceid: &PCWSTR,
        _dwnewstate: DEVICE_STATE,
    ) -> windows::core::Result<()> {
        signal_audio(&self.0, true, true);
        Ok(())
    }

    fn OnDeviceAdded(&self, _pwstrdeviceid: &PCWSTR) -> windows::core::Result<()> {
        signal_audio(&self.0, true, true);
        Ok(())
    }

    fn OnDeviceRemoved(&self, _pwstrdeviceid: &PCWSTR) -> windows::core::Result<()> {
        signal_audio(&self.0, true, true);
        Ok(())
    }

    fn OnDefaultDeviceChanged(
        &self,
        _flow: EDataFlow,
        role: ERole,
        _pwstrdefaultdeviceid: &PCWSTR,
    ) -> windows::core::Result<()> {
        if role == eMultimedia {
            signal_audio(&self.0, true, true);
        }
        Ok(())
    }

    fn OnPropertyValueChanged(
        &self,
        _pwstrdeviceid: &PCWSTR,
        _key: &PROPERTYKEY,
    ) -> windows::core::Result<()> {
        signal_audio(&self.0, false, false);
        Ok(())
    }
}

#[implement(IAudioEndpointVolumeCallback)]
struct EndpointVolumeCallback(Arc<(Mutex<AudioSignal>, Condvar)>);

impl IAudioEndpointVolumeCallback_Impl for EndpointVolumeCallback_Impl {
    fn OnNotify(&self, _pnotify: *mut AUDIO_VOLUME_NOTIFICATION_DATA) -> windows::core::Result<()> {
        signal_audio(&self.0, false, false);
        Ok(())
    }
}

#[implement(IAudioSessionNotification)]
struct SessionCreatedCallback(Arc<(Mutex<AudioSignal>, Condvar)>);

impl IAudioSessionNotification_Impl for SessionCreatedCallback_Impl {
    fn OnSessionCreated(
        &self,
        _newsession: Ref<'_, IAudioSessionControl>,
    ) -> windows::core::Result<()> {
        signal_audio(&self.0, false, true);
        Ok(())
    }
}

#[implement(IAudioSessionEvents)]
struct SessionEventsCallback(Arc<(Mutex<AudioSignal>, Condvar)>);

impl IAudioSessionEvents_Impl for SessionEventsCallback_Impl {
    fn OnDisplayNameChanged(
        &self,
        _newdisplayname: &PCWSTR,
        _eventcontext: *const GUID,
    ) -> windows::core::Result<()> {
        Ok(())
    }

    fn OnIconPathChanged(
        &self,
        _newiconpath: &PCWSTR,
        _eventcontext: *const GUID,
    ) -> windows::core::Result<()> {
        Ok(())
    }

    fn OnSimpleVolumeChanged(
        &self,
        _newvolume: f32,
        _newmute: BOOL,
        _eventcontext: *const GUID,
    ) -> windows::core::Result<()> {
        signal_audio(&self.0, false, false);
        Ok(())
    }

    fn OnChannelVolumeChanged(
        &self,
        _channelcount: u32,
        _newchannelvolumearray: *const f32,
        _changedchannel: u32,
        _eventcontext: *const GUID,
    ) -> windows::core::Result<()> {
        Ok(())
    }

    fn OnGroupingParamChanged(
        &self,
        _newgroupingparam: *const GUID,
        _eventcontext: *const GUID,
    ) -> windows::core::Result<()> {
        Ok(())
    }

    fn OnStateChanged(&self, newstate: AudioSessionState) -> windows::core::Result<()> {
        signal_audio(&self.0, false, newstate == AudioSessionStateExpired);
        Ok(())
    }

    fn OnSessionDisconnected(
        &self,
        _disconnectreason: AudioSessionDisconnectReason,
    ) -> windows::core::Result<()> {
        signal_audio(&self.0, false, true);
        Ok(())
    }
}

struct AudioSubscription {
    enumerator: IMMDeviceEnumerator,
    device_cb: IMMNotificationClient,
    render_vol: Option<(IAudioEndpointVolume, IAudioEndpointVolumeCallback)>,
    capture_vol: Option<(IAudioEndpointVolume, IAudioEndpointVolumeCallback)>,
    session_mgr: Option<(IAudioSessionManager2, IAudioSessionNotification)>,
    session_events: Vec<(IAudioSessionControl, IAudioSessionEvents)>,
}

impl AudioSubscription {
    fn new(signal: &Arc<(Mutex<AudioSignal>, Condvar)>) -> Result<Self> {
        let enumerator = enumerator()?;
        let device_cb: IMMNotificationClient = AudioDeviceCallback(signal.clone()).into();
        unsafe {
            enumerator.RegisterEndpointNotificationCallback(&device_cb)?;
        }
        let mut sub = Self {
            enumerator,
            device_cb,
            render_vol: None,
            capture_vol: None,
            session_mgr: None,
            session_events: Vec::new(),
        };
        sub.rebind_endpoints(signal);
        sub.rebind_sessions(signal);
        Ok(sub)
    }

    fn clear_endpoints(&mut self) {
        if let Some((vol, cb)) = self.render_vol.take() {
            unsafe {
                let _ = vol.UnregisterControlChangeNotify(&cb);
            }
        }
        if let Some((vol, cb)) = self.capture_vol.take() {
            unsafe {
                let _ = vol.UnregisterControlChangeNotify(&cb);
            }
        }
        if let Some((mgr, cb)) = self.session_mgr.take() {
            unsafe {
                let _ = mgr.UnregisterSessionNotification(&cb);
            }
        }
    }

    fn clear_sessions(&mut self) {
        for (control, cb) in self.session_events.drain(..) {
            unsafe {
                let _ = control.UnregisterAudioSessionNotification(&cb);
            }
        }
    }

    fn rebind_endpoints(&mut self, signal: &Arc<(Mutex<AudioSignal>, Condvar)>) {
        self.clear_endpoints();
        if let Ok(render) = endpoint(&self.enumerator, eRender) {
            if let Ok(vol) = volume(&render) {
                let cb: IAudioEndpointVolumeCallback = EndpointVolumeCallback(signal.clone()).into();
                if unsafe { vol.RegisterControlChangeNotify(&cb) }.is_ok() {
                    self.render_vol = Some((vol, cb));
                }
            }
            if let Ok(mgr) = unsafe { render.Activate::<IAudioSessionManager2>(CLSCTX_ALL, None) } {
                let cb: IAudioSessionNotification = SessionCreatedCallback(signal.clone()).into();
                if unsafe { mgr.RegisterSessionNotification(&cb) }.is_ok() {
                    self.session_mgr = Some((mgr, cb));
                }
            }
        }
        if let Ok(capture) = endpoint(&self.enumerator, eCapture)
            && let Ok(vol) = volume(&capture)
        {
            let cb: IAudioEndpointVolumeCallback = EndpointVolumeCallback(signal.clone()).into();
            if unsafe { vol.RegisterControlChangeNotify(&cb) }.is_ok() {
                self.capture_vol = Some((vol, cb));
            }
        }
    }

    fn rebind_sessions(&mut self, signal: &Arc<(Mutex<AudioSignal>, Condvar)>) {
        self.clear_sessions();
        let Some((mgr, _)) = self.session_mgr.as_ref() else {
            return;
        };
        let Ok(enumerator) = (unsafe { mgr.GetSessionEnumerator() }) else {
            return;
        };
        let Ok(count) = (unsafe { enumerator.GetCount() }) else {
            return;
        };
        for index in 0..count {
            let Ok(control) = (unsafe { enumerator.GetSession(index) }) else {
                continue;
            };
            if unsafe { control.GetState() }.ok() == Some(AudioSessionStateExpired) {
                continue;
            }
            let cb: IAudioSessionEvents = SessionEventsCallback(signal.clone()).into();
            if unsafe { control.RegisterAudioSessionNotification(&cb) }.is_ok() {
                self.session_events.push((control, cb));
            }
        }
    }
}

impl Drop for AudioSubscription {
    fn drop(&mut self) {
        self.clear_sessions();
        self.clear_endpoints();
        unsafe {
            let _ = self.enumerator.UnregisterEndpointNotificationCallback(&self.device_cb);
        }
    }
}

pub(super) fn spawn_audio_monitor(host: Arc<Host>) {
    const AUDIO_FALLBACK_REFRESH: Duration = Duration::from_secs(30);

    let audio_signal = Arc::new((
        Mutex::new(AudioSignal {
            refresh: true,
            rebind_endpoints: false,
            rebind_sessions: false,
        }),
        Condvar::new(),
    ));
    let audio_wake_host = host.clone();
    let audio_wake_signal = audio_signal.clone();
    tauri::async_runtime::spawn(async move {
        loop {
            audio_wake_host.audio_wake.notified().await;
            signal_audio(&audio_wake_signal, false, false);
        }
    });

    let _ = std::thread::Builder::new()
        .name("dekta-audio".into())
        .spawn(move || {
            let Ok(_com) = Com::init() else {
                return;
            };
            let mut subscription: Option<AudioSubscription> = None;
            let mut last = Audio::default();
            let mut force_publish = true;

            loop {
                if host.listeners.load(Ordering::Acquire) == 0 {
                    subscription = None;
                    last = Audio::default();
                    force_publish = true;
                    let mut guard = audio_signal
                        .0
                        .lock()
                        .unwrap_or_else(std::sync::PoisonError::into_inner);
                    while host.listeners.load(Ordering::Acquire) == 0 {
                        guard.refresh = false;
                        guard.rebind_endpoints = false;
                        guard.rebind_sessions = false;
                        guard = audio_signal
                            .1
                            .wait(guard)
                            .unwrap_or_else(std::sync::PoisonError::into_inner);
                    }
                    continue;
                }

                if subscription.is_none() {
                    subscription = AudioSubscription::new(&audio_signal).ok();
                }

                let (rebind_endpoints, rebind_sessions) = {
                    let mut guard = audio_signal
                        .0
                        .lock()
                        .unwrap_or_else(std::sync::PoisonError::into_inner);
                    guard.refresh = false;
                    (
                        std::mem::replace(&mut guard.rebind_endpoints, false),
                        std::mem::replace(&mut guard.rebind_sessions, false),
                    )
                };

                if let Some(sub) = subscription.as_mut() {
                    if rebind_endpoints {
                        sub.rebind_endpoints(&audio_signal);
                    }
                    if rebind_endpoints || rebind_sessions {
                        sub.rebind_sessions(&audio_signal);
                    }
                }

                let next = audio_state();
                if force_publish || next != last {
                    last = next;
                    force_publish = false;
                    host.publish(Event::State(last.clone()));
                }

                let mut guard = audio_signal
                    .0
                    .lock()
                    .unwrap_or_else(std::sync::PoisonError::into_inner);
                if !guard.refresh && host.listeners.load(Ordering::Acquire) > 0 {
                    let (g, _) = audio_signal
                        .1
                        .wait_timeout(guard, AUDIO_FALLBACK_REFRESH)
                        .unwrap_or_else(std::sync::PoisonError::into_inner);
                    guard = g;
                }
                let woke_from_event = guard.refresh;
                drop(guard);
                if woke_from_event && host.listeners.load(Ordering::Acquire) > 0 {
                    std::thread::sleep(Duration::from_millis(25));
                }
            }
        });
}
