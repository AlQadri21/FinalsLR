//! OTA: verifikasi manifest GitHub raw sebelum apa pun dipasang.
//! Downgrade ditolak, hash dan ukuran wajib cocok, URL hanya host yang dikenal.

use crate::sha256::sha256_hex;

pub const OTA_BASE_URL: &str =
    "https://raw.githubusercontent.com/AlQadri21/FinalsLR/main/server/rust-releases";

#[derive(Clone, Debug, PartialEq)]
pub struct ReleaseInfo {
    pub pack_version: u32,
    pub apk_version_code: u32,
    pub apk_version_name: String,
}

#[derive(Clone, Debug, PartialEq)]
pub struct ManifestFile {
    pub path: String,
    pub size: u64,
    pub sha256: String,
}

pub fn validate_base_url(url: &str) -> Result<(), &'static str> {
    if url == OTA_BASE_URL {
        Ok(())
    } else {
        Err("OTA_URL_TIDAK_DIKENAL")
    }
}

#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum UpgradeDecision {
    UpToDate,
    UpgradeAvailable,
}

/// Downgrade ditolak di dimensi mana pun: pack lebih tua ATAU APK
/// lebih tua dari yang terpasang tidak pernah dipasang, walaupun
/// dimensi lain lebih baru. Error menyebut versi yang ditolak.
pub fn check_upgrade(
    installed_pack: u32,
    installed_code: u32,
    remote: &ReleaseInfo,
) -> Result<UpgradeDecision, String> {
    if remote.pack_version < installed_pack {
        return Err(format!(
            "OTA_DOWNGRADE_DITOLAK pack {} < terpasang {}",
            remote.pack_version, installed_pack
        ));
    }
    if remote.apk_version_code < installed_code {
        return Err(format!(
            "OTA_DOWNGRADE_DITOLAK apk {} ({}) < terpasang {}",
            remote.apk_version_name, remote.apk_version_code, installed_code
        ));
    }
    if remote.pack_version > installed_pack || remote.apk_version_code > installed_code {
        Ok(UpgradeDecision::UpgradeAvailable)
    } else {
        Ok(UpgradeDecision::UpToDate)
    }
}

/// Pack/APK lebih tua dari yang terpasang tidak pernah ditawarkan.
pub fn is_upgrade(installed_pack: u32, installed_code: u32, remote: &ReleaseInfo) -> bool {
    check_upgrade(installed_pack, installed_code, remote)
        == Ok(UpgradeDecision::UpgradeAvailable)
}

pub fn verify_file(entry: &ManifestFile, bytes: &[u8]) -> Result<(), String> {
    if bytes.len() as u64 != entry.size {
        return Err(format!(
            "OTA_UKURAN_TIDAK_COCOK {} (manifest {}, unduhan {})",
            entry.path,
            entry.size,
            bytes.len()
        ));
    }
    let hash = sha256_hex(bytes);
    if !hash.eq_ignore_ascii_case(&entry.sha256) {
        return Err(format!("OTA_HASH_TIDAK_COCOK {}", entry.path));
    }
    Ok(())
}

/// Verifikasi semua berkas manifest terhadap unduhan shell.
/// Berkas hilang, path tidak aman, ukuran/hash tidak cocok: error
/// selalu menyebut nama berkasnya supaya log bisa ditindaklanjuti.
pub fn verify_manifest_files(
    entries: &[ManifestFile],
    downloaded: &[(String, Vec<u8>)],
) -> Result<(), String> {
    for entry in entries {
        if !safe_manifest_path(&entry.path) {
            return Err(format!("OTA_PATH_TIDAK_AMAN {}", entry.path));
        }
        let bytes = downloaded
            .iter()
            .find(|(path, _)| path == &entry.path)
            .map(|(_, bytes)| bytes)
            .ok_or_else(|| format!("OTA_BERKAS_HILANG {}", entry.path))?;
        verify_file(entry, bytes)?;
    }
    Ok(())
}

/// Path manifest tidak boleh keluar dari folder rilis.
pub fn safe_manifest_path(path: &str) -> bool {
    !path.is_empty()
        && !path.starts_with('/')
        && !path.contains("..")
        && !path.contains('\\')
        && path.chars().all(|c| c.is_ascii_alphanumeric() || "/._-".contains(c))
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn downgrade_rejected_and_hash_verified() {
        let remote = ReleaseInfo { pack_version: 26, apk_version_code: 37,
            apk_version_name: "0.7.24".into() };
        assert!(is_upgrade(23, 34, &remote));
        assert!(!is_upgrade(27, 38, &remote));
        let data = b"finalslr";
        let entry = ManifestFile { path: "apk/latest.apk".into(),
            size: data.len() as u64, sha256: sha256_hex(data) };
        assert!(verify_file(&entry, data).is_ok());
        assert!(verify_file(&entry, b"lainnya!").is_err());
        assert!(!safe_manifest_path("../secret"));
        assert!(validate_base_url(OTA_BASE_URL).is_ok());
    }

    #[test]
    fn downgrade_in_either_dimension_rejected() {
        // Pack naik tapi APK turun: tetap downgrade, ditolak.
        let remote = ReleaseInfo { pack_version: 27, apk_version_code: 36,
            apk_version_name: "0.7.23".into() };
        assert!(!is_upgrade(26, 37, &remote));
        let err = check_upgrade(26, 37, &remote).unwrap_err();
        assert!(err.contains("OTA_DOWNGRADE_DITOLAK") && err.contains("0.7.23"), "{err}");
        // APK naik tapi pack turun: ditolak juga.
        let remote = ReleaseInfo { pack_version: 25, apk_version_code: 38,
            apk_version_name: "0.7.25".into() };
        assert!(!is_upgrade(26, 37, &remote));
        // Sama persis: bukan upgrade, bukan error.
        let remote = ReleaseInfo { pack_version: 26, apk_version_code: 37,
            apk_version_name: "0.7.24".into() };
        assert_eq!(check_upgrade(26, 37, &remote), Ok(UpgradeDecision::UpToDate));
        assert!(!is_upgrade(26, 37, &remote));
    }

    #[test]
    fn manifest_missing_file_error_names_the_file() {
        let data = b"isi-template";
        let entries = vec![
            ManifestFile { path: "templates/btn_ok.gray".into(),
                size: data.len() as u64, sha256: sha256_hex(data) },
            ManifestFile { path: "apk/latest.apk".into(),
                size: 4, sha256: sha256_hex(b"apk!") },
        ];
        let downloaded = vec![("templates/btn_ok.gray".to_string(), data.to_vec())];
        let err = verify_manifest_files(&entries, &downloaded).unwrap_err();
        assert!(err.contains("OTA_BERKAS_HILANG") && err.contains("apk/latest.apk"), "{err}");
        // Lengkap dan cocok: lulus. Hash rusak: error menyebut berkas.
        let mut downloaded = downloaded;
        downloaded.push(("apk/latest.apk".to_string(), b"apk!".to_vec()));
        assert!(verify_manifest_files(&entries, &downloaded).is_ok());
        downloaded[1].1 = b"rusak".to_vec();
        let err = verify_manifest_files(&entries, &downloaded).unwrap_err();
        assert!(err.contains("apk/latest.apk"), "{err}");
    }
}
