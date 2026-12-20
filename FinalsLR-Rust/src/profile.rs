//! Folder profil: file .xml bernama apa pun terbaca sebagai akun
//! (permintaan James 2026-12-15). Isi file tidak pernah dibaca di sini;
//! core hanya memutuskan nama akun dari nama file/folder. Saat swap,
//! shell memasang berkas dengan nama yang dibutuhkan game.

/// Nama file yang dibutuhkan game di folder tujuannya.
pub const GAME_PROFILE_FILENAME: &str = "_LINE_COCOS_PREF_KEY.xml";

#[derive(Clone, Debug, PartialEq, Eq)]
pub struct ProfileEntry {
    pub account_name: String,
    pub source_filename: String,
    /// Indeks entri asal, supaya shell bisa memasangkan akun dengan
    /// URI berkasnya walau nama berkas sama di folder berbeda.
    pub entry_index: usize,
}

#[derive(Clone, Debug, PartialEq, Eq)]
pub enum ProfileScanError {
    DuplicateAccount(String),
    EmptyAccountName(String),
}

/// Satu berkas kandidat dari pemindaian folder shell: nama folder
/// induk + nama berkas. Isi berkas tidak ikut, tidak pernah dibaca.
#[derive(Clone, Copy, Debug)]
pub struct ProfileCandidate<'a> {
    pub folder_name: &'a str,
    pub filename: &'a str,
}

fn is_profile_xml(filename: &str) -> bool {
    let name = filename.trim();
    name.len() > 4
        && name.to_lowercase().ends_with(".xml")
        && !name[..name.len() - 4].trim().is_empty()
        && !name.contains('/')
        && !name.contains('\\')
}

/// Pindai kandidat folder profil. Hanya ekor .xml yang terbaca.
/// Nama akun = nama berkas tanpa .xml; berkas bernama persis lama
/// memakai nama foldernya. Duplikat nama tidak menimpa diam-diam:
/// diberi sufiks (2), (3), sama seperti aplikasi lama v0.7.25.
pub fn scan_profile_entries(
    candidates: &[ProfileCandidate<'_>],
) -> Vec<ProfileEntry> {
    let mut out: Vec<ProfileEntry> = Vec::new();
    for (index, candidate) in candidates.iter().enumerate() {
        let name = candidate.filename.trim();
        if !is_profile_xml(name) {
            continue;
        }
        let stem = name[..name.len() - 4].trim();
        let base = if stem.eq_ignore_ascii_case("_LINE_COCOS_PREF_KEY") {
            let folder = candidate.folder_name.trim();
            if folder.is_empty() { stem.to_string() } else { folder.to_string() }
        } else {
            stem.to_string()
        };
        let mut account = base.clone();
        let mut suffix = 2;
        while out.iter().any(|e| e.account_name.eq_ignore_ascii_case(&account)) {
            account = format!("{base} ({suffix})");
            suffix += 1;
        }
        out.push(ProfileEntry {
            account_name: account,
            source_filename: name.to_string(),
            entry_index: index,
        });
    }
    out
}

/// Pindai daftar nama file di satu folder profil.
pub fn scan_profile_filenames(
    filenames: &[&str],
    folder_name: Option<&str>,
) -> Result<Vec<ProfileEntry>, ProfileScanError> {
    let folder = folder_name.unwrap_or("");
    let candidates: Vec<ProfileCandidate<'_>> = filenames
        .iter()
        .map(|filename| ProfileCandidate { folder_name: folder, filename })
        .collect();
    Ok(scan_profile_entries(&candidates))
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn any_xml_name_is_an_account() {
        let got = scan_profile_filenames(
            &["Cony-3.xml", "izuku-1.XML", "catatan.txt", "foto.png"],
            None,
        )
        .unwrap();
        assert_eq!(got.len(), 2);
        assert_eq!(got[0].account_name, "Cony-3");
        assert_eq!(got[1].account_name, "izuku-1");
    }

    #[test]
    fn legacy_name_uses_folder_and_duplicates_get_suffix() {
        let got = scan_profile_filenames(&["_LINE_COCOS_PREF_KEY.xml"], Some("James-1")).unwrap();
        assert_eq!(got[0].account_name, "James-1");
        let dup = scan_profile_entries(&[
            ProfileCandidate { folder_name: "A", filename: "cony.xml" },
            ProfileCandidate { folder_name: "B", filename: "Cony.xml" },
            ProfileCandidate { folder_name: "B", filename: ".xml" },
            ProfileCandidate { folder_name: "B", filename: "catatan.txt" },
        ]);
        assert_eq!(dup.len(), 2);
        assert_eq!(dup[0].account_name, "cony");
        assert_eq!(dup[1].account_name, "Cony (2)");
        assert_eq!(dup[1].entry_index, 1);
    }
}
