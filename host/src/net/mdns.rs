use mdns_sd::{ServiceDaemon, ServiceInfo};
use std::net::{IpAddr, Ipv4Addr};

pub(super) const SERVICE: &str = "_dekta._tcp.local.";

pub(super) struct Listener {
    pub(super) abort: tauri::async_runtime::JoinHandle<()>,
    pub(super) service: Option<ServiceDaemon>,
    pub(super) fullname: String,
}

impl Listener {
    pub(super) fn update_mdns(&mut self, id: &str, port: u16) {
        if let Some(service) = self.service.take() {
            let _ = service.unregister(&self.fullname);
            let _ = service.shutdown();
        }
        self.fullname = format!("{id}.{SERVICE}");
        self.service = register_mdns(id, port);
    }
}

impl Drop for Listener {
    fn drop(&mut self) {
        self.abort.abort();
        if let Some(service) = self.service.take() {
            let _ = service.unregister(&self.fullname);
            let _ = service.shutdown();
        }
    }
}

pub(super) fn register_mdns(id: &str, port: u16) -> Option<ServiceDaemon> {
    ServiceDaemon::new().ok().and_then(|daemon| {
        let info = ServiceInfo::new(
            SERVICE,
            id,
            &format!("{id}.local."),
            &[] as &[IpAddr],
            port,
            &[("id", id), ("v", "1")][..],
        )
        .ok()?
        .enable_addr_auto();
        daemon.register(info).ok()?;
        Some(daemon)
    })
}

pub(super) fn is_lan(ip: Ipv4Addr) -> bool {
    ip.is_private() || ip.is_link_local() || ip.is_loopback()
}

pub(super) fn addresses() -> Vec<Ipv4Addr> {
    let primary = local_ip_address::local_ip().ok();
    let mut addresses = local_ip_address::list_afinet_netifas()
        .unwrap_or_default()
        .into_iter()
        .filter_map(|(_, address)| match address {
            IpAddr::V4(ip) if is_lan(ip) && !ip.is_loopback() => Some(ip),
            _ => None,
        })
        .collect::<Vec<_>>();
    addresses.sort_unstable();
    addresses.dedup();
    addresses.sort_by_key(|ip| Some(IpAddr::V4(*ip)) != primary);
    addresses.truncate(12);
    addresses
}
