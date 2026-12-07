use aes_gcm::aead::{Aead, KeyInit, Payload};
use aes_gcm::{Aes256Gcm, Nonce};
use sha2::{Digest, Sha256};
use zeroize::Zeroizing;

pub const MAGIC: [u8; 4] = *b"WJM1";
pub const VERSION_BYTE: u8 = 0x01;
pub const SALT_LEN: usize = 16;
pub const IV_LEN: usize = 12;
pub const GCM_TAG_LEN: usize = 16;
pub const HEADER_AAD_LEN: usize = 4 + 1 + SALT_LEN; // 21 bytes
pub const MIN_FILE_LEN: usize = HEADER_AAD_LEN + IV_LEN + GCM_TAG_LEN; // 49 bytes
const KDF_ROUNDS: u16 = 2048;

#[derive(Debug, PartialEq, Eq)]
pub enum WjmError {
    EmptyInput,
    InvalidHeader,
    UnsupportedVersion(u8),
    CryptoFailed,
}

fn assemble_master_material() -> Zeroizing<Vec<u8>> {
    const P1: [u8; 9] = [0x57, 0x6A, 0x75, 0x73, 0x74, 0x50, 0x6C, 0x61, 0x79];
    const P2: [u8; 8] = [0x2D, 0x57, 0x4A, 0x4D, 0x2D, 0x56, 0x31, 0x2D];
    const P3: [u8; 13] = [
        0x4D, 0x61, 0x63, 0x72, 0x6F, 0x45, 0x6E, 0x63, 0x23, 0x39, 0x37, 0x34, 0x31,
    ];
    const MASK: u8 = 0x5A;

    let mut out = Zeroizing::new(Vec::with_capacity(P1.len() + P2.len() + P3.len()));
    for &v in &P1 {
        out.push(v ^ MASK);
    }
    for &v in &P2 {
        out.push(v ^ (MASK >> 1));
    }
    for &v in &P3 {
        out.push(v ^ 0x3C);
    }
    out
}

fn derive_aes256_key(salt: &[u8]) -> Zeroizing<[u8; 32]> {
    let master = assemble_master_material();
    let mut hasher = Sha256::new();
    hasher.update(&master[..]);
    hasher.update(salt);
    hasher.update(MAGIC);
    let mut state = Zeroizing::new([0u8; 32]);
    state.copy_from_slice(&hasher.finalize());

    for round in 1..KDF_ROUNDS {
        let mut h = Sha256::new();
        h.update(&state[..]);
        h.update(salt);
        h.update([(round & 0xFF) as u8, ((round >> 8) & 0xFF) as u8]);
        state.copy_from_slice(&h.finalize());
    }
    state
}

/// Encrypts raw ZIP bundle bytes into an authenticated `WJM1` AES-256-GCM binary container.
pub fn encrypt_zip_bytes(zip_bytes: &[u8]) -> Result<Vec<u8>, WjmError> {
    if zip_bytes.is_empty() {
        return Err(WjmError::EmptyInput);
    }
    let mut salt = [0u8; SALT_LEN];
    let mut iv = [0u8; IV_LEN];
    getrandom::getrandom(&mut salt).map_err(|_| WjmError::CryptoFailed)?;
    getrandom::getrandom(&mut iv).map_err(|_| WjmError::CryptoFailed)?;
    encrypt_zip_bytes_with_nonce(zip_bytes, &salt, &iv)
}

pub(crate) fn encrypt_zip_bytes_with_nonce(
    zip_bytes: &[u8],
    salt: &[u8; SALT_LEN],
    iv: &[u8; IV_LEN],
) -> Result<Vec<u8>, WjmError> {
    if zip_bytes.is_empty() {
        return Err(WjmError::EmptyInput);
    }
    let mut aad = [0u8; HEADER_AAD_LEN];
    aad[0..4].copy_from_slice(&MAGIC);
    aad[4] = VERSION_BYTE;
    aad[5..HEADER_AAD_LEN].copy_from_slice(salt);

    let key = derive_aes256_key(salt);
    let cipher = Aes256Gcm::new_from_slice(&key[..]).map_err(|_| WjmError::CryptoFailed)?;
    let nonce = Nonce::from_slice(iv);
    let ciphertext = cipher
        .encrypt(
            nonce,
            Payload {
                msg: zip_bytes,
                aad: &aad,
            },
        )
        .map_err(|_| WjmError::CryptoFailed)?;

    let mut out = Vec::with_capacity(HEADER_AAD_LEN + IV_LEN + ciphertext.len());
    out.extend_from_slice(&aad);
    out.extend_from_slice(iv);
    out.extend_from_slice(&ciphertext);
    Ok(out)
}

/// Decrypts and authenticates a `WJM1` AES-256-GCM binary container back to raw ZIP bytes.
pub fn decrypt_zip_bytes(wjm_bytes: &[u8]) -> Result<Vec<u8>, WjmError> {
    if wjm_bytes.len() < MIN_FILE_LEN || wjm_bytes[0..4] != MAGIC {
        return Err(WjmError::InvalidHeader);
    }
    let version = wjm_bytes[4];
    if version != VERSION_BYTE {
        return Err(WjmError::UnsupportedVersion(version));
    }

    let aad = &wjm_bytes[0..HEADER_AAD_LEN];
    let salt = &wjm_bytes[5..HEADER_AAD_LEN];
    let iv = &wjm_bytes[HEADER_AAD_LEN..HEADER_AAD_LEN + IV_LEN];
    let ciphertext = &wjm_bytes[HEADER_AAD_LEN + IV_LEN..];

    let key = derive_aes256_key(salt);
    let cipher = Aes256Gcm::new_from_slice(&key[..]).map_err(|_| WjmError::CryptoFailed)?;
    let nonce = Nonce::from_slice(iv);
    cipher
        .decrypt(
            nonce,
            Payload {
                msg: ciphertext,
                aad,
            },
        )
        .map_err(|_| WjmError::CryptoFailed)
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn round_trip_encrypt_decrypt_succeeds() {
        let plain = b"PK\x03\x04wjust-macro-test-bundle-payload-1234567890";
        let encrypted = encrypt_zip_bytes(plain).expect("encrypt should succeed");
        assert_eq!(&encrypted[0..4], b"WJM1");
        assert_eq!(encrypted[4], VERSION_BYTE);
        let decrypted = decrypt_zip_bytes(&encrypted).expect("decrypt should succeed");
        assert_eq!(decrypted, plain);
    }

    #[test]
    fn rejects_tampered_aad_and_ciphertext() {
        let plain = b"secret-macro-zip";
        let encrypted = encrypt_zip_bytes(plain).unwrap();

        let mut bad_salt = encrypted.clone();
        bad_salt[6] ^= 0x01;
        assert_eq!(decrypt_zip_bytes(&bad_salt), Err(WjmError::CryptoFailed));

        let mut bad_ct = encrypted.clone();
        let last = bad_ct.len() - 1;
        bad_ct[last] ^= 0x80;
        assert_eq!(decrypt_zip_bytes(&bad_ct), Err(WjmError::CryptoFailed));

        let mut bad_ver = encrypted.clone();
        bad_ver[4] = 0x02;
        assert_eq!(decrypt_zip_bytes(&bad_ver), Err(WjmError::UnsupportedVersion(2)));

        assert_eq!(encrypt_zip_bytes(b""), Err(WjmError::EmptyInput));
        assert_eq!(decrypt_zip_bytes(b"NOTWJM"), Err(WjmError::InvalidHeader));
    }
}
