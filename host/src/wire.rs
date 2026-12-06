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
    MicMute,
    Output {
        device: String,
    },
    Command {
        program: String,
        args: Vec<String>,
    },
    Window {
        operation: WindowOp,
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
    Stop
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
    Close
});
operation!(PowerOp { Lock, Sleep });

fn string(value: &str, max: usize) -> bool {
    !value.trim().is_empty() && value.chars().count() <= max && !value.contains('\0')
}

pub fn level(value: f32) -> bool {
    (0.0..=1.0).contains(&value)
}

impl Action {
    pub fn validate(&self, inside_sequence: bool) -> bool {
        match self {
            Self::Hotkey { keys } => {
                (1..=8).contains(&keys.len()) && keys.iter().all(|key| (1..=254).contains(key))
            }
            Self::Text { text } => text.encode_utf16().count() <= 2048 && !text.contains('\0'),
            Self::Launch { target } => string(target, 2048),
            Self::AppVolume { app, value, .. } => {
                string(app, 260) && !app.contains(['/', '\\']) && value.is_none_or(level)
            }
            Self::Volume { value, .. } => value.is_none_or(level),
            Self::Output { device } => string(device, 512),
            Self::Command { program, args } => {
                string(program, 2048)
                    && args.len() <= 32
                    && args
                        .iter()
                        .all(|arg| arg.chars().count() <= 2048 && !arg.contains('\0'))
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
    pub mic_muted: Option<bool>,
    pub paused: bool,
    pub output_id: Option<String>,
    pub outputs: Vec<Output>,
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
    pub cpu_brand: String,
    pub swap_used_bytes: u64,
    pub swap_total_bytes: u64,
    pub gpu_engine: String,
    pub disks: Vec<DiskInfo>,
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
    Stats(Stats),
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
        assert!(!Action::Hotkey { keys: vec![] }.validate(false));
        assert!(Action::Hotkey { keys: vec![1, 254] }.validate(false));
        assert!(Action::Hotkey { keys: vec![65; 8] }.validate(false));
        assert!(!Action::Hotkey { keys: vec![65; 9] }.validate(false));
        assert!(!Action::Hotkey { keys: vec![0] }.validate(false));
        assert!(!Action::Hotkey { keys: vec![255] }.validate(false));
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

        let mut mute = Action::MicMute;
        assert!(!mute.slider(0.5));
    }

    #[test]
    fn command_validation() {
        assert!(Action::Command {
            program: "cmd".into(),
            args: vec!["/c".into(), "echo".into()],
        }
        .validate(false));
        assert!(!Action::Command {
            program: "  ".into(),
            args: vec![],
        }
        .validate(false));
        assert!(!Action::Command {
            program: "cmd".into(),
            args: vec!["arg".into(); 33],
        }
        .validate(false));
        assert!(!Action::Command {
            program: "cmd".into(),
            args: vec!["bad\0arg".into()],
        }
        .validate(false));
        assert!(!Action::Command {
            program: "cmd".into(),
            args: vec!["x".repeat(2049)],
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
            steps: vec![Action::MicMute; 33],
        }
        .validate(false));

        // Nested sequences are rejected.
        assert!(!Action::Sequence {
            steps: vec![Action::Sequence {
                steps: vec![Action::MicMute],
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
}
