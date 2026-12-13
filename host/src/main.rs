#![cfg_attr(not(debug_assertions), windows_subsystem = "windows")]

mod desktop;
mod net;
mod performance;
mod temperature;
mod usb;
mod wire;

use anyhow::Result;
use base64::{Engine, engine::general_purpose::STANDARD};
use net::{Host, View};
use qrcode::{QrCode, render::svg};
use serde::Serialize;
use std::{
    fs,
    path::{Path, PathBuf},
    sync::{Arc, Mutex},
    time::Duration,
};
use tauri::{
    AppHandle, Manager, RunEvent, State, WebviewWindowBuilder, WindowEvent,
    menu::{CheckMenuItem, Menu, MenuBuilder},
    tray::{MouseButton, MouseButtonState, TrayIconBuilder, TrayIconEvent},
};

fn build_tray_menu<M: Manager<tauri::Wry>>(app: &M, view: &View) -> tauri::Result<Menu<tauri::Wry>> {
    let startup = CheckMenuItem::with_id(
        app,
        "startup",
        "Start with Windows",
        true,
        view.startup,
        None::<&str>,
    )?;
    let close_to_tray = CheckMenuItem::with_id(
        app,
        "close_to_tray",
        "Close to tray",
        true,
        view.close_to_tray,
        None::<&str>,
    )?;
    MenuBuilder::new(app)
        .text("open", "Open")
        .text("pause", if view.paused { "Resume" } else { "Pause" })
        .separator()
        .item(&startup)
        .item(&close_to_tray)
        .separator()
        .text("quit", "Quit")
        .build()
}

fn refresh_tray(app: &AppHandle, view: &View) {
    if let Some(tray) = app.tray_by_id("dekta") {
        let _ = tray.set_tooltip(Some(if view.paused {
            "Dekta · Paused"
        } else {
            "Dekta"
        }));
        if let Ok(updated) = build_tray_menu(app, view) {
            let _ = tray.set_menu(Some(updated));
        }
    }
}

#[derive(Default)]
enum DesktopWindow {
    #[default]
    Closed,
    Opening,
    Open,
    Closing {
        reopen: bool,
    },
}

#[derive(Default)]
struct DesktopState {
    window: DesktopWindow,
    keep_alive: bool,
}

fn show(app: &AppHandle) {
    let handle = app.clone();
    let _ = app.run_on_main_thread(move || show_on_main(&handle));
}

fn show_on_main(app: &AppHandle) {
    let state = app.state::<Mutex<DesktopState>>();
    let mut state = state.lock().unwrap();
    match &mut state.window {
        DesktopWindow::Opening => {}
        DesktopWindow::Closing { reopen } => *reopen = true,
        DesktopWindow::Open => {
            drop(state);
            if let Some(window) = app.get_webview_window("main") {
                let _ = window.show();
                let _ = window.unminimize();
                let _ = window.set_focus();
            }
        }
        DesktopWindow::Closed => {
            state.window = DesktopWindow::Opening;
            drop(state);
            let app = app.clone();
            // WebView2 creation must not block the Windows event handler.
            tauri::async_runtime::spawn_blocking(move || {
                let config = &app.config().app.windows[0];
                let result = WebviewWindowBuilder::from_config(&app, config)
                    .and_then(WebviewWindowBuilder::build);
                let handle = app.clone();
                let _ = app.run_on_main_thread(move || {
                    let state = handle.state::<Mutex<DesktopState>>();
                    match result {
                        Ok(_) => {
                            state.lock().unwrap().window = DesktopWindow::Open;
                            show_on_main(&handle);
                            handle.state::<Arc<Host>>().emit_view();
                        }
                        Err(error) => {
                            state.lock().unwrap().window = DesktopWindow::Closed;
                            eprintln!("Could not open Dekta: {error}");
                        }
                    }
                });
            });
        }
    }
}

fn ui_error(error: anyhow::Error) -> String {
    format!("{error:#}")
}

/// All host data lives in %LOCALAPPDATA%\ASDK\Dekta. Settings written before
/// that folder existed are copied over once, leaving the old file in place.
fn data_directory(app: &tauri::App) -> Result<PathBuf> {
    let legacy = app.path().app_local_data_dir()?;
    let dir = match app.path().local_data_dir() {
        Ok(base) => host_directory(&base),
        Err(_) => legacy.clone(),
    };
    copy_legacy_settings(&legacy, &dir)?;
    Ok(dir)
}

fn host_directory(local_data: &Path) -> PathBuf {
    local_data.join("ASDK").join("Dekta")
}

fn copy_legacy_settings(legacy: &Path, dir: &Path) -> std::io::Result<()> {
    let from = legacy.join("host.json");
    let to = dir.join("host.json");
    if to.exists() || !from.exists() {
        return Ok(());
    }
    fs::create_dir_all(dir)?;
    fs::copy(from, to)?;
    Ok(())
}

#[tauri::command]
fn host_view(host: State<'_, Arc<Host>>) -> View {
    host.view()
}

#[tauri::command]
fn pairing_qr(host: State<'_, Arc<Host>>) -> Result<String, String> {
    let payload = host.new_pairing(None).map_err(ui_error)?;
    qr_image(&payload)
}

#[derive(Serialize)]
#[serde(tag = "kind", rename_all = "snake_case")]
enum UsbPairingResponse {
    Qr { image: String },
    SelectDevice { devices: Vec<usb::UsbDevice> },
}

#[tauri::command]
async fn usb_pairing_qr(
    host: State<'_, Arc<Host>>,
    serial: Option<String>,
) -> Result<UsbPairingResponse, String> {
    let view = host.view();
    if let Some(error) = view.error {
        return Err(error);
    }
    match usb::forward(view.port, serial.as_deref())
        .await
        .map_err(ui_error)?
    {
        usb::ForwardOutcome::Multiple(devices) => {
            Ok(UsbPairingResponse::SelectDevice { devices })
        }
        usb::ForwardOutcome::Forwarded(_) => {
            let payload = host.new_pairing(Some(view.port)).map_err(ui_error)?;
            Ok(UsbPairingResponse::Qr {
                image: qr_image(&payload)?,
            })
        }
    }
}

fn qr_image(payload: &str) -> Result<String, String> {
    let qr = QrCode::new(payload.as_bytes()).map_err(|error| error.to_string())?;
    let image = qr
        .render::<svg::Color>()
        .min_dimensions(320, 320)
        .dark_color(svg::Color("#0a1423"))
        .light_color(svg::Color("#ffffff"))
        .build();
    Ok(format!(
        "data:image/svg+xml;base64,{}",
        STANDARD.encode(image)
    ))
}

#[tauri::command]
fn pairing_decide(host: State<'_, Arc<Host>>, id: String, allow: bool) -> Result<(), String> {
    host.decide(&id, allow).map_err(ui_error)
}

#[tauri::command]
fn device_rename(host: State<'_, Arc<Host>>, id: String, name: String) -> Result<(), String> {
    host.rename(&id, &name).map_err(ui_error)
}

#[tauri::command]
fn device_revoke(host: State<'_, Arc<Host>>, id: String) -> Result<(), String> {
    host.revoke(&id).map_err(ui_error)
}

#[tauri::command]
async fn configure(
    app: AppHandle,
    host: State<'_, Arc<Host>>,
    port: u16,
    startup: bool,
    close_to_tray: bool,
) -> Result<(), String> {
    let previous_port = host.view().port;
    host.configure(port, startup, close_to_tray).map_err(ui_error)?;
    if previous_port != port {
        usb::cleanup_port(previous_port).await;
    }
    refresh_tray(&app, &host.view());
    Ok(())
}

#[tauri::command]
fn regenerate_identity(host: State<'_, Arc<Host>>) -> Result<(), String> {
    host.regenerate_identity().map_err(ui_error)
}

fn main() -> tauri::Result<()> {
    tauri::Builder::default()
        .manage(Mutex::new(DesktopState::default()))
        .plugin(tauri_plugin_single_instance::init(|app, _, _| show(app)))
        .setup(|app| {
            let host = Host::open(data_directory(app)?)?;
            host.set_app(app.handle().clone());
            let opened = host.view();
            let menu = build_tray_menu(app, &opened)?;
            let icon = app
                .default_window_icon()
                .ok_or("Missing Dekta icon")?
                .clone();
            TrayIconBuilder::with_id("dekta")
                .icon(icon)
                .tooltip(if opened.paused { "Dekta · Paused" } else { "Dekta" })
                .menu(&menu)
                .show_menu_on_left_click(false)
                .on_menu_event(|app, event| match event.id().as_ref() {
                    "open" => show(app),
                    "pause" => {
                        let host = app.state::<Arc<Host>>();
                        host.toggle_pause();
                        refresh_tray(app, &host.view());
                    }
                    "startup" => {
                        let host = app.state::<Arc<Host>>();
                        let view = host.view();
                        let _ = host.configure(view.port, !view.startup, view.close_to_tray);
                        refresh_tray(app, &host.view());
                    }
                    "close_to_tray" => {
                        let host = app.state::<Arc<Host>>();
                        let view = host.view();
                        let _ = host.configure(view.port, view.startup, !view.close_to_tray);
                        refresh_tray(app, &host.view());
                    }
                    "quit" => app.exit(0),
                    _ => {}
                })
                .on_tray_icon_event(|tray, event| {
                    if matches!(
                        event,
                        TrayIconEvent::Click {
                            button: MouseButton::Left,
                            button_state: MouseButtonState::Up,
                            ..
                        }
                    ) {
                        show(tray.app_handle());
                    }
                })
                .build(app)?;
            app.manage(host);
            if !std::env::args().any(|arg| arg == "--tray") || opened.error.is_some() {
                show(app.handle());
            }
            Ok(())
        })
        .on_window_event(|window, event| {
            if window.label() == "main" && matches!(event, WindowEvent::CloseRequested { .. }) {
                let host = window.state::<Arc<Host>>();
                let keep_alive = host.close_to_tray();
                {
                    let state = window.state::<Mutex<DesktopState>>();
                    let mut state = state.lock().unwrap();
                    state.keep_alive = keep_alive;
                    if !matches!(state.window, DesktopWindow::Closing { .. }) {
                        state.window = DesktopWindow::Closing { reopen: false };
                    }
                }
                if keep_alive
                    && host.take_first_tray_notice()
                    && let Some(tray) = window.app_handle().tray_by_id("dekta")
                {
                    let _ = tray.with_inner_tray_icon(|icon| {
                        desktop::notify_tray_minimized(icon.window_handle() as isize);
                    });
                }
            }
        })
        .invoke_handler(tauri::generate_handler![
            host_view,
            pairing_qr,
            usb_pairing_qr,
            pairing_decide,
            device_rename,
            device_revoke,
            configure,
            regenerate_identity
        ])
        .build(tauri::generate_context!())?
        .run(|app, event| match event {
            RunEvent::WindowEvent {
                label,
                event: WindowEvent::Destroyed,
                ..
            } if label == "main" => {
                let state = app.state::<Mutex<DesktopState>>();
                let mut state = state.lock().unwrap();
                let reopen = state.keep_alive
                    && matches!(state.window, DesktopWindow::Closing { reopen: true });
                state.window = DesktopWindow::Closed;
                drop(state);
                if reopen {
                    show_on_main(app);
                }
            }
            RunEvent::ExitRequested { code: None, api, .. } => {
                // Wry requests an implicit exit after the last window is destroyed.
                if app.state::<Mutex<DesktopState>>().lock().unwrap().keep_alive {
                    api.prevent_exit();
                }
            }
            RunEvent::Exit => {
                let host = app.try_state::<Arc<Host>>().map(|host| host.inner().clone());
                let _ = tauri::async_runtime::block_on(async {
                    if let Some(host) = host {
                        let _ = tokio::time::timeout(Duration::from_secs(2), host.shutdown()).await;
                    }
                    tokio::time::timeout(Duration::from_secs(2), usb::cleanup_all()).await
                });
            }
            _ => {}
        });
    Ok(())
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn host_directory_lives_under_asdk() {
        assert_eq!(
            host_directory(Path::new("C:/Users/me/AppData/Local")),
            PathBuf::from("C:/Users/me/AppData/Local/ASDK/Dekta")
        );
    }

    #[test]
    fn copies_legacy_settings_once_without_overwriting() -> std::io::Result<()> {
        let root = std::env::temp_dir().join(format!("dekta-dir-{}", std::process::id()));
        let legacy = root.join("legacy");
        let dir = root.join("ASDK").join("Dekta");
        fs::create_dir_all(&legacy)?;
        fs::write(legacy.join("host.json"), b"{\"old\":true}")?;

        copy_legacy_settings(&legacy, &dir)?;
        assert_eq!(fs::read(dir.join("host.json"))?, b"{\"old\":true}");
        assert!(legacy.join("host.json").exists());

        fs::write(dir.join("host.json"), b"{\"new\":true}")?;
        copy_legacy_settings(&legacy, &dir)?;
        assert_eq!(fs::read(dir.join("host.json"))?, b"{\"new\":true}");

        fs::remove_dir_all(&root)?;
        Ok(())
    }
}
