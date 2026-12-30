//! Custom accent colors: from the one color the reader picks, the shades the apps draw with. Buttons
//! keep the color as far as they can be seen, text is made readable, whatever was picked.

/// Lime, Comicly's own accent; its shades were chosen by hand.
const LIME: u32 = 0x9FC131;
/// The lightest dark surface and the darkest light one that accent text and fills stand on.
const DARK: u32 = 0x31342C;
const LIGHT: u32 = 0xE9ECE3;
/// WCAG's contrast for text, and what lime has as a button on a light page.
const TEXT: f64 = 4.5;
const FILL: f64 = 1.65;

/// Colors as 0xRRGGBB. "dark" and "light" are the themes.
#[derive(Debug, Clone, Copy, PartialEq, Eq, uniffi::Record)]
pub struct AccentPalette {
    /// Buttons, switches, the selection.
    pub fill_dark: u32,
    pub fill_light: u32,
    /// Text and icons on that.
    pub on_fill_dark: u32,
    pub on_fill_light: u32,
    /// Links, selected tabs: accent-colored text on the page.
    pub text_dark: u32,
    pub text_light: u32,
    /// For controls whose text is always black (dark theme) or white (light): Windows' accent buttons.
    pub button_dark: u32,
    pub button_light: u32,
}

/// The shades for `AppSettings.accent_color`; None is lime.
#[uniffi::export]
pub fn accent_palette(color: Option<u32>) -> AccentPalette {
    let color = color.unwrap_or(LIME) & 0xFF_FFFF;
    if color == LIME {
        return AccentPalette {
            fill_dark: LIME,
            fill_light: LIME,
            on_fill_dark: 0x11170A,
            on_fill_light: 0x11170A,
            text_dark: 0xB4D454,
            text_light: 0x4C6700,
            button_dark: 0xC9E86A,
            button_light: 0x7F9C22,
        };
    }
    let fill_dark = readable(color, DARK, FILL, true);
    let fill_light = readable(color, LIGHT, FILL, false);
    AccentPalette {
        fill_dark,
        fill_light,
        on_fill_dark: on(fill_dark),
        on_fill_light: on(fill_light),
        text_dark: readable(color, DARK, TEXT, true),
        text_light: readable(color, LIGHT, TEXT, false),
        button_dark: readable(fill_dark, 0, TEXT, true),
        button_light: readable(fill_light, 0xFFFFFF, TEXT, false),
    }
}

fn on(fill: u32) -> u32 {
    let (ink, paper) = (0x000000, 0xFFFFFF);
    if contrast(fill, ink) >= contrast(fill, paper) {
        ink
    } else {
        paper
    }
}

/// The color itself where it stands out enough, else lighter or darker by just as much as it takes.
fn readable(color: u32, behind: u32, least: f64, lighter: bool) -> u32 {
    let (l, a, b) = to_oklab(color);
    (0..=100)
        .map(|i| {
            let t = i as f64 / 100.0;
            let l = if lighter {
                l + (1.0 - l) * t
            } else {
                l * (1.0 - t)
            };
            from_oklab(l, a, b)
        })
        .find(|&c| contrast(c, behind) >= least)
        .unwrap_or(if lighter { 0xFFFFFF } else { 0 })
}

fn channels(c: u32) -> [f64; 3] {
    [16, 8, 0].map(|shift| {
        let v = ((c >> shift) & 0xFF) as f64 / 255.0;
        if v <= 0.04045 {
            v / 12.92
        } else {
            ((v + 0.055) / 1.055).powf(2.4)
        }
    })
}

fn contrast(a: u32, b: u32) -> f64 {
    let light = |c| {
        let [r, g, b] = channels(c);
        0.2126 * r + 0.7152 * g + 0.0722 * b + 0.05
    };
    let (a, b) = (light(a), light(b));
    a.max(b) / a.min(b)
}

fn to_oklab(c: u32) -> (f64, f64, f64) {
    let [r, g, b] = channels(c);
    let l = (0.4122214708 * r + 0.5363325363 * g + 0.0514459929 * b).cbrt();
    let m = (0.2119034982 * r + 0.6806995451 * g + 0.1073969566 * b).cbrt();
    let s = (0.0883024619 * r + 0.2817188376 * g + 0.6299787005 * b).cbrt();
    (
        0.2104542553 * l + 0.7936177850 * m - 0.0040720468 * s,
        1.9779984951 * l - 2.4285922050 * m + 0.4505937099 * s,
        0.0259040371 * l + 0.7827717662 * m - 0.8086757660 * s,
    )
}

/// The nearest color a screen has: with less color where this lightness allows no more.
fn from_oklab(l: f64, a: f64, b: f64) -> u32 {
    let linear = |k: f64| {
        let (a, b) = (a * k, b * k);
        let x = (l + 0.3963377774 * a + 0.2158037573 * b).powi(3);
        let y = (l - 0.1055613458 * a - 0.0638541728 * b).powi(3);
        let z = (l - 0.0894841775 * a - 1.2914855480 * b).powi(3);
        [
            4.0767416621 * x - 3.3077115913 * y + 0.2309699292 * z,
            -1.2684380046 * x + 2.6097574011 * y - 0.3413193965 * z,
            -0.0041960863 * x - 0.7034186147 * y + 1.7076147010 * z,
        ]
    };
    let fits = |c: &[f64; 3]| c.iter().all(|v| (-0.0005..=1.0005).contains(v));
    let rgb = (0..=20)
        .map(|i| linear(1.0 - i as f64 / 20.0))
        .find(fits)
        .unwrap_or_else(|| linear(0.0));
    rgb.iter().fold(0, |c, v| {
        let v = v.clamp(0.0, 1.0);
        let v = if v <= 0.0031308 {
            v * 12.92
        } else {
            1.055 * v.powf(1.0 / 2.4) - 0.055
        };
        (c << 8) | (v * 255.0).round() as u32
    })
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn lime_keeps_its_shades() {
        let p = accent_palette(None);
        assert_eq!(p, accent_palette(Some(LIME)));
        assert_eq!(
            (p.fill_dark, p.text_dark, p.text_light),
            (LIME, 0xB4D454, 0x4C6700)
        );
    }

    #[test]
    fn colors_survive_the_way_there_and_back() {
        for c in [0x000000, 0xFFFFFF, 0xE5484D, 0x3E8EF7, 0x123456] {
            let (l, a, b) = to_oklab(c);
            assert_eq!(from_oklab(l, a, b), c, "{c:06X}");
        }
    }

    #[test]
    fn everything_is_readable_with_any_color() {
        for i in 0..4096u32 {
            let c = ((i >> 8) * 17) << 16 | ((i >> 4 & 15) * 17) << 8 | ((i & 15) * 17);
            let p = accent_palette(Some(c));
            assert!(contrast(p.text_dark, DARK) >= TEXT, "{c:06X}");
            assert!(contrast(p.text_light, LIGHT) >= TEXT, "{c:06X}");
            assert!(contrast(p.on_fill_dark, p.fill_dark) >= TEXT, "{c:06X}");
            assert!(contrast(p.on_fill_light, p.fill_light) >= TEXT, "{c:06X}");
            assert!(contrast(p.fill_dark, DARK) >= FILL && contrast(p.fill_light, LIGHT) >= FILL);
            assert!(
                contrast(p.button_dark, 0) >= TEXT && contrast(p.button_light, 0xFFFFFF) >= TEXT
            );
        }
    }

    #[test]
    fn a_color_that_works_is_used_as_it_is() {
        let p = accent_palette(Some(0x3E8EF7));
        assert_eq!((p.fill_dark, p.fill_light), (0x3E8EF7, 0x3E8EF7));
        // Black stays black on light pages and becomes visible on dark ones.
        let p = accent_palette(Some(0));
        assert_eq!(
            (p.fill_light, p.text_light, p.on_fill_light),
            (0, 0, 0xFFFFFF)
        );
        assert!(contrast(p.fill_dark, DARK) >= FILL);
    }
}
