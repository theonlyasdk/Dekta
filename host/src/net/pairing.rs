use super::{Device, Host, digest, lock, mdns::addresses, random_hex};
use crate::wire::{self, Pairing};
use anyhow::{Context, Result, ensure};
use std::time::{Duration, Instant};
use subtle::ConstantTimeEq;
use tokio::sync::oneshot;

const PAIRING_LIFETIME: Duration = Duration::from_secs(120);

pub(super) struct Invitation {
    pub(super) id: String,
    pub(super) token: String,
    pub(super) usb_only: bool,
    pub(super) until: Instant,
    pub(super) candidate: Option<Candidate>,
}

pub(super) struct Candidate {
    pub(super) name: String,
    pub(super) decision: oneshot::Sender<bool>,
}

impl Host {
    pub fn new_pairing(&self, usb_port: Option<u16>) -> Result<String> {
        let listener = lock(&self.listener);
        ensure!(listener.is_some(), "Port unavailable");
        let id = random_hex::<16>()?;
        let token = random_hex::<32>()?;
        let fingerprint = lock(&self.identity).fingerprint.clone();
        let config = lock(&self.config);
        ensure!(
            usb_port.is_none_or(|port| port == config.port),
            "Port changed. Try again."
        );
        let usb_only = usb_port.is_some();
        let pairing = serde_json::to_string(&Pairing {
            v: wire::VERSION,
            kind: "pairing",
            host_id: &config.id,
            addresses: if usb_only { Vec::new() } else { addresses() },
            transport: usb_only.then_some("usb"),
            port: config.port,
            fingerprint: &fingerprint,
            device_id: &id,
            token: &token,
        })?;
        drop(config);
        drop(listener);
        *lock(&self.invitation) = Some(Invitation {
            id,
            token,
            usb_only,
            until: Instant::now() + PAIRING_LIFETIME,
            candidate: None,
        });
        self.emit_view();
        Ok(pairing)
    }

    pub fn decide(&self, id: &str, allow: bool) -> Result<()> {
        let mut invitation = lock(&self.invitation);
        let current = invitation.as_ref().context("Pairing expired")?;
        ensure!(
            current.id == id && current.until > Instant::now(),
            "Pairing expired"
        );
        let candidate = current.candidate.as_ref().context("No pairing request")?;
        if allow {
            ensure!(!candidate.decision.is_closed(), "Phone disconnected");
            self.update_config(|config| {
                config.devices.push(Device {
                    id: id.into(),
                    name: candidate.name.clone(),
                    secret: digest(current.token.as_bytes()),
                });
                Ok(())
            })?;
        }
        if let Some(candidate) = invitation.take().and_then(|item| item.candidate) {
            let _ = candidate.decision.send(allow);
        }
        drop(invitation);
        self.emit_view();
        Ok(())
    }

    pub fn rename(&self, id: &str, name: &str) -> Result<()> {
        let name = name.trim();
        ensure!(
            !name.is_empty() && name.chars().count() <= 48,
            "Use 1–48 characters"
        );
        self.update_config(|config| {
            config
                .devices
                .iter_mut()
                .find(|device| device.id == id)
                .context("Device unavailable")?
                .name = name.into();
            Ok(())
        })?;
        self.emit_view();
        Ok(())
    }

    pub fn revoke(&self, id: &str) -> Result<()> {
        self.update_config(|config| {
            config.devices.retain(|device| device.id != id);
            Ok(())
        })?;
        self.permissions
            .send_modify(|current| *current = current.wrapping_add(1));
        self.emit_view();
        Ok(())
    }

    pub(super) fn request_pairing(
        &self,
        id: &str,
        token: &str,
        name: String,
        loopback: bool,
    ) -> Option<(oneshot::Receiver<bool>, Instant)> {
        let mut invitation = lock(&self.invitation);
        let current = invitation.as_mut()?;
        if current.until <= Instant::now()
            || (current.usb_only && !loopback)
            || current.id != id
            || !bool::from(current.token.as_bytes().ct_eq(token.as_bytes()))
        {
            return None;
        }
        if current
            .candidate
            .as_ref()
            .is_some_and(|candidate| !candidate.decision.is_closed())
        {
            return None;
        }
        let until = current.until;
        let (decision, response) = oneshot::channel();
        current.candidate = Some(Candidate { name, decision });
        drop(invitation);
        self.emit_view();
        Some((response, until))
    }

    pub(super) fn clear_candidate(&self, id: &str) {
        let mut invitation = lock(&self.invitation);
        if invitation.as_ref().is_some_and(|item| item.id == id) {
            invitation.take();
            drop(invitation);
            self.emit_view();
        }
    }
}
