//! Half-size copies of a page. Averaging a 4x upscaled page down to the screen for every frame reads fifty source
//! pixels per screen pixel; from the nearest smaller copy it's a handful, with the same result.

/// Each output pixel is the average of the (up to) 2x2 pixels under it. `pixels` is 4 bytes a pixel, no padding.
pub fn half(pixels: &[u8], width: usize, height: usize) -> (Vec<u8>, usize, usize) {
    let (w, h) = (width.div_ceil(2), height.div_ceil(2));
    let mut out = vec![0u8; w * h * 4];
    let threads = std::thread::available_parallelism().map_or(1, |n| (n.get() / 4).clamp(1, 4));
    let rows = h.div_ceil(threads);
    std::thread::scope(|scope| {
        for (part, out) in out.chunks_mut(rows * w * 4).enumerate() {
            scope.spawn(move || {
                for (i, out) in out.chunks_exact_mut(w * 4).enumerate() {
                    let y = (part * rows + i) * 2;
                    let row = |y: usize| &pixels[y * width * 4..(y + 1) * width * 4];
                    let (a, b) = (row(y), row((y + 1).min(height - 1)));
                    let whole = width / 2;
                    let pairs = a.as_chunks::<8>().0.iter().zip(b.as_chunks::<8>().0);
                    for (out, (a, b)) in out.as_chunks_mut::<4>().0.iter_mut().zip(pairs) {
                        for c in 0..4 {
                            out[c] = ((a[c] as u16 + a[c + 4] as u16 + b[c] as u16 + b[c + 4] as u16 + 2) >> 2) as u8;
                        }
                    }
                    if whole < w {
                        let last = (width - 1) * 4;
                        for c in 0..4 {
                            out[whole * 4 + c] = ((a[last + c] as u16 + b[last + c] as u16 + 1) >> 1) as u8;
                        }
                    }
                }
            });
        }
    });
    (out, w, h)
}

/// Which copy to draw from: the smallest that still has 1.5 pixels or more for each on screen, so it stays sharp.
pub fn level(source_per_screen: f64, levels: usize) -> usize {
    let mut level = 0;
    while level + 1 < levels && source_per_screen / (2 << level) as f64 >= 1.5 {
        level += 1;
    }
    level
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn averages_pairs_and_keeps_an_odd_edge() {
        let row = |v: [u8; 3]| v.iter().flat_map(|&x| [x, 0, 0, 255]).collect::<Vec<u8>>();
        let page = [row([10, 20, 100]), row([30, 40, 200]), row([50, 70, 90])].concat();
        let (out, w, h) = half(&page, 3, 3);
        assert_eq!((w, h), (2, 2));
        let reds: Vec<u8> = out.chunks(4).map(|p| p[0]).collect();
        assert_eq!(reds, [25, 150, 60, 90]);
        assert!(out.chunks(4).all(|p| p[3] == 255));
    }

    #[test]
    fn a_large_page_is_the_same_however_it_is_split() {
        let (width, height) = (301, 999);
        let page: Vec<u8> = (0..width * height * 4).map(|i| (i * 7919 % 251) as u8).collect();
        let (out, w, h) = half(&page, width, height);
        for (x, y) in [(0, 0), (150, 0), (37, 499), (150, 499), (80, 250)] {
            let at = |x: usize, y: usize| page[(y.min(height - 1) * width + x.min(width - 1)) * 4] as u16;
            let sum = at(2 * x, 2 * y) + at(2 * x + 1, 2 * y) + at(2 * x, 2 * y + 1) + at(2 * x + 1, 2 * y + 1);
            assert_eq!(out[(y * w + x) * 4], ((sum + 2) >> 2) as u8, "{x},{y} of {w}x{h}");
        }
    }

    #[test]
    fn picks_a_copy_with_pixels_to_spare() {
        assert_eq!(level(1.0, 4), 0);
        assert_eq!(level(2.9, 4), 0);
        assert_eq!(level(3.2, 4), 1);
        assert_eq!(level(6.4, 4), 2);
        assert_eq!(level(100.0, 4), 3);
        assert_eq!(level(100.0, 1), 0);
    }
}
