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
        message: &'static str,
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
