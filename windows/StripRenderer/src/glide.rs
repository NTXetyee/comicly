//! How a page slides on after a drag is let go (W11): Android's fling. The distance and the time follow from the speed,
//! and the way there from two curves joined where the finger's push ends and the friction takes over, with the
//! constants of Android's OverScroller. Speeds and distances are in DIPs, which are Android's dp.

/// Slower than this (DIPs a second) it stays where it was let go; faster counts as this fast. Android's own limits.
const SLOWEST: f64 = 50.0;
const FASTEST: f64 = 8000.0;

/// Gravity in dp per second², times Android's scroll friction (0.015) and its tuning for a screen's feel (0.84).
const FRICTION: f64 = 9.80665 * 39.37 * 160.0 * 0.84 * 0.015;
const PUSH_ENDS: f64 = 0.35;

fn rate() -> f64 {
    0.78f64.ln() / 0.9f64.ln()
}

#[derive(Clone, Copy, Debug, Default, PartialEq)]
pub struct Glide {
    /// How far it slides in all, and for how long.
    pub dx: f64,
    pub dy: f64,
    pub seconds: f64,
}

impl Glide {
    /// None when it was let go at rest, or almost.
    pub fn new(vx: f64, vy: f64) -> Option<Glide> {
        let speed = vx.hypot(vy);
        if !speed.is_finite() || speed < SLOWEST {
            return None;
        }
        let push = (PUSH_ENDS * speed.min(FASTEST) / FRICTION).ln();
        let distance = FRICTION * (rate() / (rate() - 1.0) * push).exp();
        Some(Glide { dx: vx / speed * distance, dy: vy / speed * distance, seconds: (push / (rate() - 1.0)).exp() })
    }

    /// How far it has come after `t` seconds.
    pub fn at(&self, t: f64) -> (f64, f64) {
        let part = way(t / self.seconds);
        (self.dx * part, self.dy * part)
    }

    /// DIPs a second after `t` seconds.
    pub fn speed(&self, t: f64) -> f64 {
        let step = 0.002;
        (way((t + step) / self.seconds) - way(t / self.seconds)) / step * self.dx.hypot(self.dy)
    }
}

/// The part of the way (0 to 1) covered at this part of the time.
fn way(time: f64) -> f64 {
    if time >= 1.0 {
        return 1.0;
    }
    if time <= 0.0 {
        return 0.0;
    }
    // One cubic curve gives the time, another the way, for the same x between 0 and 1.
    let curve = |x: f64, a: f64, b: f64| 3.0 * x * (1.0 - x) * ((1.0 - x) * a + x * b) + x * x * x;
    let (mut low, mut high) = (0.0, 1.0);
    for _ in 0..40 {
        let x = (low + high) / 2.0;
        if curve(x, 0.5 * PUSH_ENDS, PUSH_ENDS) < time {
            low = x;
        } else {
            high = x;
        }
    }
    curve((low + high) / 2.0, 0.5, 1.0)
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn it_starts_at_the_speed_it_was_let_go_with() {
        for v in [200.0, 1000.0, 3000.0, 8000.0] {
            let g = Glide::new(0.0, v).unwrap();
            assert!((g.speed(0.0) / v - 1.0).abs() < 0.02, "{v}: {}", g.speed(0.0));
        }
    }

    #[test]
    fn a_faster_drag_goes_further_and_longer_as_on_android() {
        let g = Glide::new(0.0, 3000.0).unwrap();
        // What OverScroller gives for 3000 dp a second.
        assert!((g.dy - 1309.0).abs() < 5.0, "{}", g.dy);
        assert!((g.seconds - 1.247).abs() < 0.005, "{}", g.seconds);
        let faster = Glide::new(0.0, 6000.0).unwrap();
        assert!(faster.dy > 3.0 * g.dy && faster.seconds > g.seconds);
        assert_eq!(Glide::new(0.0, 50_000.0).unwrap().dy, Glide::new(0.0, 8000.0).unwrap().dy);
    }

    #[test]
    fn it_only_slows_down_and_ends_where_it_said() {
        let g = Glide::new(-3000.0, 4000.0).unwrap();
        let (mut last, mut step) = (0.0, f64::MAX);
        for i in 1..=(g.seconds * 144.0) as usize {
            let (x, y) = g.at(i as f64 / 144.0);
            assert!((x / y + 0.75).abs() < 1e-9); // Straight on.
            assert!(y > last && y - last < step + 1e-6);
            (step, last) = (y - last, y);
        }
        assert_eq!(g.at(g.seconds), (g.dx, g.dy));
    }

    #[test]
    fn let_go_at_rest_it_stays() {
        assert_eq!(Glide::new(0.0, 0.0), None);
        assert_eq!(Glide::new(30.0, -30.0), None);
        assert_eq!(Glide::new(f64::NAN, 0.0), None);
    }
}
