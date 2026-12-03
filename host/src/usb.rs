use anyhow::{Context, Result, anyhow, bail};
use std::{
    env,
    path::{Path, PathBuf},
    process::Output,
    time::Duration,
};
use tokio::{process::Command, time};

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

fn existing_mapping(list: &[u8], endpoint: &str) -> Option<bool> {
    String::from_utf8_lossy(list).lines().find_map(|line| {
        let mut fields = line.split_whitespace().rev();
        let local = fields.next()?;
        let remote = fields.next()?;
        (remote == endpoint).then_some(local == endpoint)
    })
}

pub async fn forward(port: u16) -> Result<()> {
    let executable = adb_path()?;
    let device = adb(&executable, &["-d", "get-serialno"]).await?;
    if !device.status.success() {
        return Err(device_error(&device));
    }
    let serial = String::from_utf8_lossy(&device.stdout);
    let serial = serial.trim();
    anyhow::ensure!(
        !serial.is_empty() && serial != "unknown" && !serial.chars().any(char::is_whitespace),
        "Could not identify the USB phone"
    );
    let endpoint = format!("tcp:{port}");
    let reverse = adb(
        &executable,
        &["-s", serial, "reverse", "--no-rebind", &endpoint, &endpoint],
    )
    .await?;
    if reverse.status.success() {
        return Ok(());
    }
    let list = adb(&executable, &["-s", serial, "reverse", "--list"]).await?;
    if !list.status.success() {
        return Err(device_error(&reverse));
    }
    match existing_mapping(&list.stdout, &endpoint) {
        Some(true) => Ok(()),
        Some(false) => bail!("USB port is in use. Change the Dekta port."),
        None => bail!("Could not set up USB forwarding"),
    }
}

#[cfg(test)]
mod tests {
    use super::existing_mapping;

    #[test]
    fn checks_the_phone_port_and_its_destination() {
        let mapping = b"UsbFfs tcp:48261 tcp:48262\nUsbFfs tcp:48263 tcp:48263\n";
        assert_eq!(existing_mapping(mapping, "tcp:48261"), Some(false));
        assert_eq!(existing_mapping(mapping, "tcp:48262"), None);
        assert_eq!(existing_mapping(mapping, "tcp:48263"), Some(true));
    }
}
