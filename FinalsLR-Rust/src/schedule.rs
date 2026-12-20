//! Jadwal NEW harian: keputusan murni dari waktu + config.
//!
//! Shell Android hanya menyimpan config + `last_fired_ms`, memasang
//! alarm untuk `next_run_ms`, dan sesudah reboot memanggil
//! [`ScheduleConfig::evaluate`] lagi. Tidak ada state di modul ini,
//! jadi reboot tidak menghilangkan jadwal selama shell menyimpan dua
//! nilai itu. Jadwal selalu memaksa NEW (patokan v0.7.24+): mode
//! terakhir yang dipakai James tidak pernah mengubah fitur terjadwal,
//! dan REROLL tidak punya jadwal otomatis.
//!
//! Zona waktu: core tidak membawa database zona waktu. Shell
//! menyelesaikan nama zona (mis. `Asia/Makassar`) menjadi offset UTC
//! yang berlaku lalu menyimpannya di `utc_offset_minutes`. Untuk
//! Indonesia offset tetap sepanjang tahun; zona ber-DST harus
//! dihitung ulang shell tiap kali config disimpan/dievaluasi.

use crate::gate::Feature;

const DAY_MS: i64 = 86_400_000;
const MINUTE_MS: i64 = 60_000;

/// Config jadwal NEW harian.
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub struct ScheduleConfig {
    pub hour: u8,
    pub minute: u8,
    /// Offset zona lokal dari UTC dalam menit (WITA = 480).
    pub utc_offset_minutes: i32,
    pub enabled: bool,
}

impl Default for ScheduleConfig {
    fn default() -> Self {
        Self { hour: 7, minute: 0, utc_offset_minutes: 480, enabled: false }
    }
}

/// Keputusan jadwal pada satu momen. `Run` selalu berisi
/// [`Feature::New`]; tidak ada jalur yang menghasilkan REROLL.
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum ScheduleDecision {
    /// Jadwal mati.
    Disabled,
    /// Config tidak valid; shell menampilkan alasannya, tidak memasang alarm.
    Invalid(&'static str),
    /// Belum waktunya / sudah jalan untuk jadwal terakhir.
    Wait { next_run_ms: i64 },
    /// Waktunya jalan sekarang (termasuk catch-up sesudah reboot:
    /// jadwal terakhir terlewat dan belum pernah dijalankan).
    /// Shell wajib mencatat `last_fired_ms = scheduled_for_ms`
    /// sebelum/saat memulai supaya reboot berikutnya tidak mengulang.
    Run { feature: Feature, scheduled_for_ms: i64, next_run_ms: i64 },
    /// Sudah waktunya, tapi bot lain sedang jalan. Shell jangan
    /// mencatat fired; evaluasi lagi sesudah bot selesai, catch-up
    /// hari yang sama tetap berlaku.
    BlockedByRunning { running: Feature, scheduled_for_ms: i64, next_run_ms: i64 },
}

impl ScheduleConfig {
    pub fn validate(&self) -> Result<(), &'static str> {
        if self.hour > 23 {
            return Err("SCHEDULE_HOUR_INVALID");
        }
        if self.minute > 59 {
            return Err("SCHEDULE_MINUTE_INVALID");
        }
        if !(-12 * 60..=14 * 60).contains(&self.utc_offset_minutes) {
            return Err("SCHEDULE_OFFSET_INVALID");
        }
        Ok(())
    }

    /// Fitur yang dijalankan jadwal. Selalu NEW, apa pun mode terakhir.
    pub fn scheduled_feature(&self) -> Feature {
        Feature::New
    }

    fn scheduled_on_local_day_of(&self, now_ms: i64) -> i64 {
        let offset_ms = self.utc_offset_minutes as i64 * MINUTE_MS;
        let local_ms = now_ms + offset_ms;
        let local_day_start = local_ms.div_euclid(DAY_MS) * DAY_MS;
        let local_candidate =
            local_day_start + (self.hour as i64 * 60 + self.minute as i64) * MINUTE_MS;
        local_candidate - offset_ms
    }

    /// Jalan berikutnya yang ketat sesudah `now_ms`.
    /// `None` bila jadwal mati atau config tidak valid.
    pub fn next_run_ms(&self, now_ms: i64) -> Option<i64> {
        if !self.enabled || self.validate().is_err() {
            return None;
        }
        let candidate = self.scheduled_on_local_day_of(now_ms);
        Some(if candidate > now_ms { candidate } else { candidate + DAY_MS })
    }

    /// Jadwal terakhir yang sudah jatuh tempo pada/sbelum `now_ms`.
    pub fn most_recent_scheduled_ms(&self, now_ms: i64) -> Option<i64> {
        if !self.enabled || self.validate().is_err() {
            return None;
        }
        let candidate = self.scheduled_on_local_day_of(now_ms);
        Some(if candidate <= now_ms { candidate } else { candidate - DAY_MS })
    }

    /// Keputusan lengkap untuk alarm/boot/selesai-bot.
    ///
    /// - `last_fired_ms`: `scheduled_for_ms` terakhir yang sudah
    ///   dijalankan, disimpan shell. `None` berarti jadwal baru
    ///   diaktifkan: tidak ada catch-up untuk waktu yang sudah lewat
    ///   sebelum pengaktifan, jalan pertama adalah jadwal berikutnya.
    /// - Terlewat beberapa hari (HP mati) hanya menghasilkan satu
    ///   `Run` catch-up, bukan satu per hari terlewat.
    /// - Jam yang mundur (last_fired di masa depan) tidak memicu run.
    pub fn evaluate(
        &self,
        now_ms: i64,
        last_fired_ms: Option<i64>,
        running: Option<Feature>,
    ) -> ScheduleDecision {
        if let Err(code) = self.validate() {
            return ScheduleDecision::Invalid(code);
        }
        if !self.enabled {
            return ScheduleDecision::Disabled;
        }
        let (Some(next_run_ms), Some(recent)) =
            (self.next_run_ms(now_ms), self.most_recent_scheduled_ms(now_ms))
        else {
            return ScheduleDecision::Invalid("SCHEDULE_CONFIG_INVALID");
        };
        let due = last_fired_ms.map(|fired| fired < recent).unwrap_or(false);
        if !due {
            return ScheduleDecision::Wait { next_run_ms };
        }
        match running {
            Some(running) => ScheduleDecision::BlockedByRunning {
                running,
                scheduled_for_ms: recent,
                next_run_ms,
            },
            None => ScheduleDecision::Run {
                feature: self.scheduled_feature(),
                scheduled_for_ms: recent,
                next_run_ms,
            },
        }
    }

    /// Bentuk simpan sederhana untuk shell (SharedPreferences/file).
    pub fn to_saved_string(&self) -> String {
        format!(
            "v1;enabled={};hour={};minute={};offset={}",
            self.enabled as u8, self.hour, self.minute, self.utc_offset_minutes
        )
    }

    pub fn from_saved_string(saved: &str) -> Result<Self, &'static str> {
        let mut parts = saved.split(';');
        if parts.next() != Some("v1") {
            return Err("SCHEDULE_SAVED_VERSION_UNKNOWN");
        }
        let (mut enabled, mut hour, mut minute, mut offset) = (None, None, None, None);
        for part in parts {
            let (key, value) = part.split_once('=').ok_or("SCHEDULE_SAVED_MALFORMED")?;
            match key {
                "enabled" => {
                    enabled = Some(match value {
                        "0" => false,
                        "1" => true,
                        _ => return Err("SCHEDULE_SAVED_MALFORMED"),
                    })
                }
                "hour" => hour = Some(value.parse().map_err(|_| "SCHEDULE_SAVED_MALFORMED")?),
                "minute" => {
                    minute = Some(value.parse().map_err(|_| "SCHEDULE_SAVED_MALFORMED")?)
                }
                "offset" => {
                    offset = Some(value.parse().map_err(|_| "SCHEDULE_SAVED_MALFORMED")?)
                }
                _ => return Err("SCHEDULE_SAVED_MALFORMED"),
            }
        }
        let config = Self {
            hour: hour.ok_or("SCHEDULE_SAVED_MALFORMED")?,
            minute: minute.ok_or("SCHEDULE_SAVED_MALFORMED")?,
            utc_offset_minutes: offset.ok_or("SCHEDULE_SAVED_MALFORMED")?,
            enabled: enabled.ok_or("SCHEDULE_SAVED_MALFORMED")?,
        };
        config.validate()?;
        Ok(config)
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    // 2026-12-15 00:00:00 UTC dalam epoch ms (dihitung dari
    // 2026-01-01 = 1767225600000 + 348 hari).
    const DAY_2026_12_15_UTC: i64 = 1_767_225_600_000 + 348 * DAY_MS;

    fn wita_0700() -> ScheduleConfig {
        ScheduleConfig { hour: 7, minute: 0, utc_offset_minutes: 480, enabled: true }
    }

    #[test]
    fn next_run_same_day_then_tomorrow_wita() {
        let cfg = wita_0700();
        // 07:00 WITA = 23:00 UTC hari sebelumnya.
        let scheduled = DAY_2026_12_15_UTC - 3_600_000;
        // Jam 06:00 WITA (22:00 UTC kemarin): jalan hari ini.
        assert_eq!(cfg.next_run_ms(scheduled - 3_600_000), Some(scheduled));
        // Tepat jam jadwal: berikutnya besok (ketat sesudah now).
        assert_eq!(cfg.next_run_ms(scheduled), Some(scheduled + DAY_MS));
        // Sesudah jadwal: besok.
        assert_eq!(cfg.next_run_ms(scheduled + 1), Some(scheduled + DAY_MS));
    }

    #[test]
    fn schedule_always_forces_new_even_after_reroll() {
        let cfg = wita_0700();
        let scheduled = DAY_2026_12_15_UTC - 3_600_000;
        // Mode terakhir REROLL tidak masuk keputusan sama sekali;
        // Run selalu NEW.
        let decision = cfg.evaluate(scheduled, Some(scheduled - DAY_MS), None);
        assert_eq!(
            decision,
            ScheduleDecision::Run {
                feature: Feature::New,
                scheduled_for_ms: scheduled,
                next_run_ms: scheduled + DAY_MS,
            }
        );
        assert_eq!(cfg.scheduled_feature(), Feature::New);
    }

    #[test]
    fn reboot_catch_up_once_and_no_repeat() {
        let cfg = wita_0700();
        let scheduled = DAY_2026_12_15_UTC - 3_600_000;
        // HP mati 3 hari, boot 2 jam sesudah jadwal hari ini:
        // satu catch-up untuk jadwal terakhir, bukan tiga.
        let boot = scheduled + 2 * 3_600_000;
        assert!(matches!(
            cfg.evaluate(boot, Some(scheduled - 3 * DAY_MS), None),
            ScheduleDecision::Run { scheduled_for_ms, .. } if scheduled_for_ms == scheduled
        ));
        // Shell mencatat fired -> evaluasi ulang (reboot lagi) menunggu.
        assert_eq!(
            cfg.evaluate(boot, Some(scheduled), None),
            ScheduleDecision::Wait { next_run_ms: scheduled + DAY_MS }
        );
        // Baru diaktifkan sesudah jam jadwal: tidak catch-up.
        assert_eq!(
            cfg.evaluate(boot, None, None),
            ScheduleDecision::Wait { next_run_ms: scheduled + DAY_MS }
        );
    }

    #[test]
    fn blocked_by_running_keeps_catch_up() {
        let cfg = wita_0700();
        let scheduled = DAY_2026_12_15_UTC - 3_600_000;
        let now = scheduled + 60_000;
        assert!(matches!(
            cfg.evaluate(now, Some(scheduled - DAY_MS), Some(Feature::Reroll)),
            ScheduleDecision::BlockedByRunning { running: Feature::Reroll, .. }
        ));
        // Bot selesai, last_fired belum dicatat: tetap Run NEW.
        assert!(matches!(
            cfg.evaluate(now + 60_000, Some(scheduled - DAY_MS), None),
            ScheduleDecision::Run { feature: Feature::New, .. }
        ));
    }

    #[test]
    fn disabled_invalid_and_saved_roundtrip() {
        let mut cfg = wita_0700();
        cfg.enabled = false;
        assert_eq!(cfg.next_run_ms(0), None);
        assert_eq!(cfg.evaluate(0, None, None), ScheduleDecision::Disabled);
        cfg.enabled = true;
        cfg.hour = 24;
        assert!(matches!(cfg.evaluate(0, None, None), ScheduleDecision::Invalid(_)));
        let cfg = wita_0700();
        assert_eq!(ScheduleConfig::from_saved_string(&cfg.to_saved_string()), Ok(cfg));
        assert!(ScheduleConfig::from_saved_string("v2;enabled=1").is_err());
        assert!(ScheduleConfig::from_saved_string("v1;enabled=1;hour=99;minute=0;offset=480").is_err());
    }
}
