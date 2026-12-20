//! Log rapi yang James mengerti alurnya: satu baris per kejadian,
//! `Waktu FITUR | Tahap | Aksi | Hasil | Bukti`, evt ringkas menempel
//! di belakang supaya tetap bisa di-grep. Rahasia disensor.

#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum Level {
    Info,
    Warn,
    Error,
}

pub fn readable_line(
    time: &str,
    feature: &str,
    stage: &str,
    action: &str,
    result: &str,
    evidence: &str,
) -> String {
    let mut line = format!("{time} {feature} | {stage} | {action} | {result}");
    if !evidence.is_empty() {
        line.push_str(" | ");
        line.push_str(evidence);
    }
    redact(&line)
}

pub fn summary_line(feature: &str, done: &[&str], failed: Option<(&str, &str)>) -> String {
    match failed {
        None => format!("Ringkasan {feature} | Selesai: semua tahap"),
        Some((stage, code)) => format!(
            "Ringkasan {feature} | Selesai: {} | Gagal: {stage} ({code})",
            if done.is_empty() { "-".to_string() } else { done.join(", ") }
        ),
    }
}

/// Sensor nilai yang terlihat seperti rahasia sebelum masuk log/ekspor.
pub fn redact(text: &str) -> String {
    let mut out = String::with_capacity(text.len());
    for token in text.split_inclusive(|c: char| c.is_whitespace()) {
        let lower = token.to_lowercase();
        let secret_key = ["token=", "password=", "bearer ", "pref_key", ".xml"]
            .iter()
            .any(|k| lower.contains(k));
        if secret_key {
            // Pertahankan labelnya, sembunyikan nilainya.
            if let Some(eq) = token.find('=') {
                out.push_str(&token[..=eq]);
                out.push_str("<rahasia> ");
            } else {
                out.push_str("<rahasia> ");
            }
        } else {
            out.push_str(token);
        }
    }
    out.trim_end().to_string()
}

/// Tampilan ringkas log untuk shell: baris bahasa manusia terakhir
/// saja, bukti `evt=` disembunyikan, dengan hitungan total dan gagal.
/// Log penuh tidak dibuang; shell membuka penuh lewat tombol terpisah.
/// Tes HP 2026-12-15: tumpukan 300 baris monospace susah dibaca James.
pub fn display_summary(log_text: &str, max_lines: usize) -> String {
    let lines: Vec<&str> = log_text.lines().filter(|l| !l.trim().is_empty()).collect();
    if lines.is_empty() {
        return "Belum ada catatan.".into();
    }
    let failed = lines.iter().filter(|l| l.contains("| GAGAL")).count();
    let mut out = format!(
        "{} catatan, {} gagal. Menampilkan {} terakhir:",
        lines.len(),
        failed,
        max_lines.min(lines.len())
    );
    for line in lines.iter().skip(lines.len().saturating_sub(max_lines)) {
        // Buang segmen bukti evt= di ekor; sisanya bahasa manusia.
        let human = match line.find(" | evt=") {
            Some(index) => &line[..index],
            None => line,
        };
        out.push('\n');
        out.push_str(human);
    }
    out
}

/// Heartbeat idle diringkas satu baris, tidak membanjiri log.
pub fn collapsed_idle(feature: &str, stage: &str, first: &str, last: &str, polls: u32) -> String {
    format!("{first}–{last} {feature} | {stage} | Menunggu | idle {polls}x")
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn readable_and_redacted() {
        let line = readable_line("06:15:05", "NEW", "Login", "Tekan Guest Login",
            "OK", "login_guest 0.82");
        assert_eq!(line, "06:15:05 NEW | Login | Tekan Guest Login | OK | login_guest 0.82");
        assert!(!redact("token=abc123 profil=akun.xml").contains("abc123"));
        assert_eq!(summary_line("NEW", &["login", "popup"],
            Some(("gift-box", "GIFTBOX_OPEN_TIMEOUT"))),
            "Ringkasan NEW | Selesai: login, popup | Gagal: gift-box (GIFTBOX_OPEN_TIMEOUT)");
    }

    #[test]
    fn display_summary_limits_and_hides_evt() {
        let log = (0..20)
            .map(|i| format!("07:{i:02}:00 NEW | Tahap{i} | Aksi | {} | evt=x{i}",
                if i == 19 { "GAGAL" } else { "OK" }))
            .collect::<Vec<_>>()
            .join("\n");
        let summary = display_summary(&log, 8);
        assert!(summary.starts_with("20 catatan, 1 gagal. Menampilkan 8 terakhir:"));
        assert!(!summary.contains("evt="), "bukti disembunyikan: {summary}");
        assert!(!summary.contains("Tahap0"), "baris lama tidak tampil");
        assert!(summary.contains("Tahap19 | Aksi | GAGAL"));
        assert_eq!(summary.lines().count(), 9);
        assert_eq!(display_summary("", 8), "Belum ada catatan.");
    }
}
