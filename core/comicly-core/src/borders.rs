//! "Crop borders": where a page's empty margins end. The platform decodes the page and hands over its
//! brightness; it cuts its own copy, the file stays as it is.

/// The part of a page to show, in pixels: `left..right` and `top..bottom`.
#[derive(Debug, Clone, Copy, PartialEq, Eq, uniffi::Record)]
pub struct PageCrop {
    pub left: u32,
    pub top: u32,
    pub right: u32,
    pub bottom: u32,
}

/// How far from its margin's shade a pixel has to be to count as drawing. JPEG noise stays below.
const DIFFERS: i32 = 26;
/// Margins are paper or black, not a gray sky.
const PAPER: i32 = 205;
const INK: i32 = 40;
/// A side never loses more than this share, so a page with one small picture isn't blown up.
const MOST: f32 = 0.25;
/// Less than this in all isn't worth another copy of the page.
const LEAST: f32 = 0.015;

/// The page without its empty white or black margins; None when there is nothing worth cutting.
/// `gray` is one byte per pixel, row by row. Each side is judged by itself, a little of the margin
/// stays, and anything drawn stops the cut, a page number too.
#[uniffi::export]
pub fn page_crop(gray: Vec<u8>, width: u32, height: u32) -> Option<PageCrop> {
    let (w, h) = (width as usize, height as usize);
    if w < 64 || h < 64 || gray.len() != w * h {
        return None;
    }
    // Rows first; the columns are then only judged between them.
    let row = |y: usize| gray[y * w..(y + 1) * w].iter().copied();
    let (top, bottom) = pair(empty(h, row, w), empty(h, |y| row(h - 1 - y), w));
    let (from, to) = (top, h - bottom);
    let column = |x: usize| (from..to).map(move |y| y * w + x);
    let (left, right) = pair(
        empty(w, |x| column(x).map(|i| gray[i]), to - from),
        empty(w, |x| column(w - 1 - x).map(|i| gray[i]), to - from),
    );
    let keep = |cut: usize, side: usize| cut.saturating_sub((side / 100).max(4));
    let (left, right) = (keep(left, w), keep(right, w));
    let (top, bottom) = (keep(top, h), keep(bottom, h));
    if ((left + right) as f32) < LEAST * w as f32 && ((top + bottom) as f32) < LEAST * h as f32 {
        return None;
    }
    Some(PageCrop {
        left: left as u32,
        top: top as u32,
        right: (w - right) as u32,
        bottom: (h - bottom) as u32,
    })
}

/// Two opposite sides, each with its margin and whether that is black. A black panel or a night sky that
/// runs off the page looks like a black margin too: black only counts on both sides at once.
fn pair(a: (usize, bool), b: (usize, bool)) -> (usize, usize) {
    let framed = a.0 > 0 && b.0 > 0 && a.1 && b.1;
    let one = |(cut, black): (usize, bool)| if black && !framed { 0 } else { cut };
    (one(a), one(b))
}

/// How many lines from one side are margin (all of the shade the outermost has), and whether it is black.
fn empty<I: Iterator<Item = u8>>(
    lines: usize,
    line: impl Fn(usize) -> I,
    length: usize,
) -> (usize, bool) {
    let mut counts = [0usize; 256];
    for p in line(0) {
        counts[p as usize] += 1;
    }
    let mut seen = 0;
    let shade = counts
        .iter()
        .position(|c| {
            seen += c;
            seen * 2 > length
        })
        .unwrap_or(0) as i32;
    if shade > INK && shade < PAPER {
        return (0, false);
    }
    // A speck of dust doesn't stop it; a hairline across the margin does.
    let dust = length / 1000;
    let most = (lines as f32 * MOST) as usize;
    let cut = (0..most)
        .position(|i| {
            line(i)
                .filter(|&p| (p as i32 - shade).abs() > DIFFERS)
                .nth(dust)
                .is_some()
        })
        .unwrap_or(most);
    (cut, shade <= INK)
}

#[cfg(test)]
mod tests {
    use super::*;

    const W: usize = 400;
    const H: usize = 600;

    /// A page of one shade with a filled box on it.
    fn page(paper: u8, ink: u8, left: usize, top: usize, right: usize, bottom: usize) -> Vec<u8> {
        let mut p = vec![paper; W * H];
        for y in top..bottom {
            p[y * W + left..y * W + right].fill(ink);
        }
        p
    }

    fn crop(p: Vec<u8>) -> Option<PageCrop> {
        page_crop(p, W as u32, H as u32)
    }

    #[test]
    fn white_and_black_margins_go_and_a_little_stays() {
        let want = Some(PageCrop {
            left: 36,
            top: 54,
            right: 364,
            bottom: 526,
        });
        assert_eq!(crop(page(255, 0, 40, 60, 360, 520)), want);
        assert_eq!(crop(page(0, 255, 40, 60, 360, 520)), want);
        // Noise as JPEG leaves it, and yellowed paper.
        let mut noisy = page(232, 20, 40, 60, 360, 520);
        for (i, p) in noisy.iter_mut().enumerate() {
            *p = (*p as i32 + (i as i32 * 7919 % 21) - 10).clamp(0, 255) as u8;
        }
        assert_eq!(crop(noisy), want);
    }

    #[test]
    fn drawing_is_never_cut() {
        // To the edge on the left and at the top: those sides stay.
        let c = crop(page(255, 0, 0, 0, 360, 520)).unwrap();
        assert_eq!((c.left, c.top, c.right, c.bottom), (0, 0, 364, 526));
        // A thin gray line in the margin, and a page number.
        let mut p = page(255, 0, 40, 60, 360, 520);
        p[20 * W + 100..20 * W + 300].fill(200);
        for y in 570..580 {
            p[y * W + 195..y * W + 205].fill(0);
        }
        let c = crop(p).unwrap();
        assert_eq!((c.top, c.bottom), (14, 586));
        // A gray sky isn't a margin.
        assert_eq!(crop(page(128, 0, 40, 60, 360, 520)), None);
    }

    #[test]
    fn dust_does_not_count_and_small_pictures_are_not_blown_up() {
        let mut p = vec![255u8; 2000 * 1500];
        for y in 200..1300 {
            p[y * 2000 + 200..y * 2000 + 1800].fill(0);
        }
        p[50 * 2000 + 900] = 0;
        assert_eq!(page_crop(p, 2000, 1500).unwrap().top, 185);
        let c = crop(page(255, 0, 190, 290, 210, 310)).unwrap();
        assert_eq!((c.left, c.top, c.right, c.bottom), (96, 144, 304, 456));
    }

    #[test]
    fn nothing_worth_cutting() {
        assert_eq!(crop(page(255, 0, 3, 3, 397, 597)), None);
        assert_eq!(page_crop(vec![0; 10], 400, 600), None);
        assert_eq!(page_crop(vec![255; 100], 10, 10), None);
    }
}
