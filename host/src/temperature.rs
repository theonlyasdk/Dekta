use crate::desktop::Com;
use nvml_wrapper::{Nvml, enum_wrappers::device::TemperatureSensor};
use serde::Deserialize;
use std::{
    ffi::OsString,
    os::windows::ffi::OsStringExt,
    path::PathBuf,
    time::{Duration, Instant},
};
use tauri::async_runtime::{JoinHandle, spawn, spawn_blocking};
use tokio::{sync::watch, time};
use windows::Win32::System::SystemInformation::GetSystemDirectoryW;
use wmi::WMIConnection;

#[derive(Clone, Copy, Default)]
pub(crate) struct Temperatures {
    pub cpu: Option<f32>,
    pub gpu: Option<f32>,
}

pub(crate) struct Monitor {
    readings: watch::Receiver<Temperatures>,
    task: JoinHandle<()>,
}

impl Monitor {
    pub fn start() -> Self {
        let (sender, readings) = watch::channel(Temperatures::default());
        let task = spawn(async move {
            let mut sampler = None;
            let mut ticks = time::interval(Duration::from_secs(5));
            ticks.set_missed_tick_behavior(time::MissedTickBehavior::Skip);
            loop {
                ticks.tick().await;
                let result = spawn_blocking(move || {
                    let mut sampler = sampler.unwrap_or_else(Sampler::new);
                    let temperatures = sampler.sample();
                    (sampler, temperatures)
                })
                .await;
                let Ok((next, temperatures)) = result else {
                    return;
                };
                sampler = Some(next);
                sender.send_replace(temperatures);
            }
        });
        Self { readings, task }
    }

    pub fn latest(&self) -> Temperatures {
        *self.readings.borrow()
    }
}

impl Drop for Monitor {
    fn drop(&mut self) {
        self.task.abort();
    }
}

struct Sampler {
    nvidia: Option<Nvml>,
    retry_monitor_at: Instant,
}

impl Sampler {
    fn new() -> Self {
        Self {
            nvidia: open_nvml(),
            retry_monitor_at: Instant::now(),
        }
    }

    fn sample(&mut self) -> Temperatures {
        let mut temperatures = Temperatures::default();
        if Instant::now() >= self.retry_monitor_at {
            match monitor_temperatures() {
                Some(readings) => temperatures = readings,
                None => self.retry_monitor_at = Instant::now() + Duration::from_secs(30),
            }
        }
        if let Some(nvidia) = &self.nvidia {
            let count = nvidia.device_count().unwrap_or(0);
            temperatures.gpu = (0..count)
                .filter_map(|index| nvidia.device_by_index(index).ok())
                .filter_map(|device| device.temperature(TemperatureSensor::Gpu).ok())
                .filter_map(|value| checked_temperature(value as f32))
                .chain(temperatures.gpu)
                .reduce(f32::max);
        }
        temperatures
    }
}

fn open_nvml() -> Option<Nvml> {
    let mut buffer = [0; 260];
    // Use the installed driver locations, never the app's working directory.
    let len = unsafe { GetSystemDirectoryW(Some(&mut buffer)) } as usize;
    let system = (0 < len && len < buffer.len())
        .then(|| PathBuf::from(OsString::from_wide(&buffer[..len])).join("nvml.dll"));
    let legacy = std::env::var_os("ProgramW6432")
        .or_else(|| std::env::var_os("ProgramFiles"))
        .map(PathBuf::from)
        .filter(|path| path.is_absolute())
        .map(|path| path.join("NVIDIA Corporation/NVSMI/nvml.dll"));
    system.into_iter().chain(legacy).find_map(|path| {
        if !path.is_file() {
            return None;
        }
        Nvml::builder().lib_path(path.as_os_str()).init().ok()
    })
}

#[derive(Deserialize)]
#[serde(rename_all = "PascalCase")]
struct Hardware {
    identifier: String,
    hardware_type: String,
}

#[derive(Deserialize)]
#[serde(rename_all = "PascalCase")]
struct Sensor {
    name: String,
    parent: String,
    value: Option<f32>,
}

fn monitor_temperatures() -> Option<Temperatures> {
    let _com = Com::init().ok()?;
    let wmi = WMIConnection::with_namespace_path("ROOT\\LibreHardwareMonitor").ok()?;
    let hardware: Vec<Hardware> = wmi
        .raw_query("SELECT Identifier, HardwareType FROM Hardware")
        .ok()?;
    let sensors: Vec<Sensor> = wmi
        .raw_query("SELECT Name, Parent, Value FROM Sensor WHERE SensorType = 'Temperature'")
        .ok()?;
    Some(select_readings(&hardware, &sensors))
}

fn checked_temperature(value: f32) -> Option<f32> {
    ((-50.0..=150.0).contains(&value) && value != 0.0).then_some(value)
}

fn select_readings(hardware: &[Hardware], sensors: &[Sensor]) -> Temperatures {
    let mut result = Temperatures::default();
    for device in hardware {
        let mut package = None;
        let mut core = None;
        for sensor in sensors
            .iter()
            .filter(|sensor| sensor.parent == device.identifier)
        {
            let Some(value) = sensor.value.and_then(checked_temperature) else {
                continue;
            };
            let name = sensor.name.to_ascii_lowercase();
            match device.hardware_type.as_str() {
                "Cpu" => match name.as_str() {
                    "cpu package" | "core (tctl/tdie)" | "cpu (tctl/tdie)" | "cpu tdie"
                    | "cpu die (average)" => {
                        package = Some(package.map_or(value, |v: f32| v.max(value)))
                    }
                    "core average" => core = Some(core.map_or(value, |v: f32| v.max(value))),
                    _ => {}
                },
                "GpuNvidia" | "GpuAmd" | "GpuIntel"
                    if matches!(name.as_str(), "gpu core" | "gpu temperature") =>
                {
                    result.gpu = Some(result.gpu.map_or(value, |v| v.max(value)));
                }
                _ => {}
            }
        }
        if let Some(value) = package.or(core) {
            result.cpu = Some(result.cpu.map_or(value, |v| v.max(value)));
        }
    }
    result
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn chooses_package_and_core_readings_from_matching_hardware() {
        let hardware = [
            Hardware {
                identifier: "/cpu/0".into(),
                hardware_type: "Cpu".into(),
            },
            Hardware {
                identifier: "/gpu/0".into(),
                hardware_type: "GpuAmd".into(),
            },
        ];
        let sensors = [
            Sensor {
                name: "CPU Package".into(),
                parent: "/cpu/0".into(),
                value: Some(58.5),
            },
            Sensor {
                name: "Core Average".into(),
                parent: "/cpu/0".into(),
                value: Some(47.0),
            },
            Sensor {
                name: "GPU Core".into(),
                parent: "/gpu/0".into(),
                value: Some(56.0),
            },
            Sensor {
                name: "GPU Hot Spot".into(),
                parent: "/gpu/0".into(),
                value: Some(81.0),
            },
            Sensor {
                name: "CPU Package".into(),
                parent: "/mainboard".into(),
                value: Some(70.0),
            },
        ];
        let temperatures = select_readings(&hardware, &sensors);
        assert_eq!(temperatures.cpu, Some(58.5));
        assert_eq!(temperatures.gpu, Some(56.0));
        assert_eq!(checked_temperature(f32::NAN), None);
    }
}
