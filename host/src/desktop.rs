use crate::{
    net::Host,
    wire::{
        Action, AppAudio, Audio, DiskInfo, Event, MediaOp, NowPlaying, Output, PowerOp, Stats,
        VolumeOp, WindowOp,
    },
};
use anyhow::{Result, anyhow, ensure};
use base64::{Engine, engine::general_purpose::STANDARD};
use std::{
    collections::{BTreeMap, BTreeSet},
    mem::{MaybeUninit, size_of},
    os::windows::{ffi::OsStrExt, process::CommandExt},
    sync::{Arc, Condvar, Mutex, atomic::Ordering},
    time::{Duration, Instant},
};
use sysinfo::{CpuRefreshKind, Disks, MemoryRefreshKind, Networks, RefreshKind, System};
use windows::{
    Foundation::TypedEventHandler,
    Media::Control::{
        CurrentSessionChangedEventArgs, GlobalSystemMediaTransportControlsSession,
        GlobalSystemMediaTransportControlsSessionManager,
        GlobalSystemMediaTransportControlsSessionPlaybackStatus, MediaPropertiesChangedEventArgs,
        PlaybackInfoChangedEventArgs, SessionsChangedEventArgs,
    },
    Storage::Streams::DataReader,
    Win32::{
        Foundation::{
            CloseHandle, ERROR_FILE_NOT_FOUND, ERROR_SUCCESS, GetLastError, HANDLE, HWND, LPARAM,
            LUID, PROPERTYKEY, WPARAM,
        },
        Media::Audio::{Endpoints::IAudioEndpointVolume, *},
        Security::{
            AdjustTokenPrivileges, LUID_AND_ATTRIBUTES, LookupPrivilegeValueW,
            SE_PRIVILEGE_ENABLED, SE_SHUTDOWN_NAME, TOKEN_ADJUST_PRIVILEGES, TOKEN_PRIVILEGES,
            TOKEN_QUERY,
        },
        System::{
            Com::{
                CLSCTX_ALL, COINIT_MULTITHREADED, CoCreateInstance, CoInitializeEx, CoTaskMemFree,
                CoUninitialize, STGM_READ, StructuredStorage::PropVariantToStringAlloc,
            },
            Performance::*,
            Power::SetSuspendState,
            Registry::*,
            Shutdown::LockWorkStation,
            Threading::{
                GetCurrentProcess, OpenProcess, OpenProcessToken, PROCESS_NAME_WIN32,
                PROCESS_QUERY_LIMITED_INFORMATION, QueryFullProcessImageNameW,
            },
        },
        UI::{
            Input::KeyboardAndMouse::*,
            Shell::{
                NIF_INFO, NIIF_INFO, NIM_ADD, NIM_DELETE, NOTIFYICONDATAW, Shell_NotifyIconW,
                ShellExecuteW,
            },
            WindowsAndMessaging::*,
        },
    },
    core::{GUID, HRESULT, IUnknown, IUnknown_Vtbl, Interface, PCWSTR, PWSTR, w},
};

struct Com;

impl Com {
    fn init() -> Result<Self> {
        unsafe {
            CoInitializeEx(None, COINIT_MULTITHREADED).ok()?;
        }
        Ok(Self)
    }
}

impl Drop for Com {
    fn drop(&mut self) {
        unsafe {
            CoUninitialize();
        }
    }
}

fn process_name(pid: u32) -> Option<String> {
    let process = unsafe { OpenProcess(PROCESS_QUERY_LIMITED_INFORMATION, false, pid) }.ok()?;
    let mut path = [0u16; 2048];
    let mut len = path.len() as u32;
    let result = unsafe {
        let result = QueryFullProcessImageNameW(
            process,
            PROCESS_NAME_WIN32,
            PWSTR(path.as_mut_ptr()),
            &mut len,
        );
        let _ = CloseHandle(process);
        result
    };
    result.ok()?;
    let path = String::from_utf16_lossy(&path[..len as usize]);
    Some(path.rsplit('\\').next()?.to_lowercase())
}

fn foreground() -> (HWND, u32) {
    let mut pid = 0;
    let hwnd = unsafe { GetForegroundWindow() };
    if !hwnd.is_invalid() {
        unsafe {
            GetWindowThreadProcessId(hwnd, Some(&mut pid));
        }
    }
    (hwnd, pid)
}

fn key(vk: u16, scan: u16, flags: KEYBD_EVENT_FLAGS) -> INPUT {
    INPUT {
        r#type: INPUT_KEYBOARD,
        Anonymous: INPUT_0 {
            ki: KEYBDINPUT {
                wVk: VIRTUAL_KEY(vk),
                wScan: scan,
                dwFlags: flags,
                ..Default::default()
            },
        },
    }
}

fn send_inputs(inputs: &[INPUT]) -> Result<()> {
    if !inputs.is_empty() {
        let count = unsafe { SendInput(inputs, size_of::<INPUT>() as i32) } as usize;
        if count != inputs.len() {
            let releases: Vec<_> = inputs[count..]
                .iter()
                .copied()
                .filter(|input| unsafe { input.Anonymous.ki.dwFlags.contains(KEYEVENTF_KEYUP) })
                .collect();
            unsafe {
                SendInput(&releases, size_of::<INPUT>() as i32);
            }
            return Err(anyhow!("SendInput rejected the input"));
        }
    }
    Ok(())
}

fn hotkey(keys: &[u16]) -> Result<()> {
    let flags = |code| match code {
        0x21..=0x28 | 0x2d | 0x2e | 0x5b | 0x5c | 0x6f | 0xa3 | 0xa5 | 0xad..=0xb7 => {
            KEYEVENTF_EXTENDEDKEY
        }
        _ => KEYBD_EVENT_FLAGS(0),
    };
    let inputs: Vec<_> = keys
        .iter()
        .map(|code| key(*code, 0, flags(*code)))
        .chain(
            keys.iter()
                .rev()
                .map(|code| key(*code, 0, flags(*code) | KEYEVENTF_KEYUP)),
        )
        .collect();
    send_inputs(&inputs)
}

fn type_text(text: &str) -> Result<()> {
    let inputs: Vec<_> = text
        .encode_utf16()
        .flat_map(|code| match code {
            9 => [
                key(VK_TAB.0, 0, KEYBD_EVENT_FLAGS(0)),
                key(VK_TAB.0, 0, KEYEVENTF_KEYUP),
            ],
            10 => [
                key(VK_RETURN.0, 0, KEYBD_EVENT_FLAGS(0)),
                key(VK_RETURN.0, 0, KEYEVENTF_KEYUP),
            ],
            _ => [
                key(0, code, KEYEVENTF_UNICODE),
                key(0, code, KEYEVENTF_UNICODE | KEYEVENTF_KEYUP),
            ],
        })
        .collect();
    send_inputs(&inputs)
}

fn wide(value: &str) -> Vec<u16> {
    value.encode_utf16().chain([0]).collect()
}

fn launch(target: &str) -> Result<()> {
    let _com = Com::init()?;
    let target = wide(target);
    let result = unsafe {
        ShellExecuteW(
            None,
            PCWSTR::null(),
            PCWSTR(target.as_ptr()),
            PCWSTR::null(),
            PCWSTR::null(),
            SW_SHOWNORMAL,
        )
    };
    ensure!(result.0 as isize > 32, "Could not open target");
    Ok(())
}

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
            Some((process_name(pid)?, session.cast().ok()?))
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
    state.mic_muted = endpoint(&enumerator, eCapture)
        .and_then(|device| volume(&device))
        .and_then(|input| Ok(unsafe { input.GetMute() }?.as_bool()))
        .ok();
    if let Ok(outputs) = unsafe { enumerator.EnumAudioEndpoints(eRender, DEVICE_STATE_ACTIVE) }
        && let Ok(count) = unsafe { outputs.GetCount() }
    {
        state.outputs = (0..count)
            .filter_map(|index| {
                let device = unsafe { outputs.Item(index) }.ok()?;
                let id = device_id(&device).ok()?;
                let name = output_name(&device).unwrap_or_else(|_| id.clone());
                Some(Output { id, name })
            })
            .collect();
        state
            .outputs
            .sort_by(|a, b| a.name.cmp(&b.name).then_with(|| a.id.cmp(&b.id)));
    }
    state
}

fn updated_volume(operation: VolumeOp, value: f32, current: f32) -> f32 {
    match operation {
        VolumeOp::Set => value,
        VolumeOp::Up => (current + value).min(1.0),
        VolumeOp::Down => (current - value).max(0.0),
        VolumeOp::Mute => current,
    }
}

fn adjust_volume(app: Option<&str>, operation: VolumeOp, value: Option<f32>) -> Result<()> {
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

fn set_output(id: &str) -> Result<()> {
    const POLICY_CONFIG_CLIENT: GUID = GUID::from_u128(0x870af99c_171d_4f9e_af0d_e63df40c2bc9);
    let _com = Com::init()?;
    let enumerator = enumerator()?;
    let id = wide(id);
    let id = PCWSTR(id.as_ptr());
    let outputs = unsafe { enumerator.EnumAudioEndpoints(eRender, DEVICE_STATE_ACTIVE) }?;
    let requested = unsafe { id.to_string() }?;
    let present = (0..unsafe { outputs.GetCount() }?).any(|index| {
        unsafe { outputs.Item(index) }
            .ok()
            .and_then(|endpoint| device_id(&endpoint).ok())
            .as_deref()
            == Some(&requested)
    });
    ensure!(present, "Output unavailable");
    let policy: PolicyConfig =
        unsafe { CoCreateInstance(&POLICY_CONFIG_CLIENT, None, CLSCTX_ALL) }?;
    for role in [eConsole, eMultimedia, eCommunications] {
        unsafe {
            (policy.vtable().set_default_endpoint)(policy.as_raw(), id, role).ok()?;
        }
    }
    Ok(())
}

fn sleep_pc() -> Result<()> {
    static PRIVILEGE_LOCK: std::sync::Mutex<()> = std::sync::Mutex::new(());
    let _guard = PRIVILEGE_LOCK
        .lock()
        .map_err(|_| anyhow!("Sleep unavailable"))?;
    let mut token = HANDLE::default();
    unsafe {
        OpenProcessToken(
            GetCurrentProcess(),
            TOKEN_ADJUST_PRIVILEGES | TOKEN_QUERY,
            &mut token,
        )?;
    }
    let result = (|| unsafe {
        let mut luid = LUID::default();
        LookupPrivilegeValueW(PCWSTR::null(), SE_SHUTDOWN_NAME, &mut luid)?;
        let requested = TOKEN_PRIVILEGES {
            PrivilegeCount: 1,
            Privileges: [LUID_AND_ATTRIBUTES {
                Luid: luid,
                Attributes: SE_PRIVILEGE_ENABLED,
            }],
        };
        let mut previous = TOKEN_PRIVILEGES::default();
        let mut bytes = 0;
        AdjustTokenPrivileges(
            token,
            false,
            Some(&requested),
            size_of::<TOKEN_PRIVILEGES>() as u32,
            Some(&mut previous),
            Some(&mut bytes),
        )?;
        ensure!(
            GetLastError() == ERROR_SUCCESS,
            "Sleep privilege unavailable"
        );
        let suspended = SetSuspendState(false, false, false);
        AdjustTokenPrivileges(token, false, Some(&previous), 0, None, None)?;
        ensure!(suspended, "Sleep unavailable");
        Ok(())
    })();
    unsafe {
        let _ = CloseHandle(token);
    }
    result
}

pub fn run(action: Action) -> Result<()> {
    match action {
        Action::Hotkey { keys } => hotkey(&keys)?,
        Action::Text { text } => type_text(&text.replace("\r\n", "\n").replace('\r', "\n"))?,
        Action::Launch { target } => launch(&target)?,
        Action::Media { operation } => hotkey(&[match operation {
            MediaOp::PlayPause => VK_MEDIA_PLAY_PAUSE.0,
            MediaOp::Next => VK_MEDIA_NEXT_TRACK.0,
            MediaOp::Previous => VK_MEDIA_PREV_TRACK.0,
            MediaOp::Stop => VK_MEDIA_STOP.0,
        }])?,
        Action::Volume { operation, value } => adjust_volume(None, operation, value)?,
        Action::AppVolume {
            app,
            operation,
            value,
        } => adjust_volume(Some(&app), operation, value)?,
        Action::MicMute => {
            let _com = Com::init()?;
            let input = volume(
                &endpoint(&enumerator()?, eCapture)
                    .map_err(|_| anyhow!("No active audio input"))?,
            )?;
            unsafe {
                input.SetMute(!input.GetMute()?.as_bool(), &GUID::zeroed())?;
            }
        }
        Action::Output { device } => set_output(&device)?,
        Action::Command { program, args } => {
            std::process::Command::new(program)
                .args(args)
                .creation_flags(0x08000000)
                .spawn()
                .map_err(|err| match err.kind() {
                    std::io::ErrorKind::NotFound => anyhow!("Program not found"),
                    std::io::ErrorKind::PermissionDenied => anyhow!("Permission denied"),
                    _ => anyhow!("Could not run command"),
                })?;
        }
        Action::Window { operation } => {
            let (hwnd, _) = foreground();
            ensure!(!hwnd.is_invalid(), "No foreground window");
            match operation {
                WindowOp::Close => unsafe {
                    PostMessageW(Some(hwnd), WM_CLOSE, WPARAM(0), LPARAM(0))
                        .map_err(|_| anyhow!("Could not close window"))?
                },
                other => {
                    let command = match other {
                        WindowOp::Minimize => SW_MINIMIZE,
                        WindowOp::Maximize => SW_MAXIMIZE,
                        _ => SW_RESTORE,
                    };
                    unsafe {
                        let _ = ShowWindowAsync(hwnd, command);
                    }
                }
            }
        }
        Action::Power {
            operation: PowerOp::Lock,
        } => unsafe {
            LockWorkStation().map_err(|_| anyhow!("Could not lock workstation"))?;
        },
        Action::Power {
            operation: PowerOp::Sleep,
        } => sleep_pc()?,
        Action::Delay { .. } | Action::Sequence { .. } => return Err(anyhow!("Invalid action")),
    }
    Ok(())
}

const RUN_KEY: PCWSTR = w!("Software\\Microsoft\\Windows\\CurrentVersion\\Run");
const STARTUP_NAME: PCWSTR = w!("Dekta");

pub fn startup_enabled() -> bool {
    let mut bytes = 0;
    unsafe {
        RegGetValueW(
            HKEY_CURRENT_USER,
            RUN_KEY,
            STARTUP_NAME,
            RRF_RT_REG_SZ,
            None,
            None,
            Some(&mut bytes),
        )
    }
    .is_ok()
}

pub fn set_startup(enabled: bool) -> Result<()> {
    let executable = std::env::current_exe()?;
    let mut command = vec![b'"' as u16];
    command.extend(executable.as_os_str().encode_wide());
    command.extend(wide("\" --tray"));
    let data: Vec<_> = command.into_iter().flat_map(u16::to_le_bytes).collect();
    let mut key = HKEY::default();
    unsafe {
        RegOpenKeyExW(HKEY_CURRENT_USER, RUN_KEY, None, KEY_SET_VALUE, &mut key).ok()?;
        let status = if enabled {
            RegSetValueExW(key, STARTUP_NAME, None, REG_SZ, Some(&data))
        } else {
            RegDeleteValueW(key, STARTUP_NAME)
        };
        let _ = RegCloseKey(key);
        if enabled || status != ERROR_FILE_NOT_FOUND {
            status.ok()?;
        }
    }
    Ok(())
}

struct Gpu {
    query: PDH_HQUERY,
    counter: PDH_HCOUNTER,
}

// PDH query handles have no thread affinity and this owner serializes access.
unsafe impl Send for Gpu {}

impl Gpu {
    fn new() -> Option<Self> {
        let mut gpu = Self {
            query: PDH_HQUERY::default(),
            counter: PDH_HCOUNTER::default(),
        };
        unsafe {
            if PdhOpenQueryW(PCWSTR::null(), 0, &mut gpu.query) != 0
                || PdhAddEnglishCounterW(
                    gpu.query,
                    w!("\\GPU Engine(*)\\Utilization Percentage"),
                    0,
                    &mut gpu.counter,
                ) != 0
            {
                return None;
            }
            PdhCollectQueryData(gpu.query);
        }
        Some(gpu)
    }

    fn sample(&self) -> Option<(f32, String)> {
        let mut bytes = 0;
        let mut count = 0;
        unsafe {
            if PdhCollectQueryData(self.query) != 0 {
                return None;
            }
            PdhGetFormattedCounterArrayW(
                self.counter,
                PDH_FMT_DOUBLE,
                &mut bytes,
                &mut count,
                None,
            );
            if bytes == 0 {
                return Some((0.0, String::new()));
            }
            let mut data = vec![
                MaybeUninit::<PDH_FMT_COUNTERVALUE_ITEM_W>::uninit();
                (bytes as usize).div_ceil(size_of::<PDH_FMT_COUNTERVALUE_ITEM_W>())
            ];
            let ptr = data.as_mut_ptr().cast::<PDH_FMT_COUNTERVALUE_ITEM_W>();
            if PdhGetFormattedCounterArrayW(
                self.counter,
                PDH_FMT_DOUBLE,
                &mut bytes,
                &mut count,
                Some(ptr),
            ) != 0
            {
                return None;
            }
            let items = std::slice::from_raw_parts(ptr, count as usize);
            let mut engines = BTreeMap::<String, f64>::new();
            for item in items {
                if item.FmtValue.CStatus > 1 {
                    continue;
                }
                let Ok(name) = item.szName.to_string() else {
                    continue;
                };
                let engine = name
                    .split_once("_luid_")
                    .map_or(name.as_str(), |(_, engine)| engine);
                *engines.entry(engine.to_owned()).or_default() +=
                    item.FmtValue.Anonymous.doubleValue;
            }
            let (top_engine, max_val) = engines
                .into_iter()
                .max_by(|a, b| a.1.total_cmp(&b.1))
                .unwrap_or_default();
            let pct = (max_val / 100.0).clamp(0.0, 1.0) as f32;
            let engine_label = if pct >= 0.01 {
                top_engine
                    .split_once("engtype_")
                    .map_or(top_engine.as_str(), |(_, kind)| kind)
                    .to_string()
            } else {
                String::new()
            };
            Some((pct, engine_label))
        }
    }
}

impl Drop for Gpu {
    fn drop(&mut self) {
        if !self.query.is_invalid() {
            unsafe {
                PdhCloseQuery(self.query);
            }
        }
    }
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

pub fn start_telemetry(host: Arc<Host>) {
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

    let media_host = host.clone();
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
                if media_host.listeners.load(Ordering::Acquire) == 0 {
                    subscription = None;
                    force_publish = true;
                    let mut guard = media_signal
                        .0
                        .lock()
                        .unwrap_or_else(std::sync::PoisonError::into_inner);
                    while media_host.listeners.load(Ordering::Acquire) == 0 {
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
                        media_host.publish(Event::NowPlaying(last.clone()));
                    }
                }

                let mut guard = media_signal
                    .0
                    .lock()
                    .unwrap_or_else(std::sync::PoisonError::into_inner);
                if !guard.refresh && media_host.listeners.load(Ordering::Acquire) > 0 {
                    let (g, _) = media_signal
                        .1
                        .wait_timeout(guard, MEDIA_FALLBACK_REFRESH)
                        .unwrap_or_else(std::sync::PoisonError::into_inner);
                    guard = g;
                }
                let woke_from_event = guard.refresh;
                drop(guard);
                if woke_from_event && media_host.listeners.load(Ordering::Acquire) > 0 {
                    // Coalesce paired MediaPropertiesChanged + PlaybackInfoChanged bursts.
                    std::thread::sleep(Duration::from_millis(35));
                }
            }
        });

    tauri::async_runtime::spawn(async move {
        // Populate the CPU list so per-core frequency is available for the deck meters.
        let mut system = System::new_with_specifics(
            RefreshKind::nothing()
                .with_cpu(CpuRefreshKind::everything())
                .with_memory(MemoryRefreshKind::everything()),
        );
        let mut networks = Networks::new_with_refreshed_list();
        let gpu = Gpu::new();
        let mut disks = Disks::new_with_refreshed_list();
        let mut last_disks = Instant::now();
        let (mut disk_free, mut disk_total, mut disk_list) = collect_disks(&disks);
        let (mut session_rx, mut session_tx) = (0_u64, 0_u64);
        let mut last_stats = Instant::now();
        let mut last_audio = Instant::now() - Duration::from_secs(1);
        let mut last_gpu = Instant::now() - Duration::from_secs(2);
        let mut gpu_level: Option<f32> = None;
        let mut gpu_engine = String::new();
        let cpu_brand = system
            .cpus()
            .first()
            .map(|cpu| cpu.brand().trim().to_string())
            .unwrap_or_default();
        let cpu_cores = system.cpus().len().min(u32::MAX as usize) as u32;
        let mut pid = u32::MAX;
        let mut was_idle = true;
        let mut interval = tokio::time::interval(Duration::from_millis(125));
        interval.set_missed_tick_behavior(tokio::time::MissedTickBehavior::Skip);
        loop {
            let fresh = if host.listeners.load(Ordering::Acquire) == 0 {
                host.wake.notified().await;
                interval.reset();
                true
            } else {
                tokio::select! { _ = host.wake.notified() => true, _ = interval.tick() => false }
            };
            if host.listeners.load(Ordering::Acquire) == 0 {
                was_idle = true;
                continue;
            }
            let current_pid = foreground().1;
            if current_pid != pid || was_idle {
                pid = current_pid;
                host.publish(Event::ForegroundApp {
                    name: process_name(pid).unwrap_or_default(),
                });
            }
            if (fresh && last_audio.elapsed() >= Duration::from_millis(35))
                || last_audio.elapsed() >= Duration::from_millis(400)
                || was_idle
            {
                if let Ok(state) =
                    tokio::task::spawn_blocking(|| Com::init().map(|_com| audio_state())).await
                    && let Ok(state) = state
                {
                    host.publish(Event::State(state));
                }
                last_audio = Instant::now();
            }
            if last_stats.elapsed() >= Duration::from_secs(1) || was_idle {
                let elapsed = last_stats.elapsed().as_secs_f64().max(0.001);
                system.refresh_cpu_usage();
                system.refresh_memory();
                networks.refresh(true);
                let rates = networks.values().fold((0_u64, 0_u64), |(rx, tx), network| {
                    (rx + network.received(), tx + network.transmitted())
                });
                // The PDH GPU query allocates and walks every engine; half the
                // cadence is enough for a meter and halves that cost.
                if last_gpu.elapsed() >= Duration::from_secs(2) || was_idle {
                    if let Some((level, engine)) = gpu.as_ref().and_then(Gpu::sample) {
                        gpu_level = Some(level);
                        gpu_engine = engine;
                    } else {
                        gpu_level = None;
                        gpu_engine.clear();
                    }
                    last_gpu = Instant::now();
                }
                session_rx = session_rx.saturating_add(rates.0);
                session_tx = session_tx.saturating_add(rates.1);
                if last_disks.elapsed() >= Duration::from_secs(15) {
                    disks.refresh(true);
                    let (free, total, list) = collect_disks(&disks);
                    disk_free = free;
                    disk_total = total;
                    disk_list = list;
                    last_disks = Instant::now();
                }
                host.publish(Event::Stats(Stats {
                    cpu: Some((system.global_cpu_usage() / 100.0).clamp(0.0, 1.0)),
                    ram: (system.total_memory() > 0).then(|| {
                        (system.used_memory() as f32 / system.total_memory() as f32).clamp(0.0, 1.0)
                    }),
                    gpu: gpu_level,
                    rx_bps: (rates.0 as f64 / elapsed) as u64,
                    tx_bps: (rates.1 as f64 / elapsed) as u64,
                    ram_used_bytes: system.used_memory(),
                    ram_total_bytes: system.total_memory(),
                    cpu_mhz: system
                        .cpus()
                        .first()
                        .map_or(0, |cpu| cpu.frequency().min(u32::MAX as u64) as u32),
                    disk_free_bytes: disk_free,
                    disk_total_bytes: disk_total,
                    uptime_secs: System::uptime(),
                    session_rx_bytes: session_rx,
                    session_tx_bytes: session_tx,
                    cpu_cores,
                    cpu_brand: cpu_brand.clone(),
                    swap_used_bytes: system.used_swap(),
                    swap_total_bytes: system.total_swap(),
                    gpu_engine: gpu_engine.clone(),
                    disks: disk_list.clone(),
                }));
                last_stats = Instant::now();
            }
            was_idle = false;
        }
    });
}

fn format_mount(raw: &str) -> String {
    if raw.len() > 1 && raw.ends_with(['\\', '/']) {
        raw.trim_end_matches(['\\', '/']).to_string()
    } else {
        raw.to_string()
    }
}

fn collect_disks(disks: &Disks) -> (u64, u64, Vec<DiskInfo>) {
    let mut free_sum = 0_u64;
    let mut total_sum = 0_u64;
    let mut list = Vec::new();
    let mut seen = BTreeSet::new();
    for disk in disks.iter() {
        let total = disk.total_space();
        if total == 0 {
            continue;
        }
        let mount = format_mount(&disk.mount_point().to_string_lossy());
        if !seen.insert(mount.clone()) {
            continue;
        }
        let free = disk.available_space().min(total);
        free_sum = free_sum.saturating_add(free);
        total_sum = total_sum.saturating_add(total);
        let name = disk.name().to_string_lossy().trim().to_string();
        let kind = match disk.kind() {
            sysinfo::DiskKind::SSD => "SSD",
            sysinfo::DiskKind::HDD => "HDD",
            sysinfo::DiskKind::Unknown(_) => "",
        }
        .to_string();
        let file_system = disk.file_system().to_string_lossy().trim().to_string();
        list.push(DiskInfo {
            mount,
            name,
            free_bytes: free,
            total_bytes: total,
            kind,
            file_system,
        });
    }
    list.sort_by(|a, b| a.mount.cmp(&b.mount));
    (free_sum, total_sum, list)
}

fn write_wide(dst: &mut [u16], text: &str) {
    let mut i = 0;
    for ch in text.encode_utf16() {
        if i + 1 >= dst.len() {
            break;
        }
        dst[i] = ch;
        i += 1;
    }
    if i < dst.len() {
        dst[i] = 0;
    }
}

pub fn notify_tray_minimized(hwnd_raw: isize) {
    if hwnd_raw == 0 {
        return;
    }
    std::thread::spawn(move || {
        let mut data = NOTIFYICONDATAW {
            cbSize: size_of::<NOTIFYICONDATAW>() as u32,
            hWnd: HWND(hwnd_raw as *mut _),
            uID: 0xDE17A,
            uFlags: NIF_INFO,
            dwInfoFlags: NIIF_INFO,
            ..Default::default()
        };
        write_wide(&mut data.szInfoTitle, "Dekta");
        write_wide(&mut data.szInfo, "Dekta is still running in the system tray.");
        unsafe {
            if Shell_NotifyIconW(NIM_ADD, &data).as_bool() {
                std::thread::sleep(Duration::from_secs(7));
                let _ = Shell_NotifyIconW(NIM_DELETE, &data);
            }
        }
    });
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn formats_windows_and_posix_mounts() {
        assert_eq!(format_mount("C:\\"), "C:");
        assert_eq!(format_mount("D:/"), "D:");
        assert_eq!(format_mount("/"), "/");
    }
}
