import Foundation

/// The theme's grays lean toward lime. With another accent color they lean toward that one, as light as before, so that
/// what is readable on them stays so.
enum Tint {
    /// `color` with the hue of `accent`. It keeps its lightness, and its little bit of color too, unless the accent has
    /// less: with a gray accent the grays are plain.
    static func toward(_ accent: UInt32, _ color: UInt32) -> UInt32 {
        let (lightness, a, b) = oklab(color), (_, x, y) = oklab(accent)
        let amount = hypot(x, y)
        guard amount > 0.0001 else { return hex(lightness, 0, 0) }
        let kept = min(1, amount / 0.1) * hypot(a, b) / amount
        return hex(lightness, x * kept, y * kept)
    }

    /// OKLab: equal steps look equal, in any hue.
    private static func oklab(_ color: UInt32) -> (Double, Double, Double) {
        let (r, g, b) = (linear(color >> 16), linear(color >> 8), linear(color))
        let l = cbrt(0.4122214708 * r + 0.5363325363 * g + 0.0514459929 * b)
        let m = cbrt(0.2119034982 * r + 0.6806995451 * g + 0.1073969566 * b)
        let s = cbrt(0.0883024619 * r + 0.2817188376 * g + 0.6299787005 * b)
        return (
            0.2104542553 * l + 0.7936177850 * m - 0.0040720468 * s,
            1.9779984951 * l - 2.4285922050 * m + 0.4505937099 * s,
            0.0259040371 * l + 0.7827717662 * m - 0.8086757660 * s
        )
    }

    private static func hex(_ lightness: Double, _ a: Double, _ b: Double) -> UInt32 {
        let l = pow(lightness + 0.3963377774 * a + 0.2158037573 * b, 3)
        let m = pow(lightness - 0.1055613458 * a - 0.0638541728 * b, 3)
        let s = pow(lightness - 0.0894841775 * a - 1.2914855480 * b, 3)
        return [
            4.0767416621 * l - 3.3077115913 * m + 0.2309699292 * s,
            -1.2684380046 * l + 2.6097574011 * m - 0.3413193965 * s,
            -0.0041960863 * l - 0.7034186147 * m + 1.7076147010 * s,
        ].reduce(0) { $0 << 8 | channel($1) }
    }

    private static func linear(_ channel: UInt32) -> Double {
        let value = Double(channel & 0xFF) / 255
        return value <= 0.04045 ? value / 12.92 : pow((value + 0.055) / 1.055, 2.4)
    }

    private static func channel(_ linear: Double) -> UInt32 {
        let value = linear <= 0.0031308 ? linear * 12.92 : 1.055 * pow(linear, 1 / 2.4) - 0.055
        return UInt32((min(max(value, 0), 1) * 255).rounded())
    }
}
