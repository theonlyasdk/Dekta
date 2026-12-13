use crate::wire::{GpuAdapterStats, RamDetail};
use std::mem::size_of;
use windows::Win32::{
    Graphics::Dxgi::{CreateDXGIFactory1, DXGI_ADAPTER_FLAG_SOFTWARE, IDXGIFactory1},
    System::ProcessStatus::{K32GetPerformanceInfo, PERFORMANCE_INFORMATION},
};

pub(crate) fn system_counts() -> Option<PERFORMANCE_INFORMATION> {
    let mut info = PERFORMANCE_INFORMATION::default();
    let size = size_of::<PERFORMANCE_INFORMATION>() as u32;
    info.cb = size;
    // SAFETY: The output points to a writable structure of the supplied size.
    unsafe { K32GetPerformanceInfo(&mut info, size) }
        .as_bool()
        .then_some(info)
}

pub(crate) fn ram_detail(info: &PERFORMANCE_INFORMATION) -> RamDetail {
    let bytes = |pages: usize| (pages as u64).saturating_mul(info.PageSize as u64);
    RamDetail {
        available_bytes: bytes(info.PhysicalAvailable),
        system_cache_bytes: bytes(info.SystemCache),
        commit_used_bytes: bytes(info.CommitTotal),
        commit_limit_bytes: bytes(info.CommitLimit),
        commit_peak_bytes: bytes(info.CommitPeak),
        paged_pool_bytes: bytes(info.KernelPaged),
        nonpaged_pool_bytes: bytes(info.KernelNonpaged),
    }
}

pub(crate) struct GpuAdapter {
    pub luid: (u32, u32),
    pub stats: GpuAdapterStats,
}

pub(crate) fn gpu_adapters() -> Vec<GpuAdapter> {
    // SAFETY: DXGI owns its COM interfaces and returns descriptors by value.
    let Ok(factory): windows::core::Result<IDXGIFactory1> = (unsafe { CreateDXGIFactory1() })
    else {
        return Vec::new();
    };
    (0..)
        .map_while(|index| unsafe { factory.EnumAdapters1(index).ok() })
        .filter_map(|adapter| unsafe { adapter.GetDesc1().ok() })
        .filter(|desc| desc.Flags & DXGI_ADAPTER_FLAG_SOFTWARE.0 as u32 == 0)
        .map(|desc| {
            let name = String::from_utf16_lossy(
                &desc.Description[..desc
                    .Description
                    .iter()
                    .position(|&c| c == 0)
                    .unwrap_or(desc.Description.len())],
            );
            GpuAdapter {
                luid: (desc.AdapterLuid.HighPart as u32, desc.AdapterLuid.LowPart),
                stats: GpuAdapterStats {
                    name,
                    dedicated_total_bytes: desc.DedicatedVideoMemory as u64,
                    shared_total_bytes: desc.SharedSystemMemory as u64,
                    ..GpuAdapterStats::default()
                },
            }
        })
        .collect()
}

pub(crate) fn counter_luid(instance: &str) -> Option<(u32, u32)> {
    let mut parts = instance
        .split_once("luid_")
        .map_or(instance, |(_, suffix)| suffix)
        .split('_');
    let hex = |part: &str| u32::from_str_radix(part.strip_prefix("0x")?, 16).ok();
    Some((hex(parts.next()?)?, hex(parts.next()?)?))
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn counter_names_match_the_dxgi_luid_for_engine_and_memory_instances() {
        assert_eq!(
            counter_luid("pid_42_luid_0x00000000_0x0000D53A_phys_0_eng_0_engtype_3D"),
            Some((0, 0xd53a)),
        );
        assert_eq!(
            counter_luid("luid_0xFFFFFFFF_0x00210000_phys_0"),
            Some((u32::MAX, 0x00210000)),
        );
        assert_eq!(counter_luid("unrecognized"), None);
    }
}
