//! Ekspor/impor terenkripsi berpassword tanpa dependensi eksternal.
//!
//! Konstruksi (format v1), dibangun hanya dari SHA-256 core
//! (`sha256.rs`):
//! - KDF: PBKDF2-HMAC-SHA256, iterasi banyak
//!   ([`DEFAULT_KDF_ITERATIONS`]), salt acak 16 byte dari pemanggil.
//! - Kunci enkripsi dan kunci MAC diturunkan terpisah dari master
//!   key dengan label domain berbeda + nonce (HMAC-SHA256).
//! - Enkripsi: stream cipher HMAC-SHA256 counter mode — blok
//!   keystream `HMAC(enc_key, nonce || counter_be64)`, XOR plaintext.
//! - Autentikasi: encrypt-then-MAC, tag HMAC-SHA256 atas seluruh
//!   header + ciphertext. Password salah dan tamper sama-sama
//!   ditolak sebagai [`VaultError::AuthenticationFailed`].
//!
//! Batas yang jujur, jangan diklaim lebih:
//! - Ini BUKAN AES dan bukan AEAD standar (bukan AES-GCM/ChaCha20-
//!   Poly1305); keamanannya bersandar pada HMAC-SHA256 sebagai PRF
//!   dan pemisahan kunci di atas. Belum diaudit pihak luar.
//! - PBKDF2 tidak memory-hard (bukan Argon2/scrypt): password lemah
//!   tetap bisa ditebak offline, iterasi hanya memperlambat.
//! - Salt dan nonce WAJIB acak kriptografis dan unik per ekspor dari
//!   shell (mis. `SecureRandom` Android). Core tidak punya sumber
//!   acak. Salt+nonce yang sama dengan password yang sama mengulang
//!   keystream dan membocorkan XOR dua plaintext.
//! - Panjang plaintext terlihat dari ukuran berkas; tidak ada
//!   penyembunyian metadata. Password hilang = data hilang, tidak
//!   ada jalur pemulihan.
//! - Isi yang diekspor adalah tanggung jawab shell; modul ini tidak
//!   membaca/menampilkan isi profil `.xml`.

use crate::sha256::sha256_hex;

pub const VAULT_VERSION: u8 = 1;
pub const DEFAULT_KDF_ITERATIONS: u32 = 210_000;
pub const SALT_LEN: usize = 16;
pub const NONCE_LEN: usize = 16;
const MAGIC: &[u8; 6] = b"FLRVLT";
const TAG_LEN: usize = 32;
const MAX_KDF_ITERATIONS: u32 = 2_000_000;

#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum VaultError {
    EmptyPassword,
    InvalidIterations,
    /// Berkas terpotong / struktur tidak dikenal.
    Malformed,
    UnsupportedVersion(u8),
    /// Password salah atau berkas diubah; sengaja tidak dibedakan.
    AuthenticationFailed,
}

impl VaultError {
    pub fn code(self) -> &'static str {
        match self {
            VaultError::EmptyPassword => "VAULT_PASSWORD_EMPTY",
            VaultError::InvalidIterations => "VAULT_ITERATIONS_INVALID",
            VaultError::Malformed => "VAULT_MALFORMED",
            VaultError::UnsupportedVersion(_) => "VAULT_VERSION_UNSUPPORTED",
            VaultError::AuthenticationFailed => "VAULT_AUTH_FAILED",
        }
    }
}

fn sha256_bytes(data: &[u8]) -> [u8; 32] {
    let hex = sha256_hex(data);
    let bytes = hex.as_bytes();
    let mut out = [0u8; 32];
    for i in 0..32 {
        // Input selalu keluaran sha256_hex (hex huruf kecil), jadi 0 tidak pernah dipakai.
        let hi = (bytes[i * 2] as char).to_digit(16).unwrap_or(0);
        let lo = (bytes[i * 2 + 1] as char).to_digit(16).unwrap_or(0);
        out[i] = ((hi << 4) | lo) as u8;
    }
    out
}

/// HMAC-SHA256 (RFC 2104) dari primitif SHA-256 core.
fn hmac_sha256(key: &[u8], parts: &[&[u8]]) -> [u8; 32] {
    let mut key_block = [0u8; 64];
    if key.len() > 64 {
        key_block[..32].copy_from_slice(&sha256_bytes(key));
    } else {
        key_block[..key.len()].copy_from_slice(key);
    }
    let mut inner = Vec::with_capacity(64 + parts.iter().map(|p| p.len()).sum::<usize>());
    inner.extend(key_block.iter().map(|b| b ^ 0x36));
    for part in parts {
        inner.extend_from_slice(part);
    }
    let inner_hash = sha256_bytes(&inner);
    let mut outer = Vec::with_capacity(64 + 32);
    outer.extend(key_block.iter().map(|b| b ^ 0x5c));
    outer.extend_from_slice(&inner_hash);
    sha256_bytes(&outer)
}

/// PBKDF2-HMAC-SHA256, dkLen 32 (satu blok).
fn pbkdf2_hmac_sha256(password: &[u8], salt: &[u8], iterations: u32) -> [u8; 32] {
    let mut u = hmac_sha256(password, &[salt, &1u32.to_be_bytes()]);
    let mut out = u;
    for _ in 1..iterations {
        u = hmac_sha256(password, &[&u]);
        for i in 0..32 {
            out[i] ^= u[i];
        }
    }
    out
}

fn derive_keys(
    password: &[u8],
    salt: &[u8],
    nonce: &[u8],
    iterations: u32,
) -> ([u8; 32], [u8; 32]) {
    let master = pbkdf2_hmac_sha256(password, salt, iterations);
    let enc_key = hmac_sha256(&master, &[b"finalslr-vault-enc-v1", nonce]);
    let mac_key = hmac_sha256(&master, &[b"finalslr-vault-mac-v1", nonce]);
    (enc_key, mac_key)
}

fn apply_keystream(enc_key: &[u8; 32], nonce: &[u8], data: &mut [u8]) {
    for (index, chunk) in data.chunks_mut(32).enumerate() {
        let block = hmac_sha256(enc_key, &[nonce, &(index as u64).to_be_bytes()]);
        for (byte, key_byte) in chunk.iter_mut().zip(block.iter()) {
            *byte ^= key_byte;
        }
    }
}

fn constant_time_eq(a: &[u8], b: &[u8]) -> bool {
    if a.len() != b.len() {
        return false;
    }
    let mut diff = 0u8;
    for i in 0..a.len() {
        diff |= a[i] ^ b[i];
    }
    diff == 0
}

/// Enkripsi dengan iterasi bawaan. `salt`/`nonce` acak unik dari shell.
pub fn encrypt(
    password: &[u8],
    plaintext: &[u8],
    salt: &[u8; SALT_LEN],
    nonce: &[u8; NONCE_LEN],
) -> Result<Vec<u8>, VaultError> {
    encrypt_with_iterations(password, plaintext, salt, nonce, DEFAULT_KDF_ITERATIONS)
}

pub fn encrypt_with_iterations(
    password: &[u8],
    plaintext: &[u8],
    salt: &[u8; SALT_LEN],
    nonce: &[u8; NONCE_LEN],
    iterations: u32,
) -> Result<Vec<u8>, VaultError> {
    if password.is_empty() {
        return Err(VaultError::EmptyPassword);
    }
    if iterations == 0 || iterations > MAX_KDF_ITERATIONS {
        return Err(VaultError::InvalidIterations);
    }
    let (enc_key, mac_key) = derive_keys(password, salt, nonce, iterations);
    // Header: magic | versi | iterasi be32 | salt_len | nonce_len | salt | nonce
    let mut out = Vec::with_capacity(6 + 1 + 4 + 1 + 1 + SALT_LEN + NONCE_LEN + plaintext.len() + TAG_LEN);
    out.extend_from_slice(MAGIC);
    out.push(VAULT_VERSION);
    out.extend_from_slice(&iterations.to_be_bytes());
    out.push(SALT_LEN as u8);
    out.push(NONCE_LEN as u8);
    out.extend_from_slice(salt);
    out.extend_from_slice(nonce);
    let header_len = out.len();
    out.extend_from_slice(plaintext);
    apply_keystream(&enc_key, nonce, &mut out[header_len..]);
    let tag = hmac_sha256(&mac_key, &[&out]);
    out.extend_from_slice(&tag);
    Ok(out)
}

/// Dekripsi + verifikasi tag sebelum plaintext dikembalikan.
/// Password salah/tamper/terpotong tidak pernah menghasilkan data.
pub fn decrypt(password: &[u8], sealed: &[u8]) -> Result<Vec<u8>, VaultError> {
    if password.is_empty() {
        return Err(VaultError::EmptyPassword);
    }
    let min_len = 6 + 1 + 4 + 1 + 1 + SALT_LEN + NONCE_LEN + TAG_LEN;
    if sealed.len() < min_len || &sealed[..6] != MAGIC {
        return Err(VaultError::Malformed);
    }
    let version = sealed[6];
    if version != VAULT_VERSION {
        return Err(VaultError::UnsupportedVersion(version));
    }
    let iterations = u32::from_be_bytes([sealed[7], sealed[8], sealed[9], sealed[10]]);
    if iterations == 0 || iterations > MAX_KDF_ITERATIONS {
        return Err(VaultError::InvalidIterations);
    }
    if sealed[11] as usize != SALT_LEN || sealed[12] as usize != NONCE_LEN {
        return Err(VaultError::Malformed);
    }
    let salt = &sealed[13..13 + SALT_LEN];
    let nonce = &sealed[13 + SALT_LEN..13 + SALT_LEN + NONCE_LEN];
    let header_len = 13 + SALT_LEN + NONCE_LEN;
    let (body, tag) = sealed.split_at(sealed.len() - TAG_LEN);
    let (enc_key, mac_key) = derive_keys(password, salt, nonce, iterations);
    let expected_tag = hmac_sha256(&mac_key, &[body]);
    if !constant_time_eq(&expected_tag, tag) {
        return Err(VaultError::AuthenticationFailed);
    }
    let mut plaintext = body[header_len..].to_vec();
    apply_keystream(&enc_key, nonce, &mut plaintext);
    Ok(plaintext)
}

#[cfg(test)]
mod tests {
    use super::*;

    const SALT: [u8; SALT_LEN] = [7u8; SALT_LEN];
    const NONCE: [u8; NONCE_LEN] = [9u8; NONCE_LEN];
    // Iterasi kecil khusus test; jalur produksi memakai default.
    const TEST_ITER: u32 = 1_000;

    fn hex(bytes: &[u8]) -> String {
        bytes.iter().map(|b| format!("{b:02x}")).collect()
    }

    #[test]
    fn hmac_and_pbkdf2_known_vectors() {
        // RFC 4231 test case 1.
        assert_eq!(
            hex(&hmac_sha256(&[0x0b; 20], &[b"Hi There"])),
            "b0344c61d8db38535ca8afceaf0bf12b881dc200c9833da726e9376c2e32cff7"
        );
        // Vektor PBKDF2-HMAC-SHA256 password/salt, 1 iterasi.
        assert_eq!(
            hex(&pbkdf2_hmac_sha256(b"password", b"salt", 1)),
            "120fb6cffcf8b32c43e7225256c4f837a86548c92ccc35480805987cb70be17b"
        );
        assert_eq!(
            hex(&pbkdf2_hmac_sha256(b"password", b"salt", 2)),
            "ae4d0c95af6b46d32d0adff928f06dd02a303f8ef3c251dfd6e2d85a95474c43"
        );
    }

    #[test]
    fn roundtrip_empty_and_large() {
        for plaintext in [&b""[..], b"isi backup uji", &[42u8; 100_000][..]] {
            let sealed = encrypt_with_iterations(b"kata sandi uji", plaintext, &SALT, &NONCE, TEST_ITER)
                .unwrap();
            if !plaintext.is_empty() {
                assert_ne!(&sealed[45..45 + plaintext.len().min(8)], &plaintext[..plaintext.len().min(8)]);
            }
            let opened = decrypt(b"kata sandi uji", &sealed).unwrap();
            assert_eq!(opened, plaintext);
        }
    }

    #[test]
    fn wrong_password_and_tamper_rejected() {
        let sealed = encrypt_with_iterations(b"benar", b"rahasia uji", &SALT, &NONCE, TEST_ITER)
            .unwrap();
        assert_eq!(decrypt(b"salah", &sealed), Err(VaultError::AuthenticationFailed));
        // Tamper ciphertext.
        let mut tampered = sealed.clone();
        tampered[50] ^= 1;
        assert_eq!(decrypt(b"benar", &tampered), Err(VaultError::AuthenticationFailed));
        // Tamper header (salt) ikut tertutup MAC.
        let mut tampered = sealed.clone();
        tampered[13] ^= 1;
        assert_eq!(decrypt(b"benar", &tampered), Err(VaultError::AuthenticationFailed));
        // Tamper tag.
        let mut tampered = sealed.clone();
        let last = tampered.len() - 1;
        tampered[last] ^= 1;
        assert_eq!(decrypt(b"benar", &tampered), Err(VaultError::AuthenticationFailed));
        // Terpotong dan versi asing.
        assert_eq!(decrypt(b"benar", &sealed[..40]), Err(VaultError::Malformed));
        let mut future = sealed.clone();
        future[6] = 99;
        assert_eq!(decrypt(b"benar", &future), Err(VaultError::UnsupportedVersion(99)));
    }

    #[test]
    fn empty_password_and_bad_iterations_rejected() {
        assert_eq!(
            encrypt_with_iterations(b"", b"x", &SALT, &NONCE, TEST_ITER),
            Err(VaultError::EmptyPassword)
        );
        assert_eq!(
            encrypt_with_iterations(b"x", b"x", &SALT, &NONCE, 0),
            Err(VaultError::InvalidIterations)
        );
        assert!(DEFAULT_KDF_ITERATIONS >= 100_000);
    }
}
