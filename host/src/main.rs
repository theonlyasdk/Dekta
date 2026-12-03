#![cfg_attr(not(debug_assertions), windows_subsystem = "windows")]

mod desktop;
mod net;
mod usb;
mod wire;

use anyhow::Result;
use base64::{Engine, engine::general_purpose::STANDARD};
use net::{Host, View};
use qrcode::{QrCode, render::svg};
use std::sync::Arc;
use tauri::{
    AppHandle, Manager, State, WindowEvent,
    menu::MenuBuilder,
    tray::{MouseButton, MouseButtonState, TrayIconBuilder, TrayIconEvent},
};

fn show(app: &AppHandle) {
    if let Some(window) = app.get_webview_window("main") {
        let _ = window.show();
        let _ = window.set_focus();
    }
}

fn ui_error(error: anyhow::Error) -> String {
    format!("{error:#}")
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

#[tauri::command]
async fn usb_pairing_qr(host: State<'_, Arc<Host>>) -> Result<String, String> {
    let view = host.view();
    if let Some(error) = view.error {
        return Err(error);
    }
    usb::forward(view.port).await.map_err(ui_error)?;
    let payload = host.new_pairing(Some(view.port)).map_err(ui_error)?;
    qr_image(&payload)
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
fn configure(host: State<'_, Arc<Host>>, port: u16, startup: bool) -> Result<(), String> {
    host.configure(port, startup).map_err(ui_error)
}

fn main() -> tauri::Result<()> {
    tauri::Builder::default()
        .plugin(tauri_plugin_single_instance::init(|app, _, _| show(app)))
        .setup(|app| {
            let host = Host::open(app.path().app_local_data_dir()?)?;
            let menu = MenuBuilder::new(app)
                .text("open", "Open")
                .text("pause", "Pause")
                .separator()
                .text("quit", "Quit")
                .build()?;
            let icon = app
                .default_window_icon()
                .ok_or("Missing Dekta icon")?
                .clone();
            TrayIconBuilder::with_id("dekta")
                .icon(icon)
                .tooltip("Dekta")
                .menu(&menu)
                .show_menu_on_left_click(false)
                .on_menu_event(|app, event| match event.id().as_ref() {
                    "open" => show(app),
                    "pause" => {
                        let host = app.state::<Arc<Host>>();
                        let paused = host.toggle_pause();
                        if let Some(menu) = app.tray_by_id("dekta") {
                            let _ = menu.set_tooltip(Some(if paused {
                                "Dekta · Paused"
                            } else {
                                "Dekta"
                            }));
                            let updated = MenuBuilder::new(app)
                                .text("open", "Open")
                                .text("pause", if paused { "Resume" } else { "Pause" })
                                .separator()
                                .text("quit", "Quit")
                                .build();
                            if let Ok(updated) = updated {
                                let _ = menu.set_menu(Some(updated));
                            }
                        }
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
            let opened = host.view();
            app.manage(host);
            if !std::env::args().any(|arg| arg == "--tray") || opened.error.is_some() {
                show(app.handle());
            }
            Ok(())
        })
        .on_window_event(|window, event| {
            if let WindowEvent::CloseRequested { api, .. } = event {
                api.prevent_close();
                let _ = window.hide();
            }
        })
        .invoke_handler(tauri::generate_handler![
            host_view,
            pairing_qr,
            usb_pairing_qr,
            pairing_decide,
            device_rename,
            device_revoke,
            configure
        ])
        .run(tauri::generate_context!())
}
