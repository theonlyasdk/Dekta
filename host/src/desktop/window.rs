use super::updated_volume;
use crate::{
    net::Host,
    wire::{VolumeOp, WindowOp},
};
use anyhow::{Result, anyhow, ensure};
use std::{
    mem::size_of,
    sync::{Arc, OnceLock, Weak, atomic::Ordering},
    time::Duration,
};
use windows::{
    Win32::{
        Devices::Display::{
            DestroyPhysicalMonitors, GetMonitorBrightness,
            GetNumberOfPhysicalMonitorsFromHMONITOR, GetPhysicalMonitorsFromHMONITOR,
            PHYSICAL_MONITOR, SetMonitorBrightness,
        },
        Foundation::{CloseHandle, HWND, LPARAM, RECT, WPARAM},
        Graphics::Gdi::{
            EnumDisplayMonitors, GetMonitorInfoW, HDC, HMONITOR, MONITOR_DEFAULTTONEAREST,
            MONITORINFO, MonitorFromWindow,
        },
        System::Threading::{
            OpenProcess, PROCESS_NAME_WIN32, PROCESS_QUERY_LIMITED_INFORMATION,
            QueryFullProcessImageNameW,
        },
        UI::{
            Accessibility::{HWINEVENTHOOK, SetWinEventHook, UnhookWinEvent},
            Shell::{NIF_INFO, NIIF_INFO, NIM_ADD, NIM_DELETE, NOTIFYICONDATAW, Shell_NotifyIconW},
            WindowsAndMessaging::*,
        },
    },
    core::{BOOL, PWSTR},
};

pub(super) fn process_name(pid: u32) -> Option<String> {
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

pub(super) fn foreground() -> (HWND, u32) {
    let mut pid = 0;
    let hwnd = unsafe { GetForegroundWindow() };
    if !hwnd.is_invalid() {
        unsafe {
            GetWindowThreadProcessId(hwnd, Some(&mut pid));
        }
    }
    (hwnd, pid)
}

pub(super) fn window_action(hwnd: HWND, operation: WindowOp) -> Result<()> {
    match operation {
        WindowOp::Close => unsafe {
            PostMessageW(Some(hwnd), WM_CLOSE, WPARAM(0), LPARAM(0))
                .map_err(|_| anyhow!("Could not close window"))?;
        },
        WindowOp::AlwaysOnTop => unsafe {
            let ex_style = GetWindowLongW(hwnd, GWL_EXSTYLE) as u32;
            let topmost = (ex_style & WS_EX_TOPMOST.0) != 0;
            let insert_after = if topmost { HWND_NOTOPMOST } else { HWND_TOPMOST };
            SetWindowPos(
                hwnd,
                Some(insert_after),
                0,
                0,
                0,
                0,
                SWP_NOMOVE | SWP_NOSIZE | SWP_NOACTIVATE,
            )
            .map_err(|_| anyhow!("Could not update window"))?;
        },
        WindowOp::SnapLeft | WindowOp::SnapRight => unsafe {
            let monitor = MonitorFromWindow(hwnd, MONITOR_DEFAULTTONEAREST);
            let mut info = MONITORINFO {
                cbSize: size_of::<MONITORINFO>() as u32,
                ..Default::default()
            };
            ensure!(
                GetMonitorInfoW(monitor, &mut info).as_bool(),
                "Monitor unavailable"
            );
            let work = info.rcWork;
            let width = (work.right - work.left) / 2;
            let height = work.bottom - work.top;
            let x = if matches!(operation, WindowOp::SnapLeft) {
                work.left
            } else {
                work.left + width
            };
            let _ = ShowWindow(hwnd, SW_RESTORE);
            SetWindowPos(
                hwnd,
                None,
                x,
                work.top,
                width,
                height,
                SWP_NOZORDER | SWP_NOACTIVATE,
            )
            .map_err(|_| anyhow!("Could not snap window"))?;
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
    Ok(())
}

pub(super) fn focus_app(app: &str) -> Result<()> {
    struct Search<'a> {
        target: &'a str,
        found: Option<HWND>,
    }
    unsafe extern "system" fn enum_proc(hwnd: HWND, lparam: LPARAM) -> BOOL {
        let search = unsafe { &mut *(lparam.0 as *mut Search<'_>) };
        if !unsafe { IsWindowVisible(hwnd) }.as_bool() {
            return BOOL(1);
        }
        let mut pid = 0;
        unsafe {
            GetWindowThreadProcessId(hwnd, Some(&mut pid));
        }
        if pid != 0
            && process_name(pid).is_some_and(|name| name.eq_ignore_ascii_case(search.target))
        {
            search.found = Some(hwnd);
            return BOOL(0);
        }
        BOOL(1)
    }
    let mut search = Search {
        target: app,
        found: None,
    };
    unsafe {
        let _ = EnumWindows(Some(enum_proc), LPARAM(&mut search as *mut _ as isize));
    }
    let hwnd = search.found.ok_or_else(|| anyhow!("App window not found"))?;
    unsafe {
        if IsIconic(hwnd).as_bool() {
            let _ = ShowWindow(hwnd, SW_RESTORE);
        }
        ensure!(
            SetForegroundWindow(hwnd).as_bool(),
            "Could not focus window"
        );
    }
    Ok(())
}

pub(super) fn adjust_brightness(operation: VolumeOp, value: Option<f32>) -> Result<()> {
    struct MonitorList(Vec<HMONITOR>);
    unsafe extern "system" fn enum_monitor(
        monitor: HMONITOR,
        _hdc: HDC,
        _rect: *mut RECT,
        lparam: LPARAM,
    ) -> BOOL {
        let list = unsafe { &mut *(lparam.0 as *mut MonitorList) };
        list.0.push(monitor);
        BOOL(1)
    }
    let mut monitors = MonitorList(Vec::new());
    unsafe {
        let _ = EnumDisplayMonitors(
            None,
            None,
            Some(enum_monitor),
            LPARAM(&mut monitors as *mut _ as isize),
        );
    }
    let mut applied = 0usize;
    let delta = value.unwrap_or(0.05);
    for monitor in monitors.0 {
        let mut count = 0u32;
        if unsafe { GetNumberOfPhysicalMonitorsFromHMONITOR(monitor, &mut count) }.is_err()
            || count == 0
        {
            continue;
        }
        let mut physical = vec![PHYSICAL_MONITOR::default(); count as usize];
        if unsafe { GetPhysicalMonitorsFromHMONITOR(monitor, &mut physical) }.is_err() {
            continue;
        }
        for item in &physical {
            let (mut min, mut cur, mut max) = (0u32, 0u32, 0u32);
            if unsafe { GetMonitorBrightness(item.hPhysicalMonitor, &mut min, &mut cur, &mut max) }
                != 0
                && max > min
            {
                let norm = (cur.saturating_sub(min)) as f32 / (max - min) as f32;
                let next_norm = updated_volume(operation, delta, norm).clamp(0.0, 1.0);
                let next = min + ((max - min) as f32 * next_norm).round() as u32;
                if unsafe { SetMonitorBrightness(item.hPhysicalMonitor, next) } != 0 {
                    applied += 1;
                }
            }
        }
        unsafe {
            let _ = DestroyPhysicalMonitors(&physical);
        }
    }
    ensure!(applied > 0, "Brightness control unavailable");
    Ok(())
}

static FOREGROUND: OnceLock<(Weak<Host>, tokio::sync::watch::Sender<()>)> = OnceLock::new();

unsafe extern "system" fn foreground_hook(
    _hook: HWINEVENTHOOK,
    _event: u32,
    _hwnd: HWND,
    _id_object: i32,
    _id_child: i32,
    _id_event_thread: u32,
    _time: u32,
) {
    let Some((host, tx)) = FOREGROUND.get() else {
        return;
    };
    if !host
        .upgrade()
        .is_some_and(|host| host.listeners.load(Ordering::Acquire) > 0)
    {
        return;
    }
    tx.send_replace(());
}

pub(super) fn spawn_foreground_hook(host: &Arc<Host>) -> tokio::sync::watch::Receiver<()> {
    let (fg_tx, fg_rx) = tokio::sync::watch::channel(());
    let _ = FOREGROUND.set((Arc::downgrade(host), fg_tx));
    let _ = std::thread::Builder::new()
        .name("dekta-foreground".into())
        .spawn(|| unsafe {
            let hook = SetWinEventHook(
                EVENT_SYSTEM_FOREGROUND,
                EVENT_SYSTEM_FOREGROUND,
                None,
                Some(foreground_hook),
                0,
                0,
                WINEVENT_OUTOFCONTEXT,
            );
            if hook.is_invalid() {
                return;
            }
            let mut msg = MSG::default();
            while GetMessageW(&mut msg, None, 0, 0).as_bool() {
                let _ = TranslateMessage(&msg);
                DispatchMessageW(&msg);
            }
            let _ = UnhookWinEvent(hook);
        });
    fg_rx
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
