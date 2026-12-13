use super::{CertStatus, digest};
use anyhow::{Context, Result};
use base64::{Engine as _, engine::general_purpose::STANDARD};
use rustls::pki_types::{PrivateKeyDer, PrivatePkcs8KeyDer};
use std::sync::Arc;
use tokio_rustls::TlsAcceptor;
use windows::{
    Win32::{
        Foundation::{HLOCAL, LocalFree},
        Security::Cryptography::{
            CRYPT_INTEGER_BLOB, CRYPTPROTECT_UI_FORBIDDEN, CryptProtectData, CryptUnprotectData,
        },
    },
    core::PWSTR,
};

pub(super) const PROTECTED_KEY_PREFIX: &str = "dpapi:";

pub(super) struct Identity {
    pub(super) fingerprint: String,
    pub(super) tls: TlsAcceptor,
    pub(super) validity: Option<(i64, i64, String)>,
}

/// Encrypts the TLS private key for the current Windows user with DPAPI, so
/// host.json on its own is not enough to impersonate the host.
pub(super) fn protect_key(key: &str) -> Result<String> {
    let input = CRYPT_INTEGER_BLOB {
        cbData: u32::try_from(key.len())?,
        pbData: key.as_ptr() as *mut u8,
    };
    let mut output = CRYPT_INTEGER_BLOB::default();
    unsafe {
        CryptProtectData(
            &input,
            None,
            None,
            None,
            None,
            CRYPTPROTECT_UI_FORBIDDEN,
            &mut output,
        )
        .context("Could not protect host key")?;
        Ok(format!(
            "{PROTECTED_KEY_PREFIX}{}",
            STANDARD.encode(blob_bytes(&output))
        ))
    }
}

/// Returns the plain hex key. Settings saved before DPAPI protection are plain
/// hex already and are returned unchanged so they can be migrated by the caller.
pub(super) fn unprotect_key(stored: &str) -> Result<String> {
    let Some(encoded) = stored.strip_prefix(PROTECTED_KEY_PREFIX) else {
        return Ok(stored.to_owned());
    };
    let protected = STANDARD
        .decode(encoded)
        .context("Invalid protected host key")?;
    let input = CRYPT_INTEGER_BLOB {
        cbData: u32::try_from(protected.len())?,
        pbData: protected.as_ptr() as *mut u8,
    };
    let mut output = CRYPT_INTEGER_BLOB::default();
    unsafe {
        CryptUnprotectData(
            &input,
            None::<*mut PWSTR>,
            None,
            None,
            None,
            CRYPTPROTECT_UI_FORBIDDEN,
            &mut output,
        )
        .context("Could not unprotect host key")?;
        String::from_utf8(blob_bytes(&output)).context("Invalid host key")
    }
}

/// Copies a DPAPI output blob and releases the LocalAlloc memory behind it.
unsafe fn blob_bytes(blob: &CRYPT_INTEGER_BLOB) -> Vec<u8> {
    let bytes = unsafe { std::slice::from_raw_parts(blob.pbData, blob.cbData as usize) }.to_vec();
    unsafe {
        let _ = LocalFree(Some(HLOCAL(blob.pbData as *mut core::ffi::c_void)));
    }
    bytes
}

pub(super) fn build_identity(der: &[u8], key_hex: &str) -> Result<Identity> {
    let fingerprint = digest(der);
    let key = PrivateKeyDer::Pkcs8(PrivatePkcs8KeyDer::from(hex::decode(key_hex)?));
    let tls = rustls::ServerConfig::builder_with_provider(Arc::new(
        rustls::crypto::ring::default_provider(),
    ))
    .with_safe_default_protocol_versions()?
    .with_no_client_auth()
    .with_single_cert(vec![der.to_vec().into()], key)?;
    Ok(Identity {
        fingerprint,
        tls: TlsAcceptor::from(Arc::new(tls)),
        validity: parse_cert_validity(der),
    })
}

fn read_tlv(input: &[u8]) -> Option<(u8, &[u8], &[u8])> {
    let (&tag, rest) = input.split_first()?;
    if tag & 0x1F == 0x1F {
        return None;
    }
    let (&len_byte, mut rest) = rest.split_first()?;
    let len = if len_byte < 0x80 {
        len_byte as usize
    } else {
        let count = (len_byte & 0x7F) as usize;
        if count == 0 || count > 4 || rest.len() < count {
            return None;
        }
        let mut len = 0usize;
        for &b in &rest[..count] {
            len = (len << 8) | (b as usize);
        }
        rest = &rest[count..];
        len
    };
    if rest.len() < len {
        return None;
    }
    let (value, tail) = rest.split_at(len);
    Some((tag, value, tail))
}

fn days_in_month(year: i64, month: i64) -> i64 {
    match month {
        1 | 3 | 5 | 7 | 8 | 10 | 12 => 31,
        4 | 6 | 9 | 11 => 30,
        2 => {
            let leap = (year % 4 == 0 && year % 100 != 0) || year % 400 == 0;
            if leap { 29 } else { 28 }
        }
        _ => 0,
    }
}

pub(super) fn days_from_civil(y: i64, m: i64, d: i64) -> i64 {
    let y = y - if m <= 2 { 1 } else { 0 };
    let era = y.div_euclid(400);
    let yoe = y.rem_euclid(400);
    let doy = (153 * (m + if m > 2 { -3 } else { 9 }) + 2) / 5 + d - 1;
    let doe = yoe * 365 + yoe / 4 - yoe / 100 + doy;
    era * 146_097 + doe - 719_468
}

fn parse_digits(bytes: &[u8]) -> Option<i64> {
    let text = std::str::from_utf8(bytes).ok()?;
    if !text.bytes().all(|b| b.is_ascii_digit()) {
        return None;
    }
    text.parse().ok()
}

fn parse_der_time(tag: u8, bytes: &[u8]) -> Option<(i64, String)> {
    let (year, rest) = match tag {
        0x17 if bytes.len() == 13 && bytes[12] == b'Z' => {
            let yy = parse_digits(&bytes[..2])?;
            let year = if yy >= 50 { 1900 + yy } else { 2000 + yy };
            (year, &bytes[2..12])
        }
        0x18 if bytes.len() == 15 && bytes[14] == b'Z' => {
            (parse_digits(&bytes[..4])?, &bytes[4..14])
        }
        _ => return None,
    };
    let month = parse_digits(&rest[0..2])?;
    let day = parse_digits(&rest[2..4])?;
    let hour = parse_digits(&rest[4..6])?;
    let minute = parse_digits(&rest[6..8])?;
    let second = parse_digits(&rest[8..10])?;
    if !(1..=12).contains(&month)
        || !(1..=days_in_month(year, month)).contains(&day)
        || !(0..=23).contains(&hour)
        || !(0..=59).contains(&minute)
        || !(0..=60).contains(&second)
    {
        return None;
    }
    let secs = days_from_civil(year, month, day) * 86_400
        + hour * 3_600
        + minute * 60
        + second.min(59);
    Some((secs, format!("{year:04}-{month:02}-{day:02}")))
}

pub(super) fn parse_cert_validity(der: &[u8]) -> Option<(i64, i64, String)> {
    let (tag, cert_seq, _) = read_tlv(der)?;
    if tag != 0x30 {
        return None;
    }
    let (tag, mut tbs, _) = read_tlv(cert_seq)?;
    if tag != 0x30 {
        return None;
    }
    let (first_tag, _, rest) = read_tlv(tbs)?;
    tbs = if first_tag == 0xA0 {
        // Explicit [0] version present; next field is serialNumber.
        let (serial_tag, _, rest) = read_tlv(rest)?;
        if serial_tag != 0x02 {
            return None;
        }
        rest
    } else if first_tag == 0x02 {
        rest
    } else {
        return None;
    };
    // Skip signature AlgorithmIdentifier and issuer Name.
    let (sig_tag, _, tbs) = read_tlv(tbs)?;
    if sig_tag != 0x30 {
        return None;
    }
    let (issuer_tag, _, tbs) = read_tlv(tbs)?;
    if issuer_tag != 0x30 {
        return None;
    }
    let (val_tag, validity, _) = read_tlv(tbs)?;
    if val_tag != 0x30 {
        return None;
    }
    let (nb_tag, nb_bytes, validity) = read_tlv(validity)?;
    let (na_tag, na_bytes, _) = read_tlv(validity)?;
    let (not_before, _) = parse_der_time(nb_tag, nb_bytes)?;
    let (not_after, expires) = parse_der_time(na_tag, na_bytes)?;
    Some((not_before, not_after, expires))
}

pub(super) fn cert_status_at(
    validity: Option<&(i64, i64, String)>,
    now: i64,
) -> (CertStatus, Option<String>, Option<i64>) {
    let Some((not_before, not_after, expires)) = validity else {
        return (CertStatus::Invalid, None, None);
    };
    let remaining_secs = not_after.saturating_sub(now);
    let days = remaining_secs.div_euclid(86_400);
    let status = if now < *not_before || now >= *not_after {
        CertStatus::Expired
    } else if remaining_secs <= 30 * 86_400 {
        CertStatus::Expiring
    } else {
        CertStatus::Valid
    };
    (status, Some(expires.clone()), Some(days))
}
