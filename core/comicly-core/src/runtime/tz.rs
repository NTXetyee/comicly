//! A small time-zone table for `std::parse_date`, instead of the full IANA database
//! (chrono-tz adds about 1.9 MB). Covers fixed-offset zones (most of Asia, where most sources
//! are), US and EU daylight-saving rules for their common zones, abbreviations and numeric offsets
//! ("+09:00", "GMT+9"). Unknown zones are treated as UTC, as before.

use chrono::{Datelike, NaiveDate, NaiveDateTime, Weekday};

#[derive(Debug, Clone, Copy, PartialEq)]
pub enum Zone {
    /// Seconds east of UTC.
    Fixed(i32),
    /// US rules: DST from the 2nd Sunday of March 02:00 to the 1st Sunday of November 02:00.
    Us(i32),
    /// EU rules: DST from the last Sunday of March to the last Sunday of October, 01:00 UTC.
    Eu(i32),
}

const H: i32 = 3600;

pub fn lookup(name: &str) -> Zone {
    let n = name.trim();
    if let Some(z) = offset(n) {
        return z;
    }
    let fixed = |h: f32| Zone::Fixed((h * H as f32) as i32);
    match n {
        "UTC" | "GMT" | "Z" | "Etc/UTC" | "Etc/GMT" | "UCT" | "Universal" => Zone::Fixed(0),
        "Asia/Tokyo" | "Japan" | "JST" | "Asia/Seoul" | "ROK" | "KST" | "Asia/Pyongyang" => {
            fixed(9.0)
        }
        "Asia/Shanghai" | "PRC" | "Asia/Chongqing" | "Asia/Hong_Kong" | "Hongkong"
        | "Asia/Macau" | "Asia/Taipei" | "ROC" | "Asia/Singapore" | "Singapore"
        | "Asia/Kuala_Lumpur" | "Asia/Manila" | "Australia/Perth" | "HKT" | "SGT" | "PHT" => {
            fixed(8.0)
        }
        "Asia/Jakarta" | "Asia/Bangkok" | "Asia/Ho_Chi_Minh" | "Asia/Saigon"
        | "Asia/Phnom_Penh" | "Asia/Vientiane" | "WIB" | "ICT" => fixed(7.0),
        "Asia/Yangon" | "Asia/Rangoon" => fixed(6.5),
        "Asia/Dhaka" => fixed(6.0),
        "Asia/Kathmandu" => fixed(5.75),
        "Asia/Kolkata" | "Asia/Calcutta" | "IST" => fixed(5.5),
        "Asia/Karachi" | "Asia/Tashkent" => fixed(5.0),
        "Asia/Dubai" | "Asia/Muscat" | "Asia/Baku" => fixed(4.0),
        "Asia/Riyadh" | "Asia/Baghdad" | "Asia/Qatar" | "Europe/Istanbul" | "Turkey"
        | "Europe/Moscow" | "Europe/Minsk" | "MSK" | "TRT" => fixed(3.0),
        "Africa/Cairo" | "Africa/Johannesburg" | "Egypt" => fixed(2.0),
        "Africa/Lagos" => fixed(1.0),
        "America/Sao_Paulo"
        | "America/Argentina/Buenos_Aires"
        | "America/Buenos_Aires"
        | "America/Montevideo"
        | "BRT"
        | "ART" => fixed(-3.0),
        "America/Santiago" | "America/Caracas" | "America/La_Paz" => fixed(-4.0),
        "America/Bogota" | "America/Lima" | "America/Panama" | "EST" => fixed(-5.0),
        "America/Mexico_City" | "CST" => fixed(-6.0),
        "America/Phoenix" | "MST" => fixed(-7.0),
        "PST" => fixed(-8.0),
        "Pacific/Honolulu" | "US/Hawaii" | "HST" => fixed(-10.0),
        "EDT" => fixed(-4.0),
        "CDT" => fixed(-5.0),
        "MDT" => fixed(-6.0),
        "PDT" => fixed(-7.0),
        "America/New_York" | "US/Eastern" | "America/Detroit" | "America/Toronto" | "EST5EDT" => {
            Zone::Us(-5 * H)
        }
        "America/Chicago" | "US/Central" | "America/Winnipeg" | "CST6CDT" => Zone::Us(-6 * H),
        "America/Denver" | "US/Mountain" | "America/Edmonton" | "MST7MDT" => Zone::Us(-7 * H),
        "America/Los_Angeles" | "US/Pacific" | "America/Vancouver" | "PST8PDT" => Zone::Us(-8 * H),
        "America/Anchorage" | "US/Alaska" => Zone::Us(-9 * H),
        "Europe/London" | "Europe/Dublin" | "Europe/Lisbon" | "GB" | "WET" => Zone::Eu(0),
        "BST" => fixed(1.0),
        "CEST" => fixed(2.0),
        "Europe/Athens" | "Europe/Helsinki" | "Europe/Kiev" | "Europe/Kyiv"
        | "Europe/Bucharest" | "Europe/Sofia" | "Europe/Riga" | "Europe/Vilnius"
        | "Europe/Tallinn" | "EET" => Zone::Eu(2 * H),
        n if n.starts_with("Europe/") || n == "CET" || n == "MET" => Zone::Eu(H),
        _ => Zone::Fixed(0),
    }
}

/// "+09:00", "+0900", "-5", "GMT+9", "UTC-05:30".
fn offset(n: &str) -> Option<Zone> {
    let s = n
        .strip_prefix("GMT")
        .or_else(|| n.strip_prefix("UTC"))
        .unwrap_or(n);
    let sign = match s.as_bytes().first()? {
        b'+' => 1,
        b'-' => -1,
        _ => return None,
    };
    let digits: String = s[1..].chars().filter(|c| *c != ':').collect();
    if digits.is_empty() || !digits.chars().all(|c| c.is_ascii_digit()) {
        return None;
    }
    let (h, m) = match digits.len() {
        1 | 2 => (digits.parse::<i32>().ok()?, 0),
        3 | 4 => {
            let split = digits.len() - 2;
            (
                digits[..split].parse::<i32>().ok()?,
                digits[split..].parse::<i32>().ok()?,
            )
        }
        _ => return None,
    };
    (h <= 14 && m < 60).then_some(Zone::Fixed(sign * (h * H + m * 60)))
}

fn nth_sunday(year: i32, month: u32, n: u32) -> NaiveDate {
    let first = NaiveDate::from_ymd_opt(year, month, 1).unwrap();
    let to_sun = (7 - first.weekday().num_days_from_sunday()) % 7;
    first + chrono::Duration::days((to_sun + 7 * (n - 1)) as i64)
}

fn last_sunday(year: i32, month: u32) -> NaiveDate {
    let next = if month == 12 {
        NaiveDate::from_ymd_opt(year + 1, 1, 1)
    } else {
        NaiveDate::from_ymd_opt(year, month + 1, 1)
    }
    .unwrap();
    let last = next.pred_opt().unwrap();
    let back = last.weekday().num_days_from_sunday();
    debug_assert!(Weekday::Sun.num_days_from_sunday() == 0);
    last - chrono::Duration::days(back as i64)
}

/// Unix seconds for a wall-clock time in `zone`.
pub fn to_timestamp(local: NaiveDateTime, zone: Zone) -> i64 {
    let at = |d: NaiveDate, h: u32| d.and_hms_opt(h, 0, 0).unwrap();
    let off = match zone {
        Zone::Fixed(o) => o,
        Zone::Us(std) => {
            let y = local.year();
            let start = at(nth_sunday(y, 3, 2), 2);
            let end = at(nth_sunday(y, 11, 1), 2);
            if local >= start && local < end {
                std + H
            } else {
                std
            }
        }
        Zone::Eu(std) => {
            // 01:00 UTC on the switch days, expressed in local standard / summer time.
            let y = local.year();
            let start = at(last_sunday(y, 3), 1) + chrono::Duration::seconds(std as i64);
            let end = at(last_sunday(y, 10), 1) + chrono::Duration::seconds((std + H) as i64);
            if local >= start && local < end {
                std + H
            } else {
                std
            }
        }
    };
    local.and_utc().timestamp() - off as i64
}

#[cfg(test)]
mod tests {
    use super::*;

    fn ts(s: &str, zone: &str) -> i64 {
        to_timestamp(
            NaiveDateTime::parse_from_str(s, "%Y-%m-%d %H:%M").unwrap(),
            lookup(zone),
        )
    }

    #[test]
    fn zones() {
        // 2026-07-01 12:00 UTC = 1782907200
        assert_eq!(ts("2026-07-01 12:00", "UTC"), 1_782_907_200);
        assert_eq!(ts("2026-07-01 21:00", "Asia/Tokyo"), 1_782_907_200);
        assert_eq!(ts("2026-07-01 17:30", "Asia/Kolkata"), 1_782_907_200);
        assert_eq!(ts("2026-07-01 21:00", "+09:00"), 1_782_907_200);
        assert_eq!(ts("2026-07-01 21:00", "GMT+9"), 1_782_907_200);
        assert_eq!(ts("2026-07-01 07:00", "-0500"), 1_782_907_200);
        // Summer: New York is UTC-4, Berlin UTC+2, London UTC+1.
        assert_eq!(ts("2026-07-01 08:00", "America/New_York"), 1_782_907_200);
        assert_eq!(ts("2026-07-01 14:00", "Europe/Berlin"), 1_782_907_200);
        assert_eq!(ts("2026-07-01 13:00", "Europe/London"), 1_782_907_200);
        // Winter: 2026-01-15 12:00 UTC = 1768478400
        assert_eq!(ts("2026-01-15 07:00", "America/New_York"), 1_768_478_400);
        assert_eq!(ts("2026-01-15 13:00", "Europe/Paris"), 1_768_478_400);
        assert_eq!(ts("2026-01-15 12:00", "Nowhere/Unknown"), 1_768_478_400);
        // Transition days: US DST starts 2026-03-08, EU 2026-03-29.
        assert_eq!(
            nth_sunday(2026, 3, 2),
            NaiveDate::from_ymd_opt(2026, 3, 8).unwrap()
        );
        assert_eq!(
            nth_sunday(2026, 11, 1),
            NaiveDate::from_ymd_opt(2026, 11, 1).unwrap()
        );
        assert_eq!(
            last_sunday(2026, 3),
            NaiveDate::from_ymd_opt(2026, 3, 29).unwrap()
        );
        assert_eq!(
            last_sunday(2026, 10),
            NaiveDate::from_ymd_opt(2026, 10, 25).unwrap()
        );
    }
}
