use anyhow::{Context, Result, anyhow, bail};
use serde::Serialize;
use std::{
    collections::HashSet,
    env,
    path::{Path, PathBuf},
    process::Output,
    sync::{LazyLock, Mutex},
    time::Duration,
};
use tokio::{process::Command, time};

static ACTIVE_FORWARDS: LazyLock<Mutex<HashSet<(String, u16)>>> =
    LazyLock::new(|| Mutex::new(HashSet::new()));

#[derive(Clone, Debug, PartialEq, Eq, Serialize)]
pub struct UsbDevice {
    pub serial: String,
    pub model: Option<String>,
}

#[derive(Debug, PartialEq, Eq)]
pub enum ForwardOutcome {
    Forwarded(String),
    Multiple(Vec<UsbDevice>),
}

fn adb_path() -> Result<PathBuf> {
    let installed = ["ANDROID_HOME", "ANDROID_SDK_ROOT"]
        .into_iter()
        .filter_map(env::var_os)
        .map(PathBuf::from);
    let default_sdk =
        env::var_os("LOCALAPPDATA").map(|root| PathBuf::from(root).join("Android").join("Sdk"));
    let search_path = env::var_os("PATH").unwrap_or_default();
    installed
        .chain(default_sdk)
        .map(|sdk| sdk.join("platform-tools").join("adb.exe"))
        .chain(env::split_paths(&search_path).map(|dir| dir.join("adb.exe")))
        .find(|path| path.is_absolute() && path.is_file())
        .context("Install Android SDK Platform-Tools")
}

async fn adb(executable: &Path, args: &[&str]) -> Result<Output> {
    let mut command = Command::new(executable);
    command
        .args(args)
        .env_remove("ADB_SERVER_SOCKET")
        .env_remove("ANDROID_ADB_SERVER_ADDRESS")
        .env_remove("ANDROID_ADB_SERVER_PORT")
        .kill_on_drop(true)
        .creation_flags(0x0800_0000); // CREATE_NO_WINDOW
    time::timeout(Duration::from_secs(6), command.output())
        .await
        .context("USB connection timed out")?
        .context("Could not start ADB")
}

fn device_error(output: &Output) -> anyhow::Error {
    let message = String::from_utf8_lossy(&output.stderr).to_ascii_lowercase();
    if message.contains("unauthorized") {
        anyhow!("Allow USB debugging on your phone")
    } else if message.contains("more than one") {
        anyhow!("Connect one USB phone")
    } else if message.contains("offline") {
        anyhow!("Reconnect your USB phone")
    } else if message.contains("no devices")
        || message.contains("no device")
        || message.contains("not found")
    {
        anyhow!("Connect a phone with USB debugging")
    } else {
        anyhow!("Could not connect to the USB phone")
    }
}

fn is_usb_device(serial: &str, tokens: &[&str]) -> bool {
    if tokens.iter().any(|token| token.starts_with("usb:")) {
        return true;
    }
    !serial.starts_with("emulator-") && !serial.contains(':') && !serial.contains("._adb-")
}

fn parse_usb_devices(list: &[u8]) -> (Vec<UsbDevice>, bool, bool) {
    let mut ready = Vec::new();
    let mut saw_unauthorized = false;
    let mut saw_offline = false;
    for line in String::from_utf8_lossy(list).lines() {
        let trimmed = line.trim();
        if trimmed.is_empty()
            || trimmed.starts_with('*')
            || trimmed.starts_with("List of devices")
        {
            continue;
        }
        let mut parts = trimmed.split_whitespace();
        let Some(serial) = parts.next() else {
            continue;
        };
        let Some(state) = parts.next() else {
            continue;
        };
        let tokens: Vec<_> = parts.collect();
        if !is_usb_device(serial, &tokens) {
            continue;
        }
        match state {
            "device" => {
                let model = tokens
                    .iter()
                    .find_map(|token| token.strip_prefix("model:"))
                    .map(|raw| raw.replace('_', " "))
                    .filter(|name| !name.is_empty());
                ready.push(UsbDevice {
                    serial: serial.to_owned(),
                    model,
                });
            }
            "unauthorized" => saw_unauthorized = true,
            "offline" => saw_offline = true,
            _ => {}
        }
    }
    (ready, saw_unauthorized, saw_offline)
}

async fn list_usb_devices(executable: &Path) -> Result<Vec<UsbDevice>> {
    let output = adb(executable, &["devices", "-l"]).await?;
    if !output.status.success() {
        return Err(device_error(&output));
    }
    let (ready, saw_unauthorized, saw_offline) = parse_usb_devices(&output.stdout);
    if ready.is_empty() {
        if saw_unauthorized {
            bail!("Allow USB debugging on your phone");
        } else if saw_offline {
            bail!("Reconnect your USB phone");
        } else {
            bail!("Connect a phone with USB debugging");
        }
    }
    Ok(ready)
}

fn existing_mapping(list: &[u8], endpoint: &str) -> Option<bool> {
    String::from_utf8_lossy(list).lines().find_map(|line| {
        let mut fields = line.split_whitespace().rev();
        let local = fields.next()?;
        let remote = fields.next()?;
        (remote == endpoint).then_some(local == endpoint)
    })
}

fn record_forward(serial: &str, port: u16) {
    if let Ok(mut forwards) = ACTIVE_FORWARDS.lock() {
        forwards.insert((serial.to_owned(), port));
    }
}

pub async fn forward(port: u16, selected_serial: Option<&str>) -> Result<ForwardOutcome> {
    let executable = adb_path()?;
    let serial = match selected_serial {
        Some(serial) => {
            let serial = serial.trim();
            anyhow::ensure!(
                !serial.is_empty()
                    && serial != "unknown"
                    && !serial.chars().any(char::is_whitespace),
                "Could not identify the USB phone"
            );
            serial.to_owned()
        }
        None => {
            let mut devices = list_usb_devices(&executable).await?;
            if devices.len() > 1 {
                return Ok(ForwardOutcome::Multiple(devices));
            }
            devices.remove(0).serial
        }
    };
    let endpoint = format!("tcp:{port}");
    let reverse = adb(
        &executable,
        &["-s", &serial, "reverse", "--no-rebind", &endpoint, &endpoint],
    )
    .await?;
    if reverse.status.success() {
        record_forward(&serial, port);
        return Ok(ForwardOutcome::Forwarded(serial));
    }
    let list = adb(&executable, &["-s", &serial, "reverse", "--list"]).await?;
    if !list.status.success() {
        return Err(device_error(&reverse));
    }
    match existing_mapping(&list.stdout, &endpoint) {
        Some(true) => {
            record_forward(&serial, port);
            Ok(ForwardOutcome::Forwarded(serial))
        }
        Some(false) => bail!("USB port is in use. Change the Dekta port."),
        None => bail!("Could not set up USB forwarding"),
    }
}

pub async fn cleanup_port(port: u16) {
    let targets: Vec<String> = {
        let Ok(mut forwards) = ACTIVE_FORWARDS.lock() else {
            return;
        };
        let matching: Vec<_> = forwards
            .iter()
            .filter(|(_, p)| *p == port)
            .cloned()
            .collect();
        for entry in &matching {
            forwards.remove(entry);
        }
        matching.into_iter().map(|(serial, _)| serial).collect()
    };
    if targets.is_empty() {
        return;
    }
    let Ok(executable) = adb_path() else {
        return;
    };
    let endpoint = format!("tcp:{port}");
    for serial in targets {
        let _ = adb(&executable, &["-s", &serial, "reverse", "--remove", &endpoint]).await;
    }
}

pub async fn cleanup_all() {
    let targets: Vec<(String, u16)> = {
        let Ok(mut forwards) = ACTIVE_FORWARDS.lock() else {
            return;
        };
        forwards.drain().collect()
    };
    if targets.is_empty() {
        return;
    }
    let Ok(executable) = adb_path() else {
        return;
    };
    for (serial, port) in targets {
        let endpoint = format!("tcp:{port}");
        let _ = adb(&executable, &["-s", &serial, "reverse", "--remove", &endpoint]).await;
    }
}

#[cfg(test)]
mod tests {
    use super::{UsbDevice, existing_mapping, parse_usb_devices};

    #[test]
    fn checks_the_phone_port_and_its_destination() {
        let mapping = b"UsbFfs tcp:48261 tcp:48262\nUsbFfs tcp:48263 tcp:48263\n";
        assert_eq!(existing_mapping(mapping, "tcp:48261"), Some(false));
        assert_eq!(existing_mapping(mapping, "tcp:48262"), None);
        assert_eq!(existing_mapping(mapping, "tcp:48263"), Some(true));
    }

    #[test]
    fn parses_multiple_usb_devices_and_filters_emulators_and_wifi() {
        let output = b"\
List of devices attached
* daemon started successfully
RFCW1234567\tdevice product:panther model:Pixel_7 device:panther transport_id:1
emulator-5554\tdevice product:sdk_gphone64_x86_64 model:sdk_gphone device:generic transport_id:2
192.168.1.50:5555\tdevice product:bar model:Wireless_Phone transport_id:3
ABCD9876543\tdevice usb:1-2 product:husky model:Pixel_8_Pro transport_id:4
UNAUTH11111\tunauthorized usb:1-3 transport_id:5
";
        let (ready, unauth, offline) = parse_usb_devices(output);
        assert_eq!(
            ready,
            vec![
                UsbDevice {
                    serial: "RFCW1234567".into(),
                    model: Some("Pixel 7".into()),
                },
                UsbDevice {
                    serial: "ABCD9876543".into(),
                    model: Some("Pixel 8 Pro".into()),
                },
            ]
        );
        assert!(unauth);
        assert!(!offline);
    }
}
