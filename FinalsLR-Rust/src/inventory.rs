//! Record inventaris akun hasil NEW/REROLL + ekspor CSV.
//!
//! Kolom persis spreadsheet "Data Akun LINE Rangers" James:
//! `Tanggal Dibuat,Game ID,Level,Ruby,Tiket,Status,PVP,Database Account,Rangers,Gambar`.
//! Kolom yang belum terbaca dari layar dibiarkan kosong — core tidak
//! mengarang angka. Password tidak pernah masuk record ini.

use crate::reroll_engine::{AttemptResult, AttemptVerdict};
use crate::stats::AccountStats;

pub const CSV_HEADER: &str =
    "Tanggal Dibuat,Game ID,Level,Ruby,Tiket,Status,PVP,Database Account,Rangers,Gambar";

/// Peringkat PVP kolom F inventaris James: Bronze 1, lalu
/// Silver/Gold/Diamond/Master 3-1.
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum PvpRank {
    Bronze1,
    Silver(u8),
    Gold(u8),
    Diamond(u8),
    Master(u8),
}

impl PvpRank {
    pub fn label(self) -> String {
        match self {
            PvpRank::Bronze1 => "Bronze 1".into(),
            PvpRank::Silver(n) => format!("Silver {}", n.clamp(1, 3)),
            PvpRank::Gold(n) => format!("Gold {}", n.clamp(1, 3)),
            PvpRank::Diamond(n) => format!("Diamond {}", n.clamp(1, 3)),
            PvpRank::Master(n) => format!("Master {}", n.clamp(1, 3)),
        }
    }

    pub fn parse(label: &str) -> Option<Self> {
        let mut parts = label.trim().split_whitespace();
        let tier = parts.next()?;
        let n: u8 = parts.next()?.parse().ok()?;
        if parts.next().is_some() {
            return None;
        }
        match (tier.to_ascii_lowercase().as_str(), n) {
            ("bronze", 1) => Some(PvpRank::Bronze1),
            ("silver", 1..=3) => Some(PvpRank::Silver(n)),
            ("gold", 1..=3) => Some(PvpRank::Gold(n)),
            ("diamond", 1..=3) => Some(PvpRank::Diamond(n)),
            ("master", 1..=3) => Some(PvpRank::Master(n)),
            _ => None,
        }
    }
}

/// Satu baris inventaris. Semua kolom opsional kecuali daftar Ranger
/// (kosong = belum terbaca).
#[derive(Clone, Debug, Default, PartialEq)]
pub struct InventoryRecord {
    /// Tanggal dibuat, format bebas dari shell (disarankan YYYY-MM-DD).
    pub created_date: Option<String>,
    pub game_id: Option<String>,
    pub level: Option<u32>,
    pub ruby: Option<u32>,
    pub ticket: Option<u32>,
    pub status: Option<String>,
    pub pvp: Option<PvpRank>,
    pub database_account: Option<String>,
    /// Nama Ranger terbaca; diekspor satu sel dipisah koma.
    pub rangers: Vec<String>,
    /// URL/nama gambar komposit bila shell sudah membuatnya.
    pub image: Option<String>,
}

impl InventoryRecord {
    /// Record akun NEW selesai; kolom layar yang belum dibaca kosong.
    pub fn from_new_account(
        created_date: Option<String>,
        game_id: Option<String>,
        status: Option<String>,
    ) -> Self {
        Self::from_new_account_stats(created_date, game_id, status, AccountStats::default())
    }

    /// Record NEW dengan level/ruby/tiket terbaca (kosong bila belum).
    pub fn from_new_account_stats(
        created_date: Option<String>,
        game_id: Option<String>,
        status: Option<String>,
        stats: AccountStats,
    ) -> Self {
        Self {
            created_date, game_id, status,
            level: stats.level, ruby: stats.ruby, ticket: stats.ticket,
            ..Default::default()
        }
    }

    /// Record dari hasil attempt REROLL. Status mengikuti verdict,
    /// Rangers = target terbaca atau nama-nama yang terlihat OCR,
    /// Database Account/Gambar tetap kosong sampai shell mengisinya
    /// (folder backup bukan nama akun database).
    pub fn from_reroll_attempt(
        result: &AttemptResult,
        created_date: Option<String>,
        game_id: Option<String>,
    ) -> Self {
        let status = match result.verdict {
            AttemptVerdict::Target => "Target",
            AttemptVerdict::Zonk => "Zonk",
            AttemptVerdict::NeedsReview => "Needs Review",
            AttemptVerdict::Aborted => "Abort",
            AttemptVerdict::Timeout => "Timeout",
            AttemptVerdict::Stopped => "Dihentikan",
        };
        let rangers = match &result.ranger_name {
            Some(name) => vec![name.clone()],
            None => result.seen_names.clone(),
        };
        Self {
            created_date,
            game_id,
            level: result.stats.level,
            ruby: result.stats.ruby,
            ticket: result.stats.ticket,
            status: Some(status.into()),
            rangers,
            ..Default::default()
        }
    }

    fn cells(&self) -> [String; 10] {
        [
            self.created_date.clone().unwrap_or_default(),
            self.game_id.clone().unwrap_or_default(),
            self.level.map(|v| v.to_string()).unwrap_or_default(),
            self.ruby.map(|v| v.to_string()).unwrap_or_default(),
            self.ticket.map(|v| v.to_string()).unwrap_or_default(),
            self.status.clone().unwrap_or_default(),
            self.pvp.map(|p| p.label()).unwrap_or_default(),
            self.database_account.clone().unwrap_or_default(),
            self.rangers.join(", "),
            self.image.clone().unwrap_or_default(),
        ]
    }

    pub fn to_csv_row(&self) -> String {
        self.cells().iter().map(|c| escape_csv_cell(c)).collect::<Vec<_>>().join(",")
    }
}

/// Urutan inventaris James: Ruby terbanyak di atas; yang belum
/// terbaca (kosong) di bawah, urutan asal dipertahankan di antara
/// yang sama (sort stabil).
pub fn sort_by_ruby_desc(records: &mut [InventoryRecord]) {
    records.sort_by(|a, b| match (a.ruby, b.ruby) {
        (Some(x), Some(y)) => y.cmp(&x),
        (Some(_), None) => std::cmp::Ordering::Less,
        (None, Some(_)) => std::cmp::Ordering::Greater,
        (None, None) => std::cmp::Ordering::Equal,
    });
}

/// Ekspor CSV lengkap dengan header persis, baris dipisah `\n`,
/// diakhiri newline. Sel berisi koma/kutip/newline dikutip dan
/// kutip di dalamnya digandakan (RFC 4180).
pub fn export_csv(records: &[InventoryRecord]) -> String {
    let mut out = String::from(CSV_HEADER);
    out.push('\n');
    for record in records {
        out.push_str(&record.to_csv_row());
        out.push('\n');
    }
    out
}

fn escape_csv_cell(cell: &str) -> String {
    if cell.contains([',', '"', '\n', '\r']) {
        format!("\"{}\"", cell.replace('"', "\"\""))
    } else {
        cell.to_string()
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn header_exact_and_unread_columns_empty() {
        let record = InventoryRecord::from_new_account(
            Some("2026-12-15".into()),
            Some("AkunUji".into()),
            Some("Baru".into()),
        );
        let csv = export_csv(&[record]);
        assert_eq!(
            csv,
            "Tanggal Dibuat,Game ID,Level,Ruby,Tiket,Status,PVP,Database Account,Rangers,Gambar\n\
             2026-12-15,AkunUji,,,,Baru,,,,\n"
        );
    }

    #[test]
    fn csv_escaping_comma_quote_newline_and_rangers_cell() {
        let record = InventoryRecord {
            created_date: Some("2026-12-15".into()),
            game_id: Some("A,\"B\"\nC".into()),
            level: Some(80),
            ruby: Some(4000),
            ticket: Some(400),
            status: Some("Target".into()),
            pvp: Some(PvpRank::Master(1)),
            database_account: Some("db,1".into()),
            rangers: vec!["Izuku".into(), "Katsuki".into()],
            image: None,
        };
        let row = record.to_csv_row();
        assert_eq!(
            row,
            "2026-12-15,\"A,\"\"B\"\"\nC\",80,4000,400,Target,Master 1,\"db,1\",\"Izuku, Katsuki\","
        );
        // Sel tanpa karakter khusus tidak dikutip.
        assert_eq!(escape_csv_cell("polos"), "polos");
    }

    #[test]
    fn pvp_labels_parse_and_reject_invalid() {
        assert_eq!(PvpRank::parse("Bronze 1"), Some(PvpRank::Bronze1));
        assert_eq!(PvpRank::parse("diamond 2"), Some(PvpRank::Diamond(2)));
        assert_eq!(PvpRank::Diamond(2).label(), "Diamond 2");
        assert_eq!(PvpRank::parse("Bronze 2"), None);
        assert_eq!(PvpRank::parse("Master 4"), None);
        assert_eq!(PvpRank::parse("Master"), None);
    }

    #[test]
    fn sort_ruby_desc_unknown_last() {
        let mut records = vec![
            InventoryRecord { game_id: Some("a".into()), ruby: Some(100), ..Default::default() },
            InventoryRecord { game_id: Some("b".into()), ruby: None, ..Default::default() },
            InventoryRecord { game_id: Some("c".into()), ruby: Some(1400), ..Default::default() },
        ];
        sort_by_ruby_desc(&mut records);
        let ids: Vec<_> = records.iter().map(|r| r.game_id.as_deref()).collect();
        assert_eq!(ids, vec![Some("c"), Some("a"), Some("b")]);
    }

    #[test]
    fn from_reroll_attempt_maps_verdict_and_rangers() {
        let result = AttemptResult {
            attempt: 3,
            started_ms: 0,
            finished_ms: 60_000,
            duration_ms: 60_000,
            verdict: AttemptVerdict::Target,
            ranger_name: Some("izuku".into()),
            seen_names: vec!["Brown".into()],
            backup_folder: Some("/sdcard/BackupLR/x".into()),
            reason: None,
            stats: AccountStats { level: Some(3), ruby: Some(100), ticket: Some(20), stamp: Some(7) },
        };
        let record = InventoryRecord::from_reroll_attempt(
            &result,
            Some("2026-12-15".into()),
            None,
        );
        assert_eq!(record.status.as_deref(), Some("Target"));
        assert_eq!(record.rangers, vec!["izuku".to_string()]);
        assert_eq!(record.database_account, None);
        assert_eq!(record.ruby, Some(100));
        assert_eq!(record.level, Some(3));
        assert_eq!(record.ticket, Some(20));
    }
}
