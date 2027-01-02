//! Where the strip is and how it moves. No Windows calls, so it can be tested on its own.
//!
//! Units are the ScrollViewer's: offsets are in zoomed DIPs, page positions in unzoomed ones.

use crate::glide::Glide;

/// Time constant of the wheel's ease (W33); the reader's own feel, kept from the old strip.
const EASE: f64 = 0.09;

/// Time constant of the light spring that draws an even motion through a trackpad's or finger's positions. They come
/// 140 to 150 times a second, whatever the screen's rate: shown as they are, some refreshes repeat one and others skip one.
/// Measured on a real trackpad at 165 Hz (W14): steps uneven by 48 % before, 12 % with this, for 14 ms of delay.
const SPRING: f64 = 0.008;
/// Without a new position for this long the hand is still, and the strip settles on a whole pixel.
const HELD: f64 = 0.1;

#[derive(Clone, Copy, Debug, PartialEq)]
pub struct Page {
    pub key: u64,
    pub top: f64,
    pub height: f64,
}

#[derive(Clone, Copy, Debug, PartialEq)]
enum Motion {
    Still,
    /// Easing towards an offset: wheel notches, Page Down.
    To(f64),
    /// Constant speed in DIPs a second: autoscroll.
    Speed(f64, f64),
    /// After the viewer above it, which a trackpad, a finger or the scroll bar moves: to x, y and zoom, each with its
    /// speed, and the time since the last of them.
    After {
        to: [f64; 3],
        speed: [f64; 3],
        quiet: f64,
    },
    /// Sliding on after a drag, from here, for so long already.
    Glide {
        from: (f64, f64),
        way: Glide,
        t: f64,
    },
}

#[derive(Clone, Debug)]
pub struct View {
    /// Viewport in DIPs, and physical pixels per DIP.
    pub width: f64,
    pub height: f64,
    pub scale: f64,
    pub x: f64,
    pub y: f64,
    pub zoom: f64,
    pub pages: Vec<Page>,
    /// Width of the pages, and height of everything that scrolls.
    pub content_width: f64,
    pub content_height: f64,
    motion: Motion,
}

impl Default for View {
    fn default() -> Self {
        View {
            width: 0.0,
            height: 0.0,
            scale: 1.0,
            x: 0.0,
            y: 0.0,
            zoom: 1.0,
            pages: vec![],
            content_width: 0.0,
            content_height: 0.0,
            motion: Motion::Still,
        }
    }
}

/// A page on screen, in physical pixels.
#[derive(Clone, Copy, Debug, PartialEq)]
pub struct Placed {
    pub key: u64,
    pub left: f64,
    pub top: f64,
    pub right: f64,
    pub bottom: f64,
}

impl View {
    /// The furthest it scrolls, on a whole pixel.
    pub fn max_y(&self) -> f64 {
        ((self.content_height * self.zoom - self.height).max(0.0) * self.scale).floor() / self.scale
    }

    pub fn max_x(&self) -> f64 {
        ((self.content_width * self.zoom - self.width).max(0.0) * self.scale).floor() / self.scale
    }

    pub fn moving(&self) -> bool {
        self.motion != Motion::Still
    }

    /// To a whole pixel, so a page at rest is as sharp as it can be.
    fn whole(&self, v: f64) -> f64 {
        (v * self.scale).round() / self.scale
    }

    pub fn jump(&mut self, x: f64, y: f64, zoom: f64) {
        self.motion = Motion::Still;
        self.zoom = zoom;
        self.x = self.whole(x.clamp(0.0, self.max_x()));
        self.y = self.whole(y.clamp(0.0, self.max_y()));
    }

    /// Moves the target by `by`; a notch that arrives mid-motion extends the same motion.
    pub fn scroll_by(&mut self, by: f64) {
        let from = match self.motion {
            Motion::To(t) => t,
            _ => self.y,
        };
        let to = self.whole((from + by).clamp(0.0, self.max_y()));
        self.motion = if to == self.y { Motion::Still } else { Motion::To(to) };
    }

    pub fn set_speed(&mut self, x: f64, y: f64) {
        self.motion = Motion::Speed(x, y);
    }

    /// The viewer above has moved here; the strip comes after it. Place and zoom go the same way at every moment, so what
    /// is under the fingers of a pinch stays there.
    pub fn follow(&mut self, x: f64, y: f64, zoom: f64) {
        let speed = match self.motion {
            Motion::After { speed, .. } => speed,
            _ => [0.0; 3],
        };
        self.motion = Motion::After { to: [x, y, zoom], speed, quiet: 0.0 };
    }

    /// Slides on at this speed (DIPs a second), ever slower, as a page flung on Android.
    pub fn glide(&mut self, vx: f64, vy: f64) {
        // A direction it can't go in doesn't make it slide for longer.
        let vx = if self.max_x() > 0.0 { vx } else { 0.0 };
        let vy = if self.max_y() > 0.0 { vy } else { 0.0 };
        self.motion = match Glide::new(vx, vy) {
            Some(mut way) => {
                // It ends on a whole pixel, so nothing shifts when it stops.
                way.dx = self.whole(self.x + way.dx) - self.x;
                way.dy = self.whole(self.y + way.dy) - self.y;
                Motion::Glide { from: (self.x, self.y), way, t: 0.0 }
            }
            None => Motion::Still,
        };
    }

    /// Still sliding on fast enough to see: a click now means "stop".
    pub fn gliding(&self) -> bool {
        matches!(&self.motion, Motion::Glide { way, t, .. } if way.speed(*t) > 60.0)
    }

    pub fn stop(&mut self) {
        self.motion = Motion::Still;
        self.x = self.whole(self.x);
        self.y = self.whole(self.y);
    }

    /// New page positions; `shift` keeps the view on its page when one above it changed height.
    pub fn set_pages(&mut self, pages: Vec<Page>, width: f64, height: f64, shift: f64) {
        self.pages = pages;
        self.content_width = width;
        self.content_height = height;
        self.y += shift;
        match &mut self.motion {
            Motion::To(t) => *t += shift,
            Motion::Still => self.y = self.whole(self.y),
            Motion::Glide { from, .. } => from.1 += shift,
            Motion::After { to, .. } => to[1] += shift,
            Motion::Speed(..) => {}
        }
    }

    pub fn advance(&mut self, dt: f64) {
        match self.motion {
            Motion::Still => {}
            Motion::To(t) => {
                let to = t.clamp(0.0, self.max_y());
                let left = to - self.y;
                if left.abs() * self.scale < 0.3 {
                    self.y = to;
                    self.motion = Motion::Still;
                } else {
                    self.y += left * (1.0 - (-dt / EASE).exp());
                }
            }
            Motion::Speed(vx, vy) => {
                self.x = (self.x + vx * dt).clamp(0.0, self.max_x());
                self.y = (self.y + vy * dt).clamp(0.0, self.max_y());
            }
            Motion::After { to, mut speed, quiet } => {
                let mut at = [self.x, self.y, self.zoom];
                let fade = (-dt / SPRING).exp();
                for i in 0..3 {
                    let off = at[i] - to[i];
                    let push = (speed[i] + off / SPRING) * dt;
                    speed[i] = (speed[i] - push / SPRING) * fade;
                    at[i] = to[i] + (off + push) * fade;
                }
                let quiet = quiet + dt;
                if quiet > HELD {
                    self.jump(to[0], to[1], to[2]);
                    return;
                }
                self.zoom = at[2];
                self.x = at[0].clamp(0.0, self.max_x());
                self.y = at[1].clamp(0.0, self.max_y());
                self.motion = Motion::After { to, speed, quiet };
            }
            Motion::Glide { from, way, t } => {
                let t = t + dt;
                let (dx, dy) = way.at(t);
                let (x, y) = (from.0 + dx, from.1 + dy);
                self.x = x.clamp(0.0, self.max_x());
                self.y = y.clamp(0.0, self.max_y());
                // Over, or at the end of the strip in every direction it was going.
                let stuck = |d: f64, at: f64, max: f64| d == 0.0 || at < 0.0 || at > max;
                if t >= way.seconds || (stuck(way.dx, x, self.max_x()) && stuck(way.dy, y, self.max_y())) {
                    self.x = self.whole(self.x);
                    self.y = self.whole(self.y);
                    self.motion = Motion::Still;
                } else {
                    self.motion = Motion::Glide { from, way, t };
                }
            }
        }
    }

    /// The pages in view, or within `margin` DIPs of it.
    pub fn placed(&self, margin: f64) -> Vec<Placed> {
        let width = self.content_width * self.zoom;
        // Between pixels while it moves, as up and down: on whole ones a slow move sideways stood still and hopped.
        let l = if width < self.width { ((self.width - width) / 2.0 * self.scale).round() } else { -self.x * self.scale };
        let r = l + (width * self.scale).round();
        // Edges sit on whole pixels of the strip, so neighbours meet exactly and only the offset moves.
        let edge = |v: f64| (v * self.zoom * self.scale).round() - self.y * self.scale;
        self.pages
            .iter()
            .map(|p| Placed { key: p.key, left: l, top: edge(p.top), right: r, bottom: edge(p.top + p.height) })
            .filter(|p| p.bottom > -margin * self.scale && p.top < (self.height + margin) * self.scale)
            .collect()
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    fn view() -> View {
        let mut v = View { width: 1000.0, height: 800.0, scale: 1.5, ..Default::default() };
        let pages = (0..10).map(|i| Page { key: i, top: i as f64 * 1000.3, height: 1000.3 }).collect();
        v.set_pages(pages, 900.0, 10003.0, 0.0);
        v
    }

    fn settle(v: &mut View) -> usize {
        let mut frames = 0;
        while v.moving() {
            v.advance(1.0 / 144.0);
            frames += 1;
            assert!(frames < 1000);
        }
        frames
    }

    #[test]
    fn a_notch_eases_to_its_target_and_stops_on_a_whole_pixel() {
        let mut v = view();
        v.scroll_by(144.0);
        let mut last = 0.0;
        for _ in 0..20 {
            v.advance(1.0 / 144.0);
            assert!(v.y > last);
            last = v.y;
        }
        settle(&mut v);
        assert_eq!(v.y, 144.0);
        assert_eq!((v.y * v.scale).fract(), 0.0);
    }

    #[test]
    fn notches_add_up_and_stop_at_the_ends() {
        let mut v = view();
        v.scroll_by(144.0);
        v.advance(0.02);
        v.scroll_by(144.0);
        settle(&mut v);
        assert_eq!(v.y, 288.0);
        v.scroll_by(-1e6);
        settle(&mut v);
        assert_eq!(v.y, 0.0);
        v.scroll_by(1e6);
        settle(&mut v);
        assert_eq!(v.y, v.max_y());
        v.scroll_by(144.0);
        assert!(!v.moving());
    }

    #[test]
    fn a_page_above_that_grows_keeps_the_view_and_the_motion() {
        let mut v = view();
        v.jump(0.0, 3000.0, 1.0);
        v.scroll_by(144.0);
        v.advance(0.02);
        let before = v.y;
        let pages = v.pages.iter().map(|p| Page { top: p.top + if p.key > 0 { 50.0 } else { 0.0 }, ..*p }).collect();
        v.set_pages(pages, 900.0, 10053.0, 50.0);
        assert_eq!(v.y, before + 50.0);
        settle(&mut v);
        assert_eq!(v.y, 3194.0);
    }

    #[test]
    fn at_rest_it_stays_on_a_whole_pixel_when_a_page_above_grows() {
        let mut v = view();
        v.jump(0.0, 3000.0, 1.0);
        let pages = v.pages.clone();
        v.set_pages(pages, 900.0, 10053.0, 50.1);
        assert_eq!(v.y, 3050.0);
        v.advance(1.0);
        assert_eq!(v.y, 3050.0);
    }

    #[test]
    fn neighbours_meet_and_narrow_pages_are_centred() {
        let mut v = view();
        v.jump(0.0, 700.0, 1.0);
        v.scroll_by(500.0);
        for _ in 0..30 {
            v.advance(1.0 / 144.0);
            let placed = v.placed(0.0);
            assert!(!placed.is_empty());
            for w in placed.windows(2) {
                assert_eq!(w[0].bottom, w[1].top);
            }
            assert_eq!(placed[0].left, 75.0);
            assert_eq!(placed[0].right, 1425.0);
        }
        v.jump(200.0, 0.0, 2.0);
        assert_eq!(v.placed(0.0)[0].left, -300.0);
        v.jump(9999.0, -50.0, 2.0);
        assert_eq!((v.x, v.y), (800.0, 0.0));
    }

    #[test]
    fn a_drag_slides_on_and_ends_on_a_whole_pixel() {
        let mut v = view();
        v.jump(0.0, 3000.0, 1.0);
        v.glide(500.0, 3000.0); // Nothing to see sideways: only the way down counts.
        assert!(v.gliding());
        v.advance(1.0 / 144.0);
        assert!((v.y - 3020.0).abs() < 2.0, "{}", v.y);
        settle(&mut v);
        assert_eq!(v.x, 0.0);
        assert!((v.y - 4309.0).abs() < 5.0, "{}", v.y);
        assert!((v.y * v.scale).fract().abs() < 1e-6);
    }

    #[test]
    fn a_slide_stops_at_the_end_when_caught_and_for_the_wheel() {
        let mut v = view();
        v.jump(0.0, 300.0, 1.0);
        v.glide(0.0, -8000.0);
        assert!(settle(&mut v) < 20);
        assert_eq!(v.y, 0.0);
        v.glide(0.0, 5000.0);
        v.advance(0.1);
        v.stop();
        assert!(!v.moving() && !v.gliding());
        v.glide(0.0, 5000.0);
        v.advance(0.1);
        let at = v.y;
        v.scroll_by(144.0);
        assert!(!v.gliding());
        settle(&mut v);
        assert!((v.y - at - 144.0).abs() < 0.5);
        v.glide(0.0, 20.0);
        assert!(!v.moving());
    }

    #[test]
    fn a_zoomed_strip_slides_both_ways() {
        let mut v = view();
        v.jump(400.0, 5000.0, 2.0);
        v.glide(-2000.0, 1000.0);
        v.advance(0.05);
        assert!(v.x < 330.0 && v.y > 5030.0);
        settle(&mut v);
        assert_eq!(v.x, 0.0);
    }

    #[test]
    fn a_page_above_that_grows_keeps_a_slide_on_its_way() {
        let (mut a, mut b) = (view(), view());
        for v in [&mut a, &mut b] {
            v.jump(0.0, 3000.0, 1.0);
            v.glide(0.0, 3000.0);
            v.advance(0.2);
        }
        let pages = b.pages.clone();
        b.set_pages(pages, 900.0, 10053.0, 50.0);
        settle(&mut a);
        settle(&mut b);
        assert!((b.y - a.y - 50.0).abs() < 1e-6);
    }

    /// The place and the zoom a hand gives, `rate` times a second, and what is drawn at 165 Hz.
    fn by_hand(v: &mut View, rate: f64, seconds: f64, at: impl Fn(f64) -> (f64, f64, f64)) -> Vec<(f64, f64, f64)> {
        let (mut drawn, mut sent) = (vec![], 0);
        for frame in 1..=(seconds * 165.0) as usize {
            let t = frame as f64 / 165.0;
            let now = (t * rate) as usize;
            if now > sent {
                sent = now;
                let (x, y, zoom) = at(now as f64 / rate);
                v.follow(x, y, zoom);
            }
            v.advance(1.0 / 165.0);
            drawn.push((v.x, v.y, v.zoom));
        }
        drawn
    }

    #[test]
    fn a_trackpad_slower_than_the_screen_moves_the_strip_evenly() {
        let mut v = view();
        let drawn = by_hand(&mut v, 141.0, 1.0, |t| (0.0, 1500.0 * t, 1.0));
        let steps: Vec<f64> = drawn[40..].windows(2).map(|w| w[1].1 - w[0].1).collect();
        let mean = steps.iter().sum::<f64>() / steps.len() as f64;
        assert!((mean - 1500.0 / 165.0).abs() < 0.1, "{mean}");
        // As they come, one step in seven would be nothing at all.
        assert!(steps.iter().all(|s| (s / mean - 1.0).abs() < 0.25), "{steps:?}");
        // It isn't far behind the hand, and never ahead of it.
        assert!(1500.0 - drawn.last().unwrap().1 < 1500.0 * 0.03 && drawn.last().unwrap().1 < 1500.0);
    }

    #[test]
    fn what_is_under_a_pinch_stays_there() {
        let mut v = view();
        v.jump(0.0, 3000.0, 1.0);
        // The point 400 DIPs down the window, 3400 into the strip, while the zoom doubles.
        for (_, y, zoom) in by_hand(&mut v, 141.0, 0.8, |t| (0.0, 3400.0 * (1.0 + t) - 400.0, 1.0 + t)) {
            assert!(((y + 400.0) / zoom - 3400.0).abs() < 0.01, "{y} at {zoom}");
        }
    }

    #[test]
    fn it_comes_to_rest_where_the_viewer_is_and_can_be_taken_over() {
        let mut v = view();
        v.follow(0.0, 700.4, 1.0);
        for _ in 0..8 {
            v.advance(1.0 / 165.0);
        }
        assert!(v.moving() && v.y > 600.0 && v.y < 700.4);
        settle(&mut v);
        assert!((v.y - 700.4).abs() <= 0.5 / 1.5 + 1e-9);
        assert!((v.y * v.scale).fract().abs() < 1e-6);
        // Past the end the viewer never goes, but it may be told of a page that grew first.
        v.follow(0.0, 1e6, 1.0);
        settle(&mut v);
        assert_eq!(v.y, v.max_y());
        v.follow(0.0, 500.0, 1.0);
        v.advance(0.01);
        let at = v.y;
        v.scroll_by(-144.0);
        settle(&mut v);
        assert!((v.y - at + 144.0).abs() < 0.5);
    }

    #[test]
    fn autoscroll_keeps_its_speed_until_stopped() {
        let mut v = view();
        v.set_speed(0.0, 600.0);
        for _ in 0..144 {
            v.advance(1.0 / 144.0);
        }
        assert!((v.y - 600.0).abs() < 0.01);
        v.stop();
        assert!(!v.moving());
    }

    /// Dragging a zoomed page in a slow circle is as even sideways as up and down, and it rests on whole pixels.
    #[test]
    fn a_circle_is_even_in_both_directions() {
        let mut v = View { width: 1186.0, height: 784.0, scale: 1.25, ..Default::default() };
        let pages = (0..10).map(|i| Page { key: i, top: i as f64 * 1287.0, height: 1287.0 }).collect();
        v.set_pages(pages, 900.0, 12870.0, 0.0);
        v.jump(500.0, 5000.0, 2.5);
        let (mut t, mut report, mut still, mut worst) = (0.0, 0.0, [0, 0], [0.0_f64; 2]);
        let mut seen: Vec<[f64; 2]> = vec![];
        while t < 2.5 {
            t += 1.0 / 165.0;
            while report < t {
                // A mouse reports whole pixels, 125 times a second.
                let pixel = |v: f64| (v * 1.25).round() / 1.25;
                let (sin, cos) = (report * 2.5_f64).sin_cos();
                v.follow(650.0 - pixel(cos * 150.0), 5000.0 - pixel(sin * 150.0), 2.5);
                report += 1.0 / 125.0;
            }
            v.advance(1.0 / 165.0);
            let p = v.placed(0.0)[0];
            seen.push([p.left, p.top]);
        }
        for w in seen[40..].windows(3) {
            for i in 0..2 {
                still[i] += (w[0][i] == w[1][i]) as i32;
                worst[i] = worst[i].max((w[2][i] - 2.0 * w[1][i] + w[0][i]).abs());
            }
        }
        assert_eq!(still, [0, 0]);
        assert!(worst[0] < 0.7 && worst[1] < 0.7, "{worst:?}");
        for _ in 0..40 {
            v.advance(1.0 / 165.0);
        }
        let p = v.placed(0.0)[0];
        assert!(!v.moving() && p.left.fract().abs() < 1e-6 && (p.right - p.left).fract().abs() < 1e-6, "{p:?}");
    }

}
