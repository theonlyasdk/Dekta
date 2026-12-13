use serde::{Deserialize, Serialize};

pub const VERSION: u8 = 1;
pub const PORT: u16 = 48261;
pub const MAX_MESSAGE: usize = 65_536;

#[derive(Serialize)]
pub struct Pairing<'a> {
    pub v: u8,
    #[serde(rename = "type")]
    pub kind: &'static str,
    pub host_id: &'a str,
    pub addresses: Vec<std::net::Ipv4Addr>,
    #[serde(skip_serializing_if = "Option::is_none")]
    pub transport: Option<&'static str>,
    pub port: u16,
    pub fingerprint: &'a str,
    pub device_id: &'a str,
    pub token: &'a str,
}

#[derive(Deserialize)]
pub struct Inbound {
    pub v: u8,
    #[serde(flatten)]
    pub message: Request,
}

#[derive(Deserialize)]
#[allow(clippy::enum_variant_names)]
#[serde(tag = "type", rename_all = "snake_case")]
pub enum Request {
    Hello {
        device_id: String,
        token: String,
        name: String,
    },
    Press {
        id: String,
        action: Action,
    },
    Release {
        id: String,
    },
    Slider {
        id: String,
        action: Action,
        value: f32,
    },
    RequestState,
}

#[derive(Clone, Debug, Deserialize)]
#[serde(tag = "kind", rename_all = "snake_case")]
pub enum Action {
    Hotkey {
        keys: Vec<u16>,
        #[serde(default)]
        hold: bool,
    },
    Text {
        text: String,
    },
    Launch {
        target: String,
    },
    Media {
        operation: MediaOp,
    },
    Volume {
        operation: VolumeOp,
        value: Option<f32>,
    },
    AppVolume {
        app: String,
        operation: VolumeOp,
        value: Option<f32>,
    },
    MicMute {
        #[serde(default)]
        push_to_talk: bool,
    },
    MicVolume {
        operation: VolumeOp,
        value: Option<f32>,
    },
    Output {
        device: String,
    },
    Input {
        device: String,
    },
    Command {
        program: String,
        args: Vec<String>,
        #[serde(default, skip_serializing_if = "Option::is_none")]
        cwd: Option<String>,
    },
    Window {
        operation: WindowOp,
    },
    Focus {
        app: String,
    },
    Desktop {
        operation: DesktopOp,
    },
    Clipboard {
        text: String,
    },
    Brightness {
        operation: VolumeOp,
        value: Option<f32>,
    },
    Webhook {
        url: String,
        #[serde(default)]
        method: WebhookMethod,
    },
    Power {
        operation: PowerOp,
    },
    Sequence {
        steps: Vec<Action>,
    },
    Delay {
        ms: u32,
    },
}

macro_rules! operation {
    ($name:ident { $($variant:ident),+ }) => {
        #[derive(Clone, Copy, Debug, Deserialize, PartialEq)]
        #[serde(rename_all = "snake_case")]
        pub enum $name { $($variant),+ }
    };
}
operation!(MediaOp {
    PlayPause,
    Next,
    Previous,
    Stop,
    SeekForward,
    SeekBackward
});
operation!(VolumeOp {
    Set,
    Up,
    Down,
    Mute
});
operation!(WindowOp {
    Minimize,
    Maximize,
    Restore,
    Close,
    AlwaysOnTop,
    SnapLeft,
    SnapRight
});
operation!(DesktopOp {
    Previous,
    Next,
    New
});
operation!(PowerOp {
    Lock,
    Sleep,
    Restart,
    Shutdown,
    SignOut,
    MonitorOff
});

#[derive(Clone, Copy, Debug, Default, Deserialize, PartialEq)]
#[serde(rename_all = "snake_case")]
pub enum WebhookMethod {
    #[default]
    Get,
    Post,
    Put,
}

fn string(value: &str, max: usize) -> bool {
    !value.trim().is_empty() && value.chars().count() <= max && !value.contains('\0')
}

pub fn level(value: f32) -> bool {
    (0.0..=1.0).contains(&value)
}

impl Action {
    pub fn is_holdable(&self) -> bool {
        matches!(
            self,
            Self::Hotkey { hold: true, .. } | Self::MicMute { push_to_talk: true }
        )
    }

    pub fn is_slider(&self) -> bool {
        matches!(
            self,
            Self::Volume {
                operation: VolumeOp::Set,
                ..
            } | Self::AppVolume {
                operation: VolumeOp::Set,
                ..
            } | Self::MicVolume {
                operation: VolumeOp::Set,
                ..
            } | Self::Brightness {
                operation: VolumeOp::Set,
                ..
            }
        )
    }

    pub fn validate(&self, inside_sequence: bool) -> bool {
        match self {
            Self::Hotkey { keys, .. } => {
                (1..=8).contains(&keys.len()) && keys.iter().all(|key| (1..=254).contains(key))
            }
            Self::Text { text } => text.encode_utf16().count() <= 2048 && !text.contains('\0'),
            Self::Launch { target } => string(target, 2048),
            Self::AppVolume { app, value, .. } => {
                string(app, 260) && !app.contains(['/', '\\']) && value.is_none_or(level)
            }
            Self::Volume { value, .. } | Self::MicVolume { value, .. } => value.is_none_or(level),
            Self::Output { device } | Self::Input { device } => string(device, 512),
            Self::Focus { app } => string(app, 260) && !app.contains(['/', '\\']),
            Self::Clipboard { text } => text.encode_utf16().count() <= 8192 && !text.contains('\0'),
            Self::Brightness { operation, value } => {
                *operation != VolumeOp::Mute && value.is_none_or(level)
            }
            Self::Webhook { url, .. } => {
                string(url, 2048) && (url.starts_with("http://") || url.starts_with("https://"))
            }
            Self::Command { program, args, cwd } => {
                string(program, 2048)
                    && args.len() <= 32
                    && args
                        .iter()
                        .all(|arg| arg.chars().count() <= 2048 && !arg.contains('\0'))
                    && cwd.as_deref().is_none_or(|dir| string(dir, 2048))
            }
            Self::Sequence { steps } => {
                !inside_sequence
                    && (1..=32).contains(&steps.len())
                    && steps.iter().all(|step| step.validate(true))
                    && steps
                        .iter()
                        .filter_map(|step| match step {
                            Self::Delay { ms } => Some(ms),
                            _ => None,
                        })
                        .sum::<u32>()
                        <= 30_000
            }
            Self::Delay { ms } => inside_sequence && *ms <= 10_000,
            _ => true,
        }
    }

    pub fn slider(&mut self, new_value: f32) -> bool {
        if !level(new_value) {
            return false;
        }
        match self {
            Self::Volume {
                operation: VolumeOp::Set,
                value,
            }
            | Self::AppVolume {
                operation: VolumeOp::Set,
                value,
                ..
            }
            | Self::MicVolume {
                operation: VolumeOp::Set,
                value,
            }
            | Self::Brightness {
                operation: VolumeOp::Set,
                value,
            } => {
                *value = Some(new_value);
                self.validate(false)
            }
            _ => false,
        }
    }
}

#[derive(Clone, Default, PartialEq, Serialize)]
pub struct Audio {
    pub volume: Option<f32>,
    pub muted: Option<bool>,
    pub mic_volume: Option<f32>,
    pub mic_muted: Option<bool>,
    pub paused: bool,
    pub output_id: Option<String>,
    pub outputs: Vec<Output>,
    pub input_id: Option<String>,
    pub inputs: Vec<Output>,
    pub apps: Vec<AppAudio>,
}

#[derive(Clone, PartialEq, Serialize)]
pub struct Output {
    pub id: String,
    pub name: String,
}

#[derive(Clone, PartialEq, Serialize)]
pub struct AppAudio {
    pub app: String,
    pub volume: f32,
    pub muted: bool,
}

#[derive(Clone, Default, PartialEq, Serialize)]
pub struct DiskInfo {
    pub mount: String,
    pub name: String,
    pub free_bytes: u64,
    pub total_bytes: u64,
    pub kind: String,
    pub file_system: String,
}

#[derive(Clone, Default, PartialEq, Serialize)]
pub struct Stats {
    pub cpu: Option<f32>,
    pub ram: Option<f32>,
    pub gpu: Option<f32>,
    #[serde(skip_serializing_if = "Option::is_none")]
    pub cpu_temp_c: Option<f32>,
    #[serde(skip_serializing_if = "Option::is_none")]
    pub gpu_temp_c: Option<f32>,
    #[serde(skip_serializing_if = "Option::is_none")]
    pub cpu_detail: Option<CpuDetail>,
    #[serde(skip_serializing_if = "Option::is_none")]
    pub ram_detail: Option<RamDetail>,
    #[serde(skip_serializing_if = "Vec::is_empty")]
    pub gpu_adapters: Vec<GpuAdapterStats>,
    pub rx_bps: u64,
    pub tx_bps: u64,
    pub ram_used_bytes: u64,
    pub ram_total_bytes: u64,
    pub cpu_mhz: u32,
    pub disk_free_bytes: u64,
    pub disk_total_bytes: u64,
    pub uptime_secs: u64,
    pub session_rx_bytes: u64,
    pub session_tx_bytes: u64,
    pub cpu_cores: u32,
    #[serde(skip_serializing_if = "Option::is_none")]
    pub cpu_brand: Option<String>,
    pub swap_used_bytes: u64,
    pub swap_total_bytes: u64,
    pub gpu_engine: String,
    #[serde(skip_serializing_if = "Option::is_none")]
    pub disks: Option<Vec<DiskInfo>>,
}

#[derive(Clone, Default, PartialEq, Serialize)]
pub struct CpuDetail {
    pub physical_cores: Option<u32>,
    pub logical_usage: Vec<f32>,
    pub processes: Option<u32>,
    pub threads: Option<u32>,
    pub handles: Option<u32>,
}

#[derive(Clone, PartialEq, Serialize)]
pub struct RamDetail {
    pub available_bytes: u64,
    pub system_cache_bytes: u64,
    pub commit_used_bytes: u64,
    pub commit_limit_bytes: u64,
    pub commit_peak_bytes: u64,
    pub paged_pool_bytes: u64,
    pub nonpaged_pool_bytes: u64,
}

#[derive(Clone, Default, PartialEq, Serialize)]
pub struct GpuAdapterStats {
    pub name: String,
    pub dedicated_total_bytes: u64,
    pub dedicated_used_bytes: Option<u64>,
    pub shared_total_bytes: u64,
    pub shared_used_bytes: Option<u64>,
    pub usage: Option<f32>,
    pub engines: Vec<GpuEngineUsage>,
}

#[derive(Clone, PartialEq, Serialize)]
pub struct GpuEngineUsage {
    pub name: String,
    pub usage: f32,
}

#[derive(Clone, Default, PartialEq, Serialize)]
pub struct NowPlaying {
    pub title: String,
    pub artist: String,
    pub playing: bool,
    pub art: Option<String>,
}

#[derive(Clone, Serialize)]
#[serde(tag = "type", rename_all = "snake_case")]
pub enum Event {
    PairingPending,
    Welcome {
        host_id: String,
    },
    State(Audio),
    Stats(Box<Stats>),
    NowPlaying(NowPlaying),
    ForegroundApp {
        name: String,
    },
    ActionApplied {
        id: String,
    },
    Error {
        code: &'static str,
        message: String,
        #[serde(skip_serializing_if = "Option::is_none")]
        id: Option<String>,
    },
}

impl Event {
    pub fn json(&self) -> String {
        #[derive(Serialize)]
        struct Envelope<'a> {
            v: u8,
            #[serde(flatten)]
            event: &'a Event,
        }
        serde_json::to_string(&Envelope {
            v: VERSION,
            event: self,
        })
        .expect("wire event")
    }
}

pub fn valid_id(id: &str) -> bool {
    !id.is_empty()
        && id.len() <= 64
        && id
            .bytes()
            .all(|b| b.is_ascii_alphanumeric() || b == b'-' || b == b'_')
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn hotkey_bounds() {
        assert!(!Action::Hotkey { keys: vec![], hold: false }.validate(false));
        assert!(Action::Hotkey { keys: vec![1, 254], hold: false }.validate(false));
        assert!(Action::Hotkey { keys: vec![65; 8], hold: true }.validate(false));
        assert!(!Action::Hotkey { keys: vec![65; 9], hold: false }.validate(false));
        assert!(!Action::Hotkey { keys: vec![0], hold: false }.validate(false));
        assert!(!Action::Hotkey { keys: vec![255], hold: false }.validate(false));
    }

    #[test]
    fn text_utf16_and_nul_limits() {
        assert!(Action::Text {
            text: "a".repeat(2048)
        }
        .validate(false));
        assert!(!Action::Text {
            text: "a".repeat(2049)
        }
        .validate(false));
        // Each U+1F600 emoji is 2 UTF-16 code units.
        assert!(Action::Text {
            text: "😀".repeat(1024)
        }
        .validate(false));
        assert!(!Action::Text {
            text: "😀".repeat(1025)
        }
        .validate(false));
        assert!(!Action::Text {
            text: "hi\0there".into()
        }
        .validate(false));
    }

    #[test]
    fn launch_and_output_validation() {
        assert!(!Action::Launch {
            target: "   ".into()
        }
        .validate(false));
        assert!(!Action::Launch {
            target: "app\0.exe".into()
        }
        .validate(false));
        assert!(!Action::Launch {
            target: "a".repeat(2049)
        }
        .validate(false));
        assert!(Action::Launch {
            target: "notepad.exe".into()
        }
        .validate(false));

        assert!(!Action::Output {
            device: "".into()
        }
        .validate(false));
        assert!(!Action::Output {
            device: "d".repeat(513)
        }
        .validate(false));
        assert!(Action::Output {
            device: "Speakers".into()
        }
        .validate(false));
    }

    #[test]
    fn app_volume_rejects_path_separators_and_bad_levels() {
        assert!(Action::AppVolume {
            app: "spotify.exe".into(),
            operation: VolumeOp::Set,
            value: Some(0.5),
        }
        .validate(false));
        assert!(!Action::AppVolume {
            app: "dir/spotify.exe".into(),
            operation: VolumeOp::Set,
            value: Some(0.5),
        }
        .validate(false));
        assert!(!Action::AppVolume {
            app: r"dir\spotify.exe".into(),
            operation: VolumeOp::Set,
            value: Some(0.5),
        }
        .validate(false));
        assert!(!Action::AppVolume {
            app: "spotify.exe".into(),
            operation: VolumeOp::Set,
            value: Some(1.1),
        }
        .validate(false));
        assert!(!Action::AppVolume {
            app: "spotify.exe".into(),
            operation: VolumeOp::Set,
            value: Some(f32::NAN),
        }
        .validate(false));
        assert!(!Action::AppVolume {
            app: "a".repeat(261),
            operation: VolumeOp::Mute,
            value: None,
        }
        .validate(false));
    }

    #[test]
    fn volume_and_slider_validation() {
        assert!(Action::Volume {
            operation: VolumeOp::Set,
            value: Some(0.0),
        }
        .validate(false));
        assert!(Action::Volume {
            operation: VolumeOp::Set,
            value: Some(1.0),
        }
        .validate(false));
        assert!(!Action::Volume {
            operation: VolumeOp::Set,
            value: Some(-0.01),
        }
        .validate(false));

        let mut set_vol = Action::Volume {
            operation: VolumeOp::Set,
            value: None,
        };
        assert!(set_vol.slider(0.75));
        assert!(!set_vol.slider(1.5));

        let mut mute = Action::MicMute { push_to_talk: false };
        assert!(!mute.slider(0.5));
    }

    #[test]
    fn command_validation() {
        assert!(Action::Command {
            program: "cmd".into(),
            args: vec!["/c".into(), "echo".into()],
            cwd: Some("C:\\Windows".into()),
        }
        .validate(false));
        assert!(!Action::Command {
            program: "cmd".into(),
            args: vec![],
            cwd: Some("  ".into()),
        }
        .validate(false));
        assert!(!Action::Command {
            program: "  ".into(),
            args: vec![],
            cwd: None,
        }
        .validate(false));
        assert!(!Action::Command {
            program: "cmd".into(),
            args: vec!["arg".into(); 33],
            cwd: None,
        }
        .validate(false));
        assert!(!Action::Command {
            program: "cmd".into(),
            args: vec!["bad\0arg".into()],
            cwd: None,
        }
        .validate(false));
        assert!(!Action::Command {
            program: "cmd".into(),
            args: vec!["x".repeat(2049)],
            cwd: None,
        }
        .validate(false));
    }

    #[test]
    fn sequence_and_delay_validation() {
        // Delay is only valid inside a sequence and capped at 10_000ms per step.
        assert!(!Action::Delay { ms: 100 }.validate(false));
        assert!(Action::Delay { ms: 10_000 }.validate(true));
        assert!(!Action::Delay { ms: 10_001 }.validate(true));

        // Empty and oversized sequences are rejected.
        assert!(!Action::Sequence { steps: vec![] }.validate(false));
        assert!(!Action::Sequence {
            steps: vec![Action::MicMute { push_to_talk: false }; 33],
        }
        .validate(false));

        // Nested sequences are rejected.
        assert!(!Action::Sequence {
            steps: vec![Action::Sequence {
                steps: vec![Action::MicMute { push_to_talk: false }],
            }],
        }
        .validate(false));

        // Total delay cap is 30_000ms.
        assert!(Action::Sequence {
            steps: vec![
                Action::Delay { ms: 10_000 },
                Action::Delay { ms: 10_000 },
                Action::Delay { ms: 10_000 },
            ],
        }
        .validate(false));
        assert!(!Action::Sequence {
            steps: vec![
                Action::Delay { ms: 10_000 },
                Action::Delay { ms: 10_000 },
                Action::Delay { ms: 10_000 },
                Action::Delay { ms: 1 },
            ],
        }
        .validate(false));
    }

    #[test]
    fn valid_id_checks() {
        assert!(valid_id("tile_1-abc"));
        assert!(valid_id(&"a".repeat(64)));
        assert!(!valid_id(""));
        assert!(!valid_id(&"a".repeat(65)));
        assert!(!valid_id("bad id"));
        assert!(!valid_id("bad/id"));
    }

    #[test]
    fn new_actions_validation() {
        assert!(Action::MicVolume {
            operation: VolumeOp::Set,
            value: Some(0.5),
        }
        .validate(false));
        assert!(!Action::MicVolume {
            operation: VolumeOp::Set,
            value: Some(1.5),
        }
        .validate(false));
        assert!(Action::Input {
            device: "mic-1".into(),
        }
        .validate(false));
        assert!(!Action::Input { device: "".into() }.validate(false));
        assert!(Action::Focus {
            app: "obs64.exe".into(),
        }
        .validate(false));
        assert!(!Action::Focus {
            app: "dir/obs64.exe".into(),
        }
        .validate(false));
        assert!(Action::Clipboard {
            text: "hello\nworld".into(),
        }
        .validate(false));
        assert!(!Action::Clipboard {
            text: "a\0b".into(),
        }
        .validate(false));
        assert!(Action::Brightness {
            operation: VolumeOp::Set,
            value: Some(0.8),
        }
        .validate(false));
        assert!(!Action::Brightness {
            operation: VolumeOp::Mute,
            value: None,
        }
        .validate(false));
        assert!(Action::Webhook {
            url: "http://127.0.0.1:8080/hook".into(),
            method: WebhookMethod::Post,
        }
        .validate(false));
        assert!(!Action::Webhook {
            url: "ftp://example.com".into(),
            method: WebhookMethod::Get,
        }
        .validate(false));
    }
}
