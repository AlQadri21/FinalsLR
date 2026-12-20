//! Verdict manual untuk akun needs-review.
//!
//! Akun yang belum terbaca mesin tidak pernah divonis sendiri:
//! James yang memutuskan lewat verdict manual ini. Aturan kerasnya
//! satu: akun target manual tidak pernah ter-reset. Hanya verdict
//! [`ManualVerdict::BukanTarget`] yang boleh lanjut ke reset attempt
//! berikutnya; Pending, TargetKetemu, dan SimpanDicek semuanya
//! menahan reset.
//!
//! Shell menyimpan satu entri per baris TSV (format persis di
//! [`ReviewEntry::to_tsv_line`]) supaya daftar review selamat dari
//! restart dan gampang dibaca manusia.

/// Keputusan manual James atas satu akun needs-review.
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum ManualVerdict {
    /// Belum dicek James. Reset dilarang.
    Pending,
    /// Target ketemu. Akun disimpan, reset dilarang selamanya.
    TargetKetemu,
    /// Terbukti bukan target. Satu-satunya verdict yang boleh
    /// lanjut ke reset attempt berikutnya.
    BukanTarget,
    /// Simpan dulu, dicek lagi nanti. Reset dilarang.
    SimpanDicek,
}

impl ManualVerdict {
    /// Label Indonesia untuk UI/log.
    pub fn label_id(self) -> &'static str {
        match self {
            ManualVerdict::Pending => "Menunggu dicek",
            ManualVerdict::TargetKetemu => "Target ketemu",
            ManualVerdict::BukanTarget => "Bukan target",
            ManualVerdict::SimpanDicek => "Simpan, dicek lagi",
        }
    }

    /// Status kolom Status inventory CSV. Pending dan SimpanDicek
    /// sama-sama belum vonis akhir, jadi tetap "Needs Review".
    pub fn inventory_status(self) -> &'static str {
        match self {
            ManualVerdict::TargetKetemu => "Target",
            ManualVerdict::BukanTarget => "Bukan Target",
            ManualVerdict::Pending | ManualVerdict::SimpanDicek => "Needs Review",
        }
    }

    /// Kode stabil untuk TSV/log. Jangan diubah: file lama harus
    /// tetap terbaca.
    pub fn code(self) -> &'static str {
        match self {
            ManualVerdict::Pending => "PENDING",
            ManualVerdict::TargetKetemu => "TARGET",
            ManualVerdict::BukanTarget => "BUKAN_TARGET",
            ManualVerdict::SimpanDicek => "SIMPAN_DICEK",
        }
    }

    pub fn from_code(code: &str) -> Option<Self> {
        match code {
            "PENDING" => Some(ManualVerdict::Pending),
            "TARGET" => Some(ManualVerdict::TargetKetemu),
            "BUKAN_TARGET" => Some(ManualVerdict::BukanTarget),
            "SIMPAN_DICEK" => Some(ManualVerdict::SimpanDicek),
            _ => None,
        }
    }

    /// True hanya untuk BukanTarget. Target manual tidak pernah
    /// ter-reset, dan yang belum diputuskan tidak boleh hilang.
    pub fn boleh_reset(self) -> bool {
        matches!(self, ManualVerdict::BukanTarget)
    }
}

/// Hasil gerbang reset untuk satu verdict manual.
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum ResetDecision {
    /// BukanTarget: boleh lanjut reset attempt berikutnya.
    BolehResetAttemptBerikutnya,
    /// Reset dilarang, dengan alasan yang bisa ditampilkan ke James.
    ResetDilarang { alasan: &'static str },
}

impl ResetDecision {
    pub fn is_allowed(self) -> bool {
        matches!(self, ResetDecision::BolehResetAttemptBerikutnya)
    }

    pub fn label_id(self) -> &'static str {
        match self {
            ResetDecision::BolehResetAttemptBerikutnya => {
                "Bukan target, boleh reset attempt berikutnya"
            }
            ResetDecision::ResetDilarang { alasan } => alasan,
        }
    }
}

/// Gerbang reset akun needs-review. Ini satu-satunya jalan reset
/// sesudah verdict manual: selain BukanTarget, selalu dilarang.
pub fn guard_reset(verdict: ManualVerdict) -> ResetDecision {
    match verdict {
        ManualVerdict::BukanTarget => ResetDecision::BolehResetAttemptBerikutnya,
        ManualVerdict::TargetKetemu => ResetDecision::ResetDilarang {
            alasan: "Target ketemu, akun disimpan dan tidak pernah di-reset",
        },
        ManualVerdict::Pending => ResetDecision::ResetDilarang {
            alasan: "Masih menunggu dicek, reset dilarang",
        },
        ManualVerdict::SimpanDicek => ResetDecision::ResetDilarang {
            alasan: "Disimpan untuk dicek lagi, reset dilarang",
        },
    }
}

/// Satu akun needs-review yang menunggu/sudah dapat verdict manual.
#[derive(Clone, Debug, PartialEq, Eq)]
pub struct ReviewEntry {
    /// ID unik entri dari shell (mis. attempt + timestamp).
    pub id: String,
    /// Waktu entri dibuat, epoch milidetik.
    pub timestamp_ms: u64,
    /// Label akun yang dikenali James.
    pub account_label: String,
    /// Nama file screenshot bukti (bukan path penuh).
    pub screenshot_name: String,
    /// Folder backup akun ini, mis. di bawah /sdcard/BackupLR.
    pub backup_folder: String,
    pub verdict: ManualVerdict,
}

impl ReviewEntry {
    /// Entri baru selalu Pending: mesin tidak memvonis sendiri.
    pub fn new_pending(
        id: String,
        timestamp_ms: u64,
        account_label: String,
        screenshot_name: String,
        backup_folder: String,
    ) -> Self {
        Self {
            id,
            timestamp_ms,
            account_label,
            screenshot_name,
            backup_folder,
            verdict: ManualVerdict::Pending,
        }
    }

    pub fn guard_reset(&self) -> ResetDecision {
        guard_reset(self.verdict)
    }

    /// Satu baris TSV tanpa newline di akhir, urutan kolom persis:
    /// `id<TAB>timestamp_ms<TAB>label_akun<TAB>nama_screenshot<TAB>folder_backup<TAB>verdict`
    /// dengan verdict berkode [`ManualVerdict::code`].
    ///
    /// Di dalam kolom teks, `\` ditulis `\\`, tab `\t`, newline
    /// `\n`, carriage return `\r`, jadi satu entri selalu tepat
    /// satu baris fisik dan enam kolom.
    pub fn to_tsv_line(&self) -> String {
        [
            escape_tsv(&self.id),
            self.timestamp_ms.to_string(),
            escape_tsv(&self.account_label),
            escape_tsv(&self.screenshot_name),
            escape_tsv(&self.backup_folder),
            self.verdict.code().to_string(),
        ]
        .join("\t")
    }

    /// Kebalikan [`ReviewEntry::to_tsv_line`]. Satu newline/CRLF di
    /// akhir baris ditoleransi (hasil baca file per baris). Selain
    /// itu ketat: kolom harus tepat enam, timestamp harus angka,
    /// verdict harus kode dikenal, escape tidak dikenal ditolak —
    /// baris rusak menghasilkan None, bukan entri karangan.
    pub fn from_tsv_line(line: &str) -> Option<Self> {
        let line = line
            .strip_suffix("\r\n")
            .or_else(|| line.strip_suffix('\n'))
            .unwrap_or(line);
        let fields: Vec<&str> = line.split('\t').collect();
        if fields.len() != 6 {
            return None;
        }
        Some(Self {
            id: unescape_tsv(fields[0])?,
            timestamp_ms: fields[1].parse().ok()?,
            account_label: unescape_tsv(fields[2])?,
            screenshot_name: unescape_tsv(fields[3])?,
            backup_folder: unescape_tsv(fields[4])?,
            verdict: ManualVerdict::from_code(fields[5])?,
        })
    }
}

fn escape_tsv(text: &str) -> String {
    let mut out = String::with_capacity(text.len());
    for c in text.chars() {
        match c {
            '\\' => out.push_str("\\\\"),
            '\t' => out.push_str("\\t"),
            '\n' => out.push_str("\\n"),
            '\r' => out.push_str("\\r"),
            _ => out.push(c),
        }
    }
    out
}

fn unescape_tsv(text: &str) -> Option<String> {
    let mut out = String::with_capacity(text.len());
    let mut chars = text.chars();
    while let Some(c) = chars.next() {
        if c != '\\' {
            out.push(c);
            continue;
        }
        match chars.next()? {
            '\\' => out.push('\\'),
            't' => out.push('\t'),
            'n' => out.push('\n'),
            'r' => out.push('\r'),
            _ => return None,
        }
    }
    Some(out)
}

#[cfg(test)]
mod tests {
    use super::*;

    const ALL: [ManualVerdict; 4] = [
        ManualVerdict::Pending,
        ManualVerdict::TargetKetemu,
        ManualVerdict::BukanTarget,
        ManualVerdict::SimpanDicek,
    ];

    #[test]
    fn label_dan_status_inventory_semua_verdict() {
        assert_eq!(ManualVerdict::Pending.label_id(), "Menunggu dicek");
        assert_eq!(ManualVerdict::TargetKetemu.label_id(), "Target ketemu");
        assert_eq!(ManualVerdict::BukanTarget.label_id(), "Bukan target");
        assert_eq!(ManualVerdict::SimpanDicek.label_id(), "Simpan, dicek lagi");

        assert_eq!(ManualVerdict::TargetKetemu.inventory_status(), "Target");
        assert_eq!(ManualVerdict::BukanTarget.inventory_status(), "Bukan Target");
        assert_eq!(ManualVerdict::Pending.inventory_status(), "Needs Review");
        assert_eq!(ManualVerdict::SimpanDicek.inventory_status(), "Needs Review");

        for verdict in ALL {
            assert_eq!(ManualVerdict::from_code(verdict.code()), Some(verdict));
        }
        assert_eq!(ManualVerdict::from_code("ZONK"), None);
        assert_eq!(ManualVerdict::from_code(""), None);
    }

    #[test]
    fn guard_hanya_bukan_target_boleh_reset() {
        // Target manual tidak pernah ter-reset; yang belum diputuskan
        // juga ditahan. Hanya BukanTarget yang lanjut.
        for verdict in ALL {
            let decision = guard_reset(verdict);
            assert_eq!(
                decision.is_allowed(),
                verdict == ManualVerdict::BukanTarget,
                "{verdict:?}"
            );
            assert_eq!(verdict.boleh_reset(), decision.is_allowed());
            assert!(!decision.label_id().is_empty());
        }
        assert_eq!(
            guard_reset(ManualVerdict::BukanTarget),
            ResetDecision::BolehResetAttemptBerikutnya
        );
    }

    #[test]
    fn tsv_format_persis_dan_roundtrip() {
        let entry = ReviewEntry {
            id: "attempt-7".into(),
            timestamp_ms: 1_765_000_000_000,
            account_label: "Akun reroll 7".into(),
            screenshot_name: "review-7.png".into(),
            backup_folder: "/sdcard/BackupLR/needs-review/attempt-7".into(),
            verdict: ManualVerdict::Pending,
        };
        let line = entry.to_tsv_line();
        assert_eq!(
            line,
            "attempt-7\t1765000000000\tAkun reroll 7\treview-7.png\t\
             /sdcard/BackupLR/needs-review/attempt-7\tPENDING"
        );
        assert_eq!(ReviewEntry::from_tsv_line(&line), Some(entry.clone()));
        // Newline/CRLF dari baca file per baris ditoleransi.
        assert_eq!(ReviewEntry::from_tsv_line(&format!("{line}\n")), Some(entry.clone()));
        assert_eq!(ReviewEntry::from_tsv_line(&format!("{line}\r\n")), Some(entry));
    }

    #[test]
    fn tsv_escape_tab_newline_backslash_aman() {
        let entry = ReviewEntry {
            id: "id\tjahat\n".into(),
            timestamp_ms: 42,
            account_label: "label\\dengan\ttab\ndan baris\r".into(),
            screenshot_name: "a\\tb.png".into(),
            backup_folder: "/sdcard/BackupLR/x\ty".into(),
            verdict: ManualVerdict::SimpanDicek,
        };
        let line = entry.to_tsv_line();
        // Tetap satu baris fisik, tepat enam kolom.
        assert!(!line.contains('\n') && !line.contains('\r'));
        assert_eq!(line.matches('\t').count(), 5);
        assert!(line.ends_with("\tSIMPAN_DICEK"));
        assert_eq!(ReviewEntry::from_tsv_line(&line), Some(entry));
    }

    #[test]
    fn tsv_rusak_ditolak_bukan_dikarang() {
        // Kolom kurang/lebih, timestamp bukan angka, verdict asing,
        // escape tidak dikenal, backslash menggantung.
        assert_eq!(ReviewEntry::from_tsv_line("a\t1\tb\tc\td"), None);
        assert_eq!(ReviewEntry::from_tsv_line("a\t1\tb\tc\td\tPENDING\textra"), None);
        assert_eq!(ReviewEntry::from_tsv_line("a\tbukan-angka\tb\tc\td\tPENDING"), None);
        assert_eq!(ReviewEntry::from_tsv_line("a\t-1\tb\tc\td\tPENDING"), None);
        assert_eq!(ReviewEntry::from_tsv_line("a\t1\tb\tc\td\tZONK"), None);
        assert_eq!(ReviewEntry::from_tsv_line("a\\x\t1\tb\tc\td\tPENDING"), None);
        assert_eq!(ReviewEntry::from_tsv_line("a\\\t1\tb\tc\td\tPENDING"), None);
        assert_eq!(ReviewEntry::from_tsv_line(""), None);
    }

    #[test]
    fn entri_baru_pending_dan_guard_menahan_reset() {
        let mut entry = ReviewEntry::new_pending(
            "attempt-1".into(),
            1_000,
            "Akun 1".into(),
            "review-1.png".into(),
            "/sdcard/BackupLR/needs-review/attempt-1".into(),
        );
        assert_eq!(entry.verdict, ManualVerdict::Pending);
        assert!(!entry.guard_reset().is_allowed());
        entry.verdict = ManualVerdict::TargetKetemu;
        assert!(!entry.guard_reset().is_allowed());
        entry.verdict = ManualVerdict::BukanTarget;
        assert!(entry.guard_reset().is_allowed());
    }
}
