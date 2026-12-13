use super::{audio, media, window};
use crate::{
    net::Host,
    wire::{DiskInfo, Event, Stats},
};
use std::{
    collections::BTreeSet,
    mem::{MaybeUninit, size_of},
    sync::{Arc, atomic::Ordering},
    time::{Duration, Instant},
};
use sysinfo::{CpuRefreshKind, Disks, MemoryRefreshKind, Networks, RefreshKind, System};
use windows::{
    Win32::System::Performance::{
        PDH_FMT_COUNTERVALUE_ITEM_W, PDH_FMT_DOUBLE, PDH_FMT_LARGE, PDH_HCOUNTER, PDH_HQUERY,
        PdhAddEnglishCounterW, PdhCloseQuery, PdhCollectQueryData, PdhGetFormattedCounterArrayW,
        PdhOpenQueryW,
    },
    core::{PCWSTR, w},
};

struct Gpu {
    query: PDH_HQUERY,
    counter: PDH_HCOUNTER,
    dedicated: PDH_HCOUNTER,
    shared: PDH_HCOUNTER,
    adapters: Vec<crate::performance::GpuAdapter>,
    buf: Vec<MaybeUninit<PDH_FMT_COUNTERVALUE_ITEM_W>>,
    engines: Vec<(usize, usize, f64)>,
    last_engine: Vec<u16>,
    last_label: String,
}

// PDH query handles have no thread affinity and this owner serializes access.
unsafe impl Send for Gpu {}

impl Gpu {
    fn new() -> Option<Self> {
        let mut gpu = Self {
            query: PDH_HQUERY::default(),
            counter: PDH_HCOUNTER::default(),
            dedicated: PDH_HCOUNTER::default(),
            shared: PDH_HCOUNTER::default(),
            adapters: crate::performance::gpu_adapters(),
            buf: Vec::new(),
            engines: Vec::new(),
            last_engine: Vec::new(),
            last_label: String::new(),
        };
        unsafe {
            if PdhOpenQueryW(PCWSTR::null(), 0, &mut gpu.query) != 0 {
                return None;
            }
            let counters = [
                (w!("\\GPU Engine(*)\\Utilization Percentage"), &mut gpu.counter),
                (w!("\\GPU Adapter Memory(*)\\Dedicated Usage"), &mut gpu.dedicated),
                (w!("\\GPU Adapter Memory(*)\\Shared Usage"), &mut gpu.shared),
            ];
            for (name, handle) in counters {
                if PdhAddEnglishCounterW(gpu.query, name, 0, handle) != 0 {
                    *handle = PDH_HCOUNTER::default();
                }
            }
            PdhCollectQueryData(gpu.query);
        }
        Some(gpu)
    }

    fn sample(&mut self) -> Option<(f32, String)> {
        for adapter in &mut self.adapters {
            adapter.stats.usage = None;
            adapter.stats.engines.clear();
            adapter.stats.dedicated_used_bytes = None;
            adapter.stats.shared_used_bytes = None;
        }
        // SAFETY: This query is opened and owned by the sampler.
        if unsafe { PdhCollectQueryData(self.query) } != 0 {
            return None;
        }
        let usage = self.engine_sample();
        self.memory_sample(self.dedicated, |stats| &mut stats.dedicated_used_bytes);
        self.memory_sample(self.shared, |stats| &mut stats.shared_used_bytes);
        usage
    }

    fn engine_sample(&mut self) -> Option<(f32, String)> {
        const LUID: [u16; 6] = [
            b'_' as u16,
            b'l' as u16,
            b'u' as u16,
            b'i' as u16,
            b'd' as u16,
            b'_' as u16,
        ];
        const ENGTYPE: [u16; 8] = [
            b'e' as u16,
            b'n' as u16,
            b'g' as u16,
            b't' as u16,
            b'y' as u16,
            b'p' as u16,
            b'e' as u16,
            b'_' as u16,
        ];

        let mut bytes = 0;
        let mut count = 0;
        unsafe {
            if self.counter.is_invalid() {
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
                for adapter in &mut self.adapters {
                    adapter.stats.usage = Some(0.0);
                }
                return Some((0.0, String::new()));
            }
            let needed = (bytes as usize).div_ceil(size_of::<PDH_FMT_COUNTERVALUE_ITEM_W>());
            if self.buf.len() < needed {
                self.buf
                    .resize(needed, MaybeUninit::<PDH_FMT_COUNTERVALUE_ITEM_W>::uninit());
            }
            let ptr = self.buf.as_mut_ptr().cast::<PDH_FMT_COUNTERVALUE_ITEM_W>();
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
            let base = self.buf.as_ptr().cast::<u16>();
            let items = std::slice::from_raw_parts(ptr, count as usize);
            self.engines.clear();
            for item in items {
                if item.FmtValue.CStatus > 1 || item.szName.0.is_null() {
                    continue;
                }
                let name_ptr = item.szName.0;
                let mut len = 0usize;
                while *name_ptr.add(len) != 0 {
                    len += 1;
                }
                let slice = std::slice::from_raw_parts(name_ptr, len);
                let engine_slice = slice
                    .windows(LUID.len())
                    .position(|w| w == LUID)
                    .map_or(slice, |pos| &slice[pos + LUID.len()..]);
                let offset = engine_slice.as_ptr().offset_from(base) as usize;
                let engine_len = engine_slice.len();
                if let Some((_, _, total)) = self.engines.iter_mut().find(|(o, l, _)| {
                    *l == engine_len && std::slice::from_raw_parts(base.add(*o), *l) == engine_slice
                }) {
                    *total += item.FmtValue.Anonymous.doubleValue;
                } else {
                    self.engines
                        .push((offset, engine_len, item.FmtValue.Anonymous.doubleValue));
                }
            }
            let (top_offset, top_len, max_val) = self
                .engines
                .iter()
                .copied()
                .max_by(|a, b| a.2.total_cmp(&b.2))
                .unwrap_or((0, 0, 0.0));
            for adapter in &mut self.adapters {
                adapter.stats.usage = Some(0.0);
            }
            for &(offset, length, total) in &self.engines {
                let instance = std::slice::from_raw_parts(base.add(offset), length);
                // The existing aggregation keys start immediately after the "luid_" marker.
                let instance = String::from_utf16_lossy(instance);
                let Some((id, kind)) = instance.split_once("_engtype_") else {
                    continue;
                };
                let Some(luid) = crate::performance::counter_luid(id) else {
                    continue;
                };
                let Some(adapter) = self.adapters.iter_mut().find(|adapter| adapter.luid == luid) else {
                    continue;
                };
                let usage = (total / 100.0).clamp(0.0, 1.0) as f32;
                adapter.stats.usage = Some(adapter.stats.usage.unwrap_or(0.0).max(usage));
                if let Some(engine) = adapter.stats.engines.iter_mut().find(|engine| engine.name == kind) {
                    engine.usage = engine.usage.max(usage);
                } else {
                    adapter.stats.engines.push(crate::wire::GpuEngineUsage { name: kind.into(), usage });
                }
            }
            let pct = (max_val / 100.0).clamp(0.0, 1.0) as f32;
            let engine_label = if pct >= 0.01 && top_len > 0 {
                let top_slice = std::slice::from_raw_parts(base.add(top_offset), top_len);
                let kind_slice = top_slice
                    .windows(ENGTYPE.len())
                    .position(|w| w == ENGTYPE)
                    .map_or(top_slice, |pos| &top_slice[pos + ENGTYPE.len()..]);
                if kind_slice != self.last_engine.as_slice() {
                    self.last_engine.clear();
                    self.last_engine.extend_from_slice(kind_slice);
                    self.last_label = String::from_utf16_lossy(kind_slice);
                }
                self.last_label.clone()
            } else {
                String::new()
            };
            Some((pct, engine_label))
        }
    }

    fn memory_sample(
        &mut self,
        counter: PDH_HCOUNTER,
        field: fn(&mut crate::wire::GpuAdapterStats) -> &mut Option<u64>,
    ) {
        if counter.is_invalid() {
            return;
        }
        let mut bytes = 0;
        let mut count = 0;
        // SAFETY: PDH fills an aligned buffer and supplies the instance string and item count.
        unsafe {
            PdhGetFormattedCounterArrayW(counter, PDH_FMT_LARGE, &mut bytes, &mut count, None);
            if bytes == 0 {
                return;
            }
            let needed = (bytes as usize).div_ceil(size_of::<PDH_FMT_COUNTERVALUE_ITEM_W>());
            if self.buf.len() < needed {
                self.buf.resize(needed, MaybeUninit::uninit());
            }
            let ptr = self.buf.as_mut_ptr().cast::<PDH_FMT_COUNTERVALUE_ITEM_W>();
            if PdhGetFormattedCounterArrayW(counter, PDH_FMT_LARGE, &mut bytes, &mut count, Some(ptr)) != 0 {
                return;
            }
            for item in std::slice::from_raw_parts(ptr, count as usize) {
                if item.FmtValue.CStatus > 1 || item.szName.0.is_null() {
                    continue;
                }
                let instance = String::from_utf16_lossy(item.szName.as_wide());
                if let Some(luid) = crate::performance::counter_luid(&instance)
                    && let Some(adapter) = self.adapters.iter_mut().find(|adapter| adapter.luid == luid)
                    && let Ok(bytes) = u64::try_from(item.FmtValue.Anonymous.largeValue)
                {
                    let usage = field(&mut adapter.stats);
                    *usage = Some(usage.unwrap_or(0).saturating_add(bytes));
                }
            }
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

pub fn start_telemetry(host: Arc<Host>) {
    let mut fg_rx = window::spawn_foreground_hook(&host);
    audio::spawn_audio_monitor(host.clone());
    media::spawn_media_monitor(host.clone());

    tauri::async_runtime::spawn(async move {
        // Keep interface baselines across idle periods so traffic during those
        // periods is included in the session totals when sampling resumes.
        let mut networks = NetworkSampler::new();
        loop {
            while host.listeners.load(Ordering::Acquire) == 0 {
                host.wake.notified().await;
            }
            fg_rx.borrow_and_update();
            let mut pid = window::foreground().1;
            host.publish(Event::ForegroundApp {
                name: window::process_name(pid).unwrap_or_default(),
            });

            let mut sampler = SystemSampler::new();
            let temperatures = crate::temperature::Monitor::start();
            let mut interval = tokio::time::interval(Duration::from_secs(1));
            interval.set_missed_tick_behavior(tokio::time::MissedTickBehavior::Skip);
            // Rate counters need two observations. The constructor primes them.
            interval.reset();
            while host.listeners.load(Ordering::Acquire) > 0 {
                tokio::select! {
                    _ = host.wake.notified() => {}
                    Ok(()) = fg_rx.changed() => {
                        if host.listeners.load(Ordering::Acquire) > 0 {
                            let current_pid = window::foreground().1;
                            if current_pid != pid {
                                pid = current_pid;
                                host.publish(Event::ForegroundApp {
                                    name: window::process_name(pid).unwrap_or_default(),
                                });
                            }
                        }
                    }
                    tick = interval.tick() => {
                        if host.listeners.load(Ordering::Acquire) > 0 {
                            let mut stats = sampler.sample(&mut networks, tick);
                            let readings = temperatures.latest();
                            stats.cpu_temp_c = readings.cpu;
                            stats.gpu_temp_c = readings.gpu;
                            host.publish(Event::Stats(Box::new(stats)));
                        }
                    }
                }
            }
        }
    });
}

struct NetworkSampler {
    interfaces: Networks,
    last_sample: Instant,
    session_rx: u64,
    session_tx: u64,
}

impl NetworkSampler {
    fn new() -> Self {
        Self {
            interfaces: Networks::new_with_refreshed_list(),
            last_sample: Instant::now(),
            session_rx: 0,
            session_tx: 0,
        }
    }

    fn sample(&mut self) -> (u64, u64) {
        self.interfaces.refresh(true);
        let now = Instant::now();
        let elapsed = (now - self.last_sample).as_secs_f64().max(0.001);
        self.last_sample = now;
        let (rx, tx) = self
            .interfaces
            .values()
            .fold((0_u64, 0_u64), |(rx, tx), net| {
                (
                    rx.saturating_add(net.received()),
                    tx.saturating_add(net.transmitted()),
                )
            });
        self.session_rx = self.session_rx.saturating_add(rx);
        self.session_tx = self.session_tx.saturating_add(tx);
        ((rx as f64 / elapsed) as u64, (tx as f64 / elapsed) as u64)
    }
}

struct SystemSampler {
    system: System,
    gpu: Option<Gpu>,
    gpu_reading: Option<(f32, String)>,
    next_gpu: Option<tokio::time::Instant>,
    disks: Disks,
    disk_free: u64,
    disk_total: u64,
    disk_list: Vec<DiskInfo>,
    last_disks: Instant,
    first: bool,
    physical_cores: Option<u32>,
}

impl SystemSampler {
    fn cpu_refresh() -> CpuRefreshKind {
        CpuRefreshKind::nothing().with_cpu_usage().with_frequency()
    }

    fn new() -> Self {
        let system = System::new_with_specifics(
            RefreshKind::nothing()
                .with_cpu(Self::cpu_refresh())
                .with_memory(MemoryRefreshKind::everything()),
        );
        let gpu = Gpu::new();
        let disks = Disks::new_with_refreshed_list();
        let (disk_free, disk_total, disk_list) = collect_disks(&disks);
        Self {
            system,
            gpu,
            gpu_reading: None,
            next_gpu: None,
            disks,
            disk_free,
            disk_total,
            disk_list,
            last_disks: Instant::now(),
            first: true,
            physical_cores: System::physical_core_count().and_then(|cores| cores.try_into().ok()),
        }
    }

    fn sample(&mut self, networks: &mut NetworkSampler, tick: tokio::time::Instant) -> Stats {
        let system = &mut self.system;
        system.refresh_cpu_specifics(Self::cpu_refresh());
        system.refresh_memory();
        let (rx_bps, tx_bps) = networks.sample();
        if self.next_gpu.is_none_or(|next| tick >= next) {
            self.gpu_reading = self.gpu.as_mut().and_then(Gpu::sample);
            self.next_gpu = Some(tick + Duration::from_secs(2));
        }
        let first = std::mem::take(&mut self.first);
        let mut disks_changed = first;
        if self.last_disks.elapsed() >= Duration::from_secs(15) {
            self.disks.refresh(true);
            let (free, total, list) = collect_disks(&self.disks);
            self.disk_free = free;
            self.disk_total = total;
            if list != self.disk_list {
                self.disk_list = list;
                disks_changed = true;
            }
            self.last_disks = Instant::now();
        }
        let cpu = system.cpus().first();
        let counts = crate::performance::system_counts();
        Stats {
            cpu: Some((system.global_cpu_usage() / 100.0).clamp(0.0, 1.0)),
            ram: (system.total_memory() > 0).then(|| {
                (system.used_memory() as f32 / system.total_memory() as f32).clamp(0.0, 1.0)
            }),
            gpu: self.gpu_reading.as_ref().map(|(level, _)| *level),
            rx_bps,
            tx_bps,
            ram_used_bytes: system.used_memory(),
            ram_total_bytes: system.total_memory(),
            cpu_mhz: cpu.map_or(0, |cpu| cpu.frequency().min(u32::MAX as u64) as u32),
            disk_free_bytes: self.disk_free,
            disk_total_bytes: self.disk_total,
            uptime_secs: System::uptime(),
            session_rx_bytes: networks.session_rx,
            session_tx_bytes: networks.session_tx,
            cpu_cores: system.cpus().len().min(u32::MAX as usize) as u32,
            cpu_brand: first.then(|| cpu.map_or("", |cpu| cpu.brand().trim()).to_string()),
            swap_used_bytes: system.used_swap(),
            swap_total_bytes: system.total_swap(),
            gpu_engine: self
                .gpu_reading
                .as_ref()
                .map_or_else(String::new, |(_, label)| label.clone()),
            disks: disks_changed.then(|| self.disk_list.clone()),
            cpu_temp_c: None,
            gpu_temp_c: None,
            cpu_detail: Some(crate::wire::CpuDetail {
                physical_cores: self.physical_cores,
                logical_usage: system
                    .cpus()
                    .iter()
                    .map(|cpu| (cpu.cpu_usage() / 100.0).clamp(0.0, 1.0))
                    .collect(),
                processes: counts.map(|info| info.ProcessCount),
                threads: counts.map(|info| info.ThreadCount),
                handles: counts.map(|info| info.HandleCount),
            }),
            ram_detail: counts.as_ref().map(crate::performance::ram_detail),
            gpu_adapters: self.gpu.as_ref().map_or_else(Vec::new, |gpu| {
                gpu.adapters.iter().map(|adapter| adapter.stats.clone()).collect()
            }),
        }
    }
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
