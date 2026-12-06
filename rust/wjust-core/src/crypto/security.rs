use sha2::{Digest, Sha256};
use subtle::ConstantTimeEq;
use zeroize::Zeroizing;

const SEAL_PEPPER: &str = "WjustMacro::v2.7::Seal::9f3a8c41d2e7";
const HASH_ITERATIONS: usize = 1024;

fn bytes_to_lower_hex(bytes: &[u8]) -> String {
    const HEX: &[u8; 16] = b"0123456789abcdef";
    let mut out = String::with_capacity(bytes.len() * 2);
    for &b in bytes {
        out.push(HEX[(b >> 4) as usize] as char);
        out.push(HEX[(b & 0x0F) as usize] as char);
    }
    out
}

fn sha256_hex(payload: &[u8]) -> String {
    let digest = Sha256::digest(payload);
    bytes_to_lower_hex(&digest)
}

/// 1024-round salted SHA-256 password hash matching `MacroSecurity.hashPassword`.
pub fn hash_password(password: &str, salt: &str) -> String {
    let initial = Zeroizing::new(format!("{}:{}:{}", salt, password, SEAL_PEPPER).into_bytes());
    let mut state = Zeroizing::new([0u8; 32]);
    state.copy_from_slice(&Sha256::digest(&initial[..]));
    for _ in 1..HASH_ITERATIONS {
        let next = Sha256::digest(&state[..]);
        state.copy_from_slice(&next);
    }
    bytes_to_lower_hex(&state[..])
}

/// Integrity seal matching `MacroSecurity.computeSeal`.
pub fn compute_macro_seal(
    is_locked: bool,
    is_passive: bool,
    passive_enabled: bool,
    expires_at_epoch_ms: i64,
    lock_password_hash: &str,
    lock_salt: &str,
    one_time_import_token: &str,
) -> String {
    let mut payload = String::with_capacity(256);
    payload.push_str(SEAL_PEPPER);
    payload.push_str("|locked=");
    payload.push_str(if is_locked { "true" } else { "false" });
    payload.push_str("|passive=");
    payload.push_str(if is_passive { "true" } else { "false" });
    payload.push_str("|passiveOn=");
    payload.push_str(if passive_enabled { "true" } else { "false" });
    payload.push_str("|exp=");
    payload.push_str(&expires_at_epoch_ms.to_string());
    payload.push_str("|hash=");
    payload.push_str(lock_password_hash);
    payload.push_str("|salt=");
    payload.push_str(lock_salt);
    if !one_time_import_token.trim().is_empty() {
        payload.push_str("|oneTime=");
        payload.push_str(one_time_import_token);
    }
    sha256_hex(payload.as_bytes())
}

/// Backward-compatible v2.7 integrity seal matching `MacroSecurity.computeLegacySealV27`.
pub fn compute_legacy_seal_v27(
    is_locked: bool,
    is_passive: bool,
    expires_at_epoch_ms: i64,
    lock_password_hash: &str,
    lock_salt: &str,
) -> String {
    let payload = format!(
        "{}|locked={}|passive={}|exp={}|hash={}|salt={}",
        SEAL_PEPPER,
        is_locked,
        is_passive,
        expires_at_epoch_ms,
        lock_password_hash,
        lock_salt
    );
    sha256_hex(payload.as_bytes())
}

/// Integrity seal matching `MacroSecurity.computeSetSeal`.
pub fn compute_set_seal(
    is_locked: bool,
    expires_at_epoch_ms: i64,
    lock_password_hash: &str,
    lock_salt: &str,
    one_time_import_token: &str,
) -> String {
    let mut payload = String::with_capacity(224);
    payload.push_str(SEAL_PEPPER);
    payload.push_str("|set|locked=");
    payload.push_str(if is_locked { "true" } else { "false" });
    payload.push_str("|exp=");
    payload.push_str(&expires_at_epoch_ms.to_string());
    payload.push_str("|hash=");
    payload.push_str(lock_password_hash);
    payload.push_str("|salt=");
    payload.push_str(lock_salt);
    if !one_time_import_token.trim().is_empty() {
        payload.push_str("|oneTime=");
        payload.push_str(one_time_import_token);
    }
    sha256_hex(payload.as_bytes())
}

/// Computes one-time token seals matching `MacroSecurity`:
/// - `kind == 0`: `computeOneTimeTokenSeal`
/// - `kind == 1`: `computeOneTimeBundleSeal`
/// - `kind == 2`: `computeSetOneTimeTokenSeal`
pub fn compute_one_time_seal(
    kind: i32,
    token: &str,
    origin_id: &str,
    exported_at_epoch_ms: i64,
) -> String {
    let clean_token = token.trim();
    if clean_token.is_empty() {
        return String::new();
    }
    let clean_origin = origin_id.trim();
    let payload = match kind {
        0 => format!("{}|oneTimeMacro|{}|origin={}", SEAL_PEPPER, clean_token, clean_origin),
        1 => format!(
            "{}|oneTimeBundle|{}|at={}|origin={}",
            SEAL_PEPPER, clean_token, exported_at_epoch_ms, clean_origin
        ),
        2 => format!("{}|oneTimeSet|{}|origin={}", SEAL_PEPPER, clean_token, clean_origin),
        _ => return String::new(),
    };
    sha256_hex(payload.as_bytes())
}

/// Constant-time string comparison via `subtle::ConstantTimeEq`.
pub fn constant_time_equals(a: &str, b: &str) -> bool {
    let ab = a.as_bytes();
    let bb = b.as_bytes();
    if ab.len() != bb.len() {
        return false;
    }
    bool::from(ab.ct_eq(bb))
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn hash_and_seals_are_64_char_hex_and_constant_time() {
        let h1 = hash_password("secret123", "deadbeef");
        let h2 = hash_password("secret123", "deadbeef");
        let h3 = hash_password("wrong", "deadbeef");
        assert_eq!(h1.len(), 64);
        assert!(constant_time_equals(&h1, &h2));
        assert!(!constant_time_equals(&h1, &h3));

        let seal = compute_macro_seal(true, true, false, 1_700_000_000_000, &h1, "deadbeef", "");
        assert_eq!(seal.len(), 64);
        let set_seal = compute_set_seal(true, 1_700_000_000_000, &h1, "deadbeef", "tok1");
        assert_eq!(set_seal.len(), 64);
        assert_eq!(compute_one_time_seal(0, "   ", "id1", 0), "");
        assert_eq!(compute_one_time_seal(0, "tok", "id1", 0).len(), 64);
        assert_eq!(compute_one_time_seal(1, "tok", "id1", 999).len(), 64);
        assert_eq!(compute_one_time_seal(2, "tok", "id1", 0).len(), 64);
    }
}
