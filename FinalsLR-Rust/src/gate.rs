//! Run gate: NEW dan REROLL terpisah, hanya satu bot boleh jalan.
//! Jadwal selalu memaksa NEW, tidak pernah memicu REROLL.

#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum Feature {
    New,
    Reroll,
}

impl Feature {
    pub fn label(self) -> &'static str {
        match self {
            Feature::New => "NEW",
            Feature::Reroll => "REROLL",
        }
    }
}

#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum StartSource {
    Manual(Feature),
    /// Jadwal harian. Apa pun mode terakhir, yang jalan NEW.
    Schedule,
}

#[derive(Debug, Default)]
pub struct RunGate {
    running: Option<Feature>,
}

impl RunGate {
    pub fn new() -> Self {
        Self::default()
    }

    pub fn running(&self) -> Option<Feature> {
        self.running
    }

    /// Mulai run. Err berisi alasan yang bisa ditampilkan ke James.
    pub fn try_start(&mut self, source: StartSource) -> Result<Feature, String> {
        let feature = match source {
            StartSource::Manual(f) => f,
            StartSource::Schedule => Feature::New,
        };
        match self.running {
            None => {
                self.running = Some(feature);
                Ok(feature)
            }
            Some(running) => Err(format!(
                "Terkunci — {} sedang berjalan",
                running.label()
            )),
        }
    }

    pub fn stop(&mut self, feature: Feature) {
        if self.running == Some(feature) {
            self.running = None;
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn one_bot_at_a_time_and_schedule_forces_new() {
        let mut gate = RunGate::new();
        assert_eq!(gate.try_start(StartSource::Manual(Feature::Reroll)), Ok(Feature::Reroll));
        assert!(gate.try_start(StartSource::Manual(Feature::New)).is_err());
        gate.stop(Feature::Reroll);
        // Sesudah memakai REROLL, jadwal tetap NEW.
        assert_eq!(gate.try_start(StartSource::Schedule), Ok(Feature::New));
    }
}
