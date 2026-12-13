use super::{Com, wide};
use crate::wire::{PowerOp, WebhookMethod};
use anyhow::{Result, anyhow, ensure};
use std::{
    mem::size_of,
    os::windows::{ffi::OsStrExt, process::CommandExt},
};
use windows::{
    Win32::{
        Foundation::{
            CloseHandle, ERROR_FILE_NOT_FOUND, ERROR_SUCCESS, GetLastError, HANDLE, LPARAM, LUID,
            WPARAM,
        },
        Networking::WinHttp::{
            URL_COMPONENTS, WINHTTP_ACCESS_TYPE_DEFAULT_PROXY, WINHTTP_FLAG_SECURE,
            WINHTTP_QUERY_FLAG_NUMBER, WINHTTP_QUERY_STATUS_CODE, WinHttpCloseHandle,
            WinHttpConnect, WinHttpCrackUrl, WinHttpOpen, WinHttpOpenRequest, WinHttpQueryHeaders,
            WinHttpReceiveResponse, WinHttpSendRequest, WinHttpSetTimeouts,
        },
        Security::{
            AdjustTokenPrivileges, LUID_AND_ATTRIBUTES, LookupPrivilegeValueW,
            SE_PRIVILEGE_ENABLED, SE_SHUTDOWN_NAME, TOKEN_ADJUST_PRIVILEGES, TOKEN_PRIVILEGES,
            TOKEN_QUERY,
        },
        System::{
            Power::SetSuspendState,
            Registry::*,
            Shutdown::{
                EWX_LOGOFF, EWX_POWEROFF, EWX_REBOOT, EWX_SHUTDOWN, ExitWindowsEx,
                LockWorkStation, SHTDN_REASON_FLAG_PLANNED, SHUTDOWN_REASON,
            },
            Threading::{GetCurrentProcess, OpenProcessToken},
        },
        UI::{
            Shell::ShellExecuteW,
            WindowsAndMessaging::{
                HWND_BROADCAST, PostMessageW, SC_MONITORPOWER, SW_SHOWNORMAL, WM_SYSCOMMAND,
            },
        },
    },
    core::{PCWSTR, PWSTR, w},
};

pub(super) fn launch(target: &str) -> Result<()> {
    let _com = Com::init()?;
    let target = wide(target);
    let result = unsafe {
        ShellExecuteW(
            None,
            PCWSTR::null(),
            PCWSTR(target.as_ptr()),
            PCWSTR::null(),
            PCWSTR::null(),
            SW_SHOWNORMAL,
        )
    };
    ensure!(result.0 as isize > 32, "Could not open target");
    Ok(())
}

pub(super) fn run_command(program: &str, args: &[String], cwd: Option<&str>) -> Result<()> {
    let mut cmd = std::process::Command::new(program);
    cmd.args(args).creation_flags(0x08000000);
    if let Some(dir) = cwd.map(str::trim).filter(|d| !d.is_empty()) {
        cmd.current_dir(dir);
    }
    cmd.spawn().map_err(|err| match err.kind() {
        std::io::ErrorKind::NotFound => anyhow!("Program or directory not found"),
        std::io::ErrorKind::PermissionDenied => anyhow!("Permission denied"),
        _ => anyhow!("Could not run command"),
    })?;
    Ok(())
}

fn with_shutdown_privilege<F>(action: F) -> Result<()>
where
    F: FnOnce() -> Result<()>,
{
    static PRIVILEGE_LOCK: std::sync::Mutex<()> = std::sync::Mutex::new(());
    let _guard = PRIVILEGE_LOCK
        .lock()
        .map_err(|_| anyhow!("Power action unavailable"))?;
    let mut token = HANDLE::default();
    unsafe {
        OpenProcessToken(
            GetCurrentProcess(),
            TOKEN_ADJUST_PRIVILEGES | TOKEN_QUERY,
            &mut token,
        )?;
    }
    let result = (|| unsafe {
        let mut luid = LUID::default();
        LookupPrivilegeValueW(PCWSTR::null(), SE_SHUTDOWN_NAME, &mut luid)?;
        let requested = TOKEN_PRIVILEGES {
            PrivilegeCount: 1,
            Privileges: [LUID_AND_ATTRIBUTES {
                Luid: luid,
                Attributes: SE_PRIVILEGE_ENABLED,
            }],
        };
        let mut previous = TOKEN_PRIVILEGES::default();
        let mut bytes = 0;
        AdjustTokenPrivileges(
            token,
            false,
            Some(&requested),
            size_of::<TOKEN_PRIVILEGES>() as u32,
            Some(&mut previous),
            Some(&mut bytes),
        )?;
        ensure!(
            GetLastError() == ERROR_SUCCESS,
            "Power privilege unavailable"
        );
        let outcome = action();
        AdjustTokenPrivileges(token, false, Some(&previous), 0, None, None)?;
        outcome
    })();
    unsafe {
        let _ = CloseHandle(token);
    }
    result
}

pub(super) fn power_action(operation: PowerOp) -> Result<()> {
    match operation {
        PowerOp::Lock => unsafe {
            LockWorkStation().map_err(|_| anyhow!("Could not lock workstation"))?;
        },
        PowerOp::Sleep => with_shutdown_privilege(|| unsafe {
            ensure!(SetSuspendState(false, false, false), "Sleep unavailable");
            Ok(())
        })?,
        PowerOp::Shutdown => with_shutdown_privilege(|| unsafe {
            ExitWindowsEx(EWX_SHUTDOWN | EWX_POWEROFF, SHTDN_REASON_FLAG_PLANNED)
                .map_err(|_| anyhow!("Shutdown unavailable"))
        })?,
        PowerOp::Restart => with_shutdown_privilege(|| unsafe {
            ExitWindowsEx(EWX_REBOOT, SHTDN_REASON_FLAG_PLANNED)
                .map_err(|_| anyhow!("Restart unavailable"))
        })?,
        PowerOp::SignOut => unsafe {
            ExitWindowsEx(EWX_LOGOFF, SHUTDOWN_REASON(0))
                .map_err(|_| anyhow!("Sign out unavailable"))?;
        },
        PowerOp::MonitorOff => unsafe {
            PostMessageW(
                Some(HWND_BROADCAST),
                WM_SYSCOMMAND,
                WPARAM(SC_MONITORPOWER as usize),
                LPARAM(2),
            )
            .map_err(|_| anyhow!("Could not turn off displays"))?;
        },
    }
    Ok(())
}

pub(super) fn send_webhook(url: &str, method: WebhookMethod) -> Result<()> {
    let wide_url = wide(url);
    let mut host_buf = [0u16; 256];
    let mut path_buf = [0u16; 2048];
    let mut parts = URL_COMPONENTS {
        dwStructSize: size_of::<URL_COMPONENTS>() as u32,
        lpszHostName: PWSTR(host_buf.as_mut_ptr()),
        dwHostNameLength: host_buf.len() as u32,
        lpszUrlPath: PWSTR(path_buf.as_mut_ptr()),
        dwUrlPathLength: path_buf.len() as u32,
        ..Default::default()
    };
    unsafe {
        WinHttpCrackUrl(&wide_url[..wide_url.len() - 1], 0, &mut parts)
            .map_err(|_| anyhow!("Invalid webhook URL"))?;
    }
    let host_len = parts.dwHostNameLength as usize;
    let path_len = parts.dwUrlPathLength as usize;
    let host_w: Vec<u16> = host_buf[..host_len].iter().copied().chain([0]).collect();
    let path_w: Vec<u16> = if path_len == 0 {
        wide("/")
    } else {
        path_buf[..path_len].iter().copied().chain([0]).collect()
    };
    let verb = match method {
        WebhookMethod::Get => w!("GET"),
        WebhookMethod::Post => w!("POST"),
        WebhookMethod::Put => w!("PUT"),
    };
    let flags = if url
        .get(..8)
        .is_some_and(|s| s.eq_ignore_ascii_case("https://"))
    {
        WINHTTP_FLAG_SECURE
    } else {
        Default::default()
    };
    unsafe {
        let session = WinHttpOpen(
            w!("Dekta/1.0"),
            WINHTTP_ACCESS_TYPE_DEFAULT_PROXY,
            PCWSTR::null(),
            PCWSTR::null(),
            0,
        );
        ensure!(!session.is_null(), "HTTP init failed");
        let conn = WinHttpConnect(session, PCWSTR(host_w.as_ptr()), parts.nPort, 0);
        if conn.is_null() {
            let _ = WinHttpCloseHandle(session);
            return Err(anyhow!("HTTP connect failed"));
        }
        let req = WinHttpOpenRequest(
            conn,
            verb,
            PCWSTR(path_w.as_ptr()),
            PCWSTR::null(),
            PCWSTR::null(),
            std::ptr::null(),
            flags,
        );
        if req.is_null() {
            let _ = WinHttpCloseHandle(conn);
            let _ = WinHttpCloseHandle(session);
            return Err(anyhow!("HTTP request failed"));
        }
        let _ = WinHttpSetTimeouts(req, 3_000, 3_000, 5_000, 5_000);
        let sent = WinHttpSendRequest(req, None, None, 0, 0, 0).is_ok()
            && WinHttpReceiveResponse(req, std::ptr::null_mut()).is_ok();
        let mut status: u32 = 0;
        let mut status_len = size_of::<u32>() as u32;
        let ok_status = sent
            && WinHttpQueryHeaders(
                req,
                WINHTTP_QUERY_STATUS_CODE | WINHTTP_QUERY_FLAG_NUMBER,
                PCWSTR::null(),
                Some((&mut status as *mut u32).cast()),
                &mut status_len,
                std::ptr::null_mut(),
            )
            .is_ok();
        let _ = WinHttpCloseHandle(req);
        let _ = WinHttpCloseHandle(conn);
        let _ = WinHttpCloseHandle(session);
        ensure!(sent, "Webhook request failed");
        ensure!(ok_status, "Webhook status missing");
        ensure!(
            (200..400).contains(&status),
            "Webhook returned HTTP {status}"
        );
    }
    Ok(())
}

const RUN_KEY: PCWSTR = w!("Software\\Microsoft\\Windows\\CurrentVersion\\Run");
const STARTUP_NAME: PCWSTR = w!("Dekta");

pub fn startup_enabled() -> bool {
    let mut bytes = 0;
    unsafe {
        RegGetValueW(
            HKEY_CURRENT_USER,
            RUN_KEY,
            STARTUP_NAME,
            RRF_RT_REG_SZ,
            None,
            None,
            Some(&mut bytes),
        )
    }
    .is_ok()
}

pub fn set_startup(enabled: bool) -> Result<()> {
    let executable = std::env::current_exe()?;
    let mut command = vec![b'"' as u16];
    command.extend(executable.as_os_str().encode_wide());
    command.extend(wide("\" --tray"));
    let data: Vec<_> = command.into_iter().flat_map(u16::to_le_bytes).collect();
    let mut key = HKEY::default();
    unsafe {
        RegOpenKeyExW(HKEY_CURRENT_USER, RUN_KEY, None, KEY_SET_VALUE, &mut key).ok()?;
        let status = if enabled {
            RegSetValueExW(key, STARTUP_NAME, None, REG_SZ, Some(&data))
        } else {
            RegDeleteValueW(key, STARTUP_NAME)
        };
        let _ = RegCloseKey(key);
        if enabled || status != ERROR_FILE_NOT_FOUND {
            status.ok()?;
        }
    }
    Ok(())
}
