use super::{
    CertStatus, Config, Host, digest, lock, random_hex, sanitize_action_error,
    server::{HANDSHAKE_LIMIT, bind},
    tls::{PROTECTED_KEY_PREFIX, cert_status_at, days_from_civil, parse_cert_validity, unprotect_key},
};
use crate::wire;
use anyhow::{Context, Result, bail, ensure};
use futures_util::{SinkExt, StreamExt};
use rustls::pki_types::ServerName;
use serde_json::{Value, json};
use std::{
    fs,
    net::Ipv4Addr,
    sync::{Arc, atomic::Ordering},
    time::{Duration, Instant},
};
use tokio::net::TcpStream;
use tokio::time;
use tokio_rustls::{TlsConnector, client::TlsStream};
use tokio_tungstenite::{WebSocketStream, tungstenite::Message};

type Phone = WebSocketStream<TlsStream<TcpStream>>;

async fn phone(port: u16, certificate: Option<Vec<u8>>) -> Result<Phone> {
    let mut roots = rustls::RootCertStore::empty();
    if let Some(der) = certificate {
        roots.add(der.into())?;
    }
    let config = rustls::ClientConfig::builder_with_provider(Arc::new(
        rustls::crypto::ring::default_provider(),
    ))
    .with_safe_default_protocol_versions()?
    .with_root_certificates(roots)
    .with_no_client_auth();
    let tcp = TcpStream::connect((Ipv4Addr::LOCALHOST, port)).await?;
    tcp.set_nodelay(true)?;
    let tls = TlsConnector::from(Arc::new(config))
        .connect(ServerName::try_from("dekta.local")?, tcp)
        .await?;
    Ok(
        tokio_tungstenite::client_async(format!("wss://127.0.0.1:{port}/deck"), tls)
            .await?
            .0,
    )
}

async fn request(phone: &mut Phone, value: Value) -> Result<()> {
    phone.send(Message::Text(value.to_string().into())).await?;
    Ok(())
}

async fn receive(phone: &mut Phone, kind: &str) -> Result<Value> {
    time::timeout(Duration::from_secs(4), async {
        while let Some(message) = phone.next().await {
            if let Message::Text(value) = message? {
                let value: Value = serde_json::from_str(&value)?;
                ensure!(value["v"] == wire::VERSION);
                if value["type"] == kind {
                    return Ok(value);
                }
            }
        }
        bail!("Missing {kind}");
    })
    .await?
}

#[test]
fn authenticated_websocket_applies_actions_and_revokes_live_sessions() -> Result<()> {
    tauri::async_runtime::block_on(async {
        let dir = std::env::temp_dir().join(format!("dekta-test-{}", random_hex::<12>()?));
        let host = Host::open(dir.clone())?;
        let probe = bind(0)?;
        let port = probe.local_addr()?.port();
        drop(probe);
        host.configure(port, host.view().startup, host.view().close_to_tray)?;
        let certificate = hex::decode(&lock(&host.config).certificate)?;
        assert!(phone(port, None).await.is_err());

        let mut unpaired = phone(port, Some(certificate.clone())).await?;
        request(
            &mut unpaired,
            json!({
                "v":1, "type":"hello", "device_id":"0".repeat(32), "token":"0".repeat(64), "name":"Test"
            }),
        )
        .await?;
        assert_eq!(
            receive(&mut unpaired, "error").await?["code"],
            "unauthorized"
        );

        let qr: Value = serde_json::from_str(&host.new_pairing(Some(port))?)?;
        assert_eq!(qr["transport"], "usb");
        assert_eq!(qr["addresses"], json!([]));
        assert_eq!(qr["fingerprint"], digest(&certificate));
        let id = qr["device_id"].as_str().context("device ID")?;
        assert!(
            host.request_pairing(id, qr["token"].as_str().unwrap(), "Test".into(), false)
                .is_none()
        );
        let hello = json!({"v":1, "type":"hello", "device_id": id, "token":qr["token"], "name":"Test phone"});
        let mut paired = phone(port, Some(certificate.clone())).await?;
        request(&mut paired, hello.clone()).await?;
        receive(&mut paired, "pairing_pending").await?;
        paired.send(Message::Ping(vec![1].into())).await?;
        assert!(matches!(
            time::timeout(HANDSHAKE_LIMIT, paired.next()).await?,
            Some(Ok(Message::Pong(_)))
        ));
        host.decide(id, true)?;
        assert_eq!(
            receive(&mut paired, "welcome").await?["host_id"],
            qr["host_id"]
        );
        receive(&mut paired, "state").await?;
        receive(&mut paired, "stats").await?;
        let first_sample = receive(&mut paired, "stats").await?;
        assert!(first_sample["cpu"].is_number());
        assert!(first_sample["ram_total_bytes"].as_u64().unwrap() > 0);
        assert!(first_sample["disks"].is_array());
        assert!(
            !first_sample["cpu_detail"]["logical_usage"]
                .as_array()
                .unwrap()
                .is_empty()
        );
        assert!(first_sample["ram_detail"]["commit_limit_bytes"].as_u64().unwrap() > 0);
        if let Some(adapters) = first_sample["gpu_adapters"].as_array() {
            for adapter in adapters {
                assert!(!adapter["name"].as_str().unwrap().is_empty());
                assert!(adapter["dedicated_total_bytes"].is_u64());
            }
        }
        paired.close(None).await?;
        time::timeout(Duration::from_secs(4), async {
            while host.listeners.load(Ordering::Acquire) != 0 {
                time::sleep(Duration::from_millis(10)).await;
            }
        })
        .await?;

        let mut paired = phone(port, Some(certificate.clone())).await?;
        request(&mut paired, hello.clone()).await?;
        receive(&mut paired, "welcome").await?;
        receive(&mut paired, "stats").await?; // Cached snapshot.
        let resumed = receive(&mut paired, "stats").await?;
        assert!(resumed["cpu"].is_number());
        assert!(resumed["ram_total_bytes"].as_u64().unwrap() > 0);
        for counter in ["session_rx_bytes", "session_tx_bytes"] {
            assert!(resumed[counter].as_u64().unwrap() >= first_sample[counter].as_u64().unwrap());
        }

        let press =
            json!({"v":1, "type":"press", "id":"tap", "action":{"kind":"text", "text":""}});
        let release = json!({"v":1, "type":"release", "id":"tap"});
        let started = Instant::now();
        request(&mut paired, press.clone()).await?;
        request(&mut paired, release.clone()).await?;
        assert_eq!(receive(&mut paired, "action_applied").await?["id"], "tap");
        eprintln!("Local action round trip: {:?}", started.elapsed());

        assert!(host.toggle_pause());
        request(&mut paired, press).await?;
        request(&mut paired, release).await?;
        assert_eq!(receive(&mut paired, "error").await?["code"], "paused");
        assert!(!host.toggle_pause());
        host.revoke(id)?;
        assert_eq!(receive(&mut paired, "error").await?["code"], "revoked");

        let mut reconnect = phone(port, Some(certificate)).await?;
        request(&mut reconnect, hello).await?;
        assert_eq!(
            receive(&mut reconnect, "error").await?["code"],
            "unauthorized"
        );
        lock(&host.listener).take();
        fs::remove_file(dir.join("host.json"))?;
        fs::remove_dir(dir)?;
        Ok(())
    })
}

#[test]
fn disconnects_all_paired_phones_on_shutdown() -> Result<()> {
    tauri::async_runtime::block_on(async {
        let dir = std::env::temp_dir().join(format!("dekta-test-multi-{}", random_hex::<12>()?));
        let host = Host::open(dir.clone())?;
        let probe = bind(0)?;
        let port = probe.local_addr()?.port();
        drop(probe);
        host.configure(port, host.view().startup, host.view().close_to_tray)?;
        let certificate = hex::decode(&lock(&host.config).certificate)?;
        let mut phones = Vec::new();
        for name in ["First phone", "Second phone"] {
            let qr: Value = serde_json::from_str(&host.new_pairing(None)?)?;
            let id = qr["device_id"].as_str().context("device ID")?;
            let hello = json!({
                "v": 1, "type": "hello", "device_id": id, "token": qr["token"], "name": name
            });
            let mut client = phone(port, Some(certificate.clone())).await?;
            request(&mut client, hello).await?;
            receive(&mut client, "pairing_pending").await?;
            host.decide(id, true)?;
            assert_eq!(receive(&mut client, "welcome").await?["host_id"], qr["host_id"]);
            receive(&mut client, "stats").await?;
            phones.push(client);
        }
        let view = host.view();
        assert_eq!(view.connected, 2);
        assert_eq!(view.devices.iter().filter(|device| device.online).count(), 2);
        let press = json!({
            "v": 1, "type": "press", "id": "tap", "action": {"kind": "text", "text": ""}
        });
        for client in &mut phones {
            request(client, press.clone()).await?;
        }
        for client in &mut phones {
            assert_eq!(receive(client, "action_applied").await?["id"], "tap");
        }
        let shutdown = tauri::async_runtime::spawn({
            let host = host.clone();
            async move { host.shutdown().await }
        });
        for client in &mut phones {
            assert_eq!(receive(client, "error").await?["code"], "host_disconnected");
        }
        time::timeout(Duration::from_secs(2), shutdown).await??;
        assert_eq!(host.listeners.load(Ordering::Acquire), 0);
        fs::remove_file(dir.join("host.json"))?;
        fs::remove_dir(dir)?;
        Ok(())
    })
}

#[test]
fn migrates_plaintext_key_to_dpapi_without_changing_identity() -> Result<()> {
    tauri::async_runtime::block_on(async {
        let dir = std::env::temp_dir().join(format!("dekta-test-key-{}", random_hex::<12>()?));
        fs::create_dir_all(&dir)?;
        let identity = rcgen::generate_simple_self_signed(vec!["dekta.local".into()])?;
        let legacy = Config {
            id: random_hex::<16>()?,
            certificate: hex::encode(identity.cert.der()),
            key: hex::encode(identity.signing_key.serialize_der()),
            devices: Vec::new(),
            port: wire::PORT,
            close_to_tray: true,
            tray_notice_shown: false,
        };
        fs::write(dir.join("host.json"), serde_json::to_vec(&legacy)?)?;
        let fingerprint = digest(&hex::decode(&legacy.certificate)?);

        let host = Host::open(dir.clone())?;
        assert_eq!(lock(&host.identity).fingerprint, fingerprint);
        let probe = bind(0)?;
        let port = probe.local_addr()?.port();
        drop(probe);
        host.configure(port, host.view().startup, host.view().close_to_tray)?;
        let qr: Value = serde_json::from_str(&host.new_pairing(None)?)?;
        assert_eq!(qr["fingerprint"], fingerprint);
        assert_eq!(qr["host_id"], legacy.id);

        let stored: Config = serde_json::from_slice(&fs::read(dir.join("host.json"))?)?;
        assert!(stored.key.starts_with(PROTECTED_KEY_PREFIX));
        assert_ne!(stored.key, legacy.key);
        assert!(!stored.key.contains(&legacy.key));
        assert_eq!(unprotect_key(&stored.key)?, legacy.key);

        drop(host);
        let reopened = Host::open(dir.clone())?;
        assert_eq!(lock(&reopened.identity).fingerprint, fingerprint);
        assert_eq!(lock(&reopened.config).id, legacy.id);
        assert_eq!(lock(&reopened.config).key, stored.key);
        drop(reopened);
        fs::remove_file(dir.join("host.json"))?;
        fs::remove_dir(dir)?;
        Ok(())
    })
}

#[test]
fn tracks_online_status_preserves_action_errors_and_regenerates_identity() -> Result<()> {
    tauri::async_runtime::block_on(async {
        let dir = std::env::temp_dir().join(format!("dekta-test-polish-{}", random_hex::<12>()?));
        let host = Host::open(dir.clone())?;
        let probe = bind(0)?;
        let port = probe.local_addr()?.port();
        drop(probe);
        host.configure(port, host.view().startup, host.view().close_to_tray)?;

        let initial_view = host.view();
        assert_eq!(initial_view.cert_status, CertStatus::Valid);
        assert_eq!(initial_view.cert_expires.as_deref(), Some("4096-01-01"));

        let certificate = hex::decode(&lock(&host.config).certificate)?;
        let qr: Value = serde_json::from_str(&host.new_pairing(None)?)?;
        let id = qr["device_id"].as_str().context("device ID")?.to_owned();
        let hello = json!({"v":1, "type":"hello", "device_id": id, "token":qr["token"], "name":"Pixel"});
        let mut paired = phone(port, Some(certificate.clone())).await?;
        request(&mut paired, hello).await?;
        receive(&mut paired, "pairing_pending").await?;
        host.decide(&id, true)?;
        receive(&mut paired, "welcome").await?;

        // Wait briefly for Active registration if needed, then verify per-device online status.
        let online_view = host.view();
        assert_eq!(online_view.connected, 1);
        assert_eq!(online_view.devices.len(), 1);
        assert!(online_view.devices[0].online);

        // Verify actionable error message from desktop::run is preserved.
        request(
            &mut paired,
            json!({
                "v":1,
                "type":"press",
                "id":"err1",
                "action":{"kind":"app_volume","app":"definitely-not-running-app.exe","operation":"mute"}
            }),
        )
        .await?;
        request(&mut paired, json!({"v":1, "type":"release", "id":"err1"})).await?;
        let err = receive(&mut paired, "error").await?;
        assert_eq!(err["code"], "action_failed");
        assert_eq!(err["id"], "err1");
        assert_ne!(err["message"], "Action failed");
        assert!(
            err["message"].as_str().is_some_and(|m| !m.is_empty()),
            "expected descriptive action error, got {err}"
        );

        // Regenerating identity clears devices, rotates fingerprint/host_id, and revokes live phone.
        let old_fp = online_view.fingerprint;
        host.regenerate_identity()?;
        assert_eq!(receive(&mut paired, "error").await?["code"], "revoked");
        let after = host.view();
        assert_ne!(after.fingerprint, old_fp);
        assert!(after.devices.is_empty());
        assert_eq!(after.cert_status, CertStatus::Valid);

        lock(&host.listener).take();
        fs::remove_file(dir.join("host.json"))?;
        fs::remove_dir(dir)?;
        Ok(())
    })
}

#[test]
fn parses_certificate_validity_states_and_sanitizes_errors() -> Result<()> {
    let mut expired_params = rcgen::CertificateParams::new(vec!["dekta.local".into()])?;
    expired_params.not_before = rcgen::date_time_ymd(2020, 1, 1);
    expired_params.not_after = rcgen::date_time_ymd(2025, 1, 1);
    let key = rcgen::KeyPair::generate()?;
    let expired_cert = expired_params.self_signed(&key)?;
    let parsed = parse_cert_validity(expired_cert.der());
    assert!(parsed.is_some());
    let now_2026 = days_from_civil(2026, 12, 6) * 86_400;
    let (status, expires, days) = cert_status_at(parsed.as_ref(), now_2026);
    assert_eq!(status, CertStatus::Expired);
    assert_eq!(expires.as_deref(), Some("2025-01-01"));
    assert!(days.unwrap_or(0) < 0);

    let now_2024_dec_20 = days_from_civil(2024, 12, 20) * 86_400;
    let (expiring_status, _, exp_days) = cert_status_at(parsed.as_ref(), now_2024_dec_20);
    assert_eq!(expiring_status, CertStatus::Expiring);
    assert_eq!(exp_days, Some(12));

    assert_eq!(
        sanitize_action_error(&anyhow::anyhow!(
            "No active\n\taudio   session (os error 2)"
        )),
        "No active audio session"
    );
    assert_eq!(
        sanitize_action_error(&anyhow::anyhow!("C:\\Users\\Alice\\secret.exe failed")),
        "Action failed"
    );
    assert_eq!(
        sanitize_action_error(&anyhow::anyhow!("   \n\t ")),
        "Action failed"
    );
    Ok(())
}
