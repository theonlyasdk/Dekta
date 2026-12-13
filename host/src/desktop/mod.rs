mod audio;
mod input;
mod media;
mod power;
mod telemetry;
mod window;

pub use power::{set_startup, startup_enabled};
pub use telemetry::start_telemetry;
pub use window::notify_tray_minimized;

use crate::wire::{Action, DesktopOp, MediaOp, VolumeOp};
use anyhow::{Result, anyhow, ensure};
use windows::{
    Win32::{
        Media::Audio::{eCapture, eRender},
        System::Com::{COINIT_MULTITHREADED, CoInitializeEx, CoUninitialize},
        UI::Input::KeyboardAndMouse::{
            VK_D, VK_LCONTROL, VK_LEFT, VK_LWIN, VK_MEDIA_NEXT_TRACK, VK_MEDIA_PLAY_PAUSE,
            VK_MEDIA_PREV_TRACK, VK_MEDIA_STOP, VK_RIGHT,
        },
    },
};

pub(crate) struct Com;

impl Com {
    pub(crate) fn init() -> Result<Self> {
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

pub(super) fn wide(value: &str) -> Vec<u16> {
    value.encode_utf16().chain([0]).collect()
}

pub(super) fn updated_volume(operation: VolumeOp, value: f32, current: f32) -> f32 {
    match operation {
        VolumeOp::Set => value,
        VolumeOp::Up => (current + value).min(1.0),
        VolumeOp::Down => (current - value).max(0.0),
        VolumeOp::Mute => current,
    }
}

pub fn run_press(action: Action) -> Result<()> {
    match action {
        Action::Hotkey { keys, hold: true } => input::hotkey_down(&keys),
        Action::MicMute { push_to_talk: true } => audio::set_mic_mute(false),
        other => run(other),
    }
}

pub fn run_release(action: Action) -> Result<()> {
    match action {
        Action::Hotkey { keys, hold: true } => input::hotkey_up(&keys),
        Action::MicMute { push_to_talk: true } => audio::set_mic_mute(true),
        _ => Ok(()),
    }
}

pub fn release_all(actions: Vec<Action>) {
    for action in actions {
        let _ = run_release(action);
    }
}

pub fn run(action: Action) -> Result<()> {
    match action {
        Action::Hotkey { keys, .. } => input::hotkey(&keys)?,
        Action::Text { text } => input::type_text(&text.replace("\r\n", "\n").replace('\r', "\n"))?,
        Action::Launch { target } => power::launch(&target)?,
        Action::Media { operation } => match operation {
            MediaOp::PlayPause => input::hotkey(&[VK_MEDIA_PLAY_PAUSE.0])?,
            MediaOp::Next => input::hotkey(&[VK_MEDIA_NEXT_TRACK.0])?,
            MediaOp::Previous => input::hotkey(&[VK_MEDIA_PREV_TRACK.0])?,
            MediaOp::Stop => input::hotkey(&[VK_MEDIA_STOP.0])?,
            MediaOp::SeekForward => media::seek_media(10)?,
            MediaOp::SeekBackward => media::seek_media(-10)?,
        },
        Action::Volume { operation, value } => audio::adjust_volume(None, operation, value)?,
        Action::AppVolume {
            app,
            operation,
            value,
        } => audio::adjust_volume(Some(&app), operation, value)?,
        Action::MicMute { .. } => audio::toggle_mic_mute()?,
        Action::MicVolume { operation, value } => audio::adjust_mic_volume(operation, value)?,
        Action::Output { device } => audio::set_default_endpoint(&device, eRender)?,
        Action::Input { device } => audio::set_default_endpoint(&device, eCapture)?,
        Action::Command { program, args, cwd } => {
            power::run_command(&program, &args, cwd.as_deref())?
        }
        Action::Window { operation } => {
            let (hwnd, _) = window::foreground();
            ensure!(!hwnd.is_invalid(), "No foreground window");
            window::window_action(hwnd, operation)?;
        }
        Action::Focus { app } => window::focus_app(&app)?,
        Action::Desktop { operation } => match operation {
            DesktopOp::Previous => {
                input::hotkey(&[VK_LWIN.0, VK_LCONTROL.0, VK_LEFT.0])?;
            }
            DesktopOp::Next => {
                input::hotkey(&[VK_LWIN.0, VK_LCONTROL.0, VK_RIGHT.0])?;
            }
            DesktopOp::New => input::hotkey(&[VK_LWIN.0, VK_LCONTROL.0, VK_D.0])?,
        },
        Action::Clipboard { text } => input::copy_clipboard(&text)?,
        Action::Brightness { operation, value } => window::adjust_brightness(operation, value)?,
        Action::Webhook { url, method } => power::send_webhook(&url, method)?,
        Action::Power { operation } => power::power_action(operation)?,
        Action::Delay { .. } | Action::Sequence { .. } => return Err(anyhow!("Invalid action")),
    }
    Ok(())
}
