//! M2 reader logic that needs no database: chapter order, neighbours, labels.

use crate::{AdjacentChapters, Chapter, ChapterProgress, ResumePoint};

/// Reading order: sources list chapters newest first, so reading order is the reverse.
pub fn reading_order(chapters: &[Chapter]) -> Vec<&Chapter> {
    chapters.iter().rev().collect()
}

fn same_number(a: &Chapter, b: &Chapter) -> bool {
    match (a.number, b.number) {
        (Some(x), Some(y)) => (x - y).abs() < 1e-4,
        _ => false,
    }
}

/// Picks among chapters that share the first candidate's number, preferring `scanlators`.
fn pick<'a>(candidates: &[&'a Chapter], scanlators: &[String]) -> Option<&'a Chapter> {
    let first = *candidates.first()?;
    let group: Vec<&Chapter> = candidates
        .iter()
        .copied()
        .take_while(|c| std::ptr::eq(*c, first) || same_number(c, first))
        .collect();
    group
        .iter()
        .copied()
        .find(|c| !scanlators.is_empty() && c.scanlators == scanlators)
        .or(Some(first))
}

/// Previous and next chapter in reading order, skipping other versions of the current number.
pub fn adjacent(chapters: &[Chapter], current_key: &str) -> AdjacentChapters {
    let order = reading_order(chapters);
    let Some(i) = order.iter().position(|c| c.key == current_key) else {
        return AdjacentChapters {
            previous: None,
            next: None,
        };
    };
    let cur = order[i];
    let after: Vec<&Chapter> = order[i + 1..]
        .iter()
        .copied()
        .filter(|c| !same_number(c, cur))
        .collect();
    let before: Vec<&Chapter> = order[..i]
        .iter()
        .rev()
        .copied()
        .filter(|c| !same_number(c, cur))
        .collect();
    AdjacentChapters {
        previous: pick(&before, &cur.scanlators).cloned(),
        next: pick(&after, &cur.scanlators).cloned(),
    }
}

/// Resume point: the chapter in progress most recently (unless finished), else the first unread
/// chapter after the last read one, else the first chapter.
pub fn resume(chapters: &[Chapter], progress: &[ChapterProgress]) -> Option<ResumePoint> {
    let order = reading_order(chapters);
    let first = (*order.first()?).clone();
    let by_key = |k: &str| progress.iter().find(|p| p.chapter_key == k);
    // progress is newest first
    if let Some(p) = progress.iter().find(|p| !p.read && p.page > 0) {
        if let Some(c) = order.iter().find(|c| c.key == p.chapter_key) {
            return Some(ResumePoint {
                chapter: (*c).clone(),
                page: p.page,
                started: true,
            });
        }
    }
    let last_read = order
        .iter()
        .rposition(|c| by_key(&c.key).is_some_and(|p| p.read));
    match last_read {
        None => Some(ResumePoint {
            chapter: first,
            page: 0,
            started: progress.iter().any(|p| p.page > 0),
        }),
        Some(i) => {
            let read_number = order[i].number;
            let next = order[i + 1..]
                .iter()
                .find(|c| {
                    !by_key(&c.key).is_some_and(|p| p.read)
                        && !(read_number.is_some() && c.number == read_number)
                })
                .copied()
                .unwrap_or(order[i]);
            Some(ResumePoint {
                chapter: next.clone(),
                page: 0,
                started: true,
            })
        }
    }
}

pub(crate) fn num(f: f32) -> String {
    if f.fract() == 0.0 {
        format!("{}", f as i64)
    } else {
        format!("{f}")
    }
}

/// A short label for History: "Vol. 2 Ch. 12", "Ch. 12", or the chapter title.
pub fn label(c: &Chapter) -> String {
    let mut parts = Vec::new();
    if let Some(v) = c.volume {
        parts.push(format!("Vol. {}", num(v)));
    }
    if let Some(n) = c.number {
        parts.push(format!("Ch. {}", num(n)));
    }
    if parts.is_empty() {
        c.title.clone().unwrap_or_else(|| "Chapter".into())
    } else {
        parts.join(" ")
    }
}

#[cfg(test)]
pub(crate) fn ch(key: &str, number: Option<f32>, scan: &str) -> Chapter {
    Chapter {
        key: key.into(),
        title: None,
        number,
        volume: None,
        date_uploaded: None,
        scanlators: if scan.is_empty() {
            vec![]
        } else {
            vec![scan.into()]
        },
        lang: None,
        url: None,
        thumbnail: None,
        locked: false,
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn neighbours_skip_duplicates_and_prefer_scanlator() {
        // Source order: newest first.
        let list = vec![
            ch("3a", Some(3.0), "A"),
            ch("3b", Some(3.0), "B"),
            ch("2b", Some(2.0), "B"),
            ch("2a", Some(2.0), "A"),
            ch("1a", Some(1.0), "A"),
        ];
        let a = adjacent(&list, "2b");
        assert_eq!(a.next.unwrap().key, "3b");
        assert_eq!(a.previous.unwrap().key, "1a");
        let a = adjacent(&list, "2a");
        assert_eq!(a.next.unwrap().key, "3a");
        let a = adjacent(&list, "3a");
        assert!(a.next.is_none());
        assert_eq!(a.previous.unwrap().key, "2a");
        let a = adjacent(&list, "1a");
        assert!(a.previous.is_none());
        assert_eq!(a.next.unwrap().key, "2a");
        assert!(adjacent(&list, "zz").next.is_none());
        // No numbers: list order.
        let plain = vec![ch("c", None, ""), ch("b", None, ""), ch("a", None, "")];
        let a = adjacent(&plain, "b");
        assert_eq!(a.next.unwrap().key, "c");
        assert_eq!(a.previous.unwrap().key, "a");
    }

    fn prog(key: &str, read: bool, page: u32, at: i64) -> ChapterProgress {
        ChapterProgress {
            chapter_key: key.into(),
            read,
            page,
            page_count: Some(20),
            updated_at: at,
        }
    }

    #[test]
    fn resume_points() {
        let list = vec![
            ch("3", Some(3.0), ""),
            ch("2", Some(2.0), ""),
            ch("1", Some(1.0), ""),
        ];
        let r = resume(&list, &[]).unwrap();
        assert_eq!((r.chapter.key.as_str(), r.page, r.started), ("1", 0, false));
        let r = resume(&list, &[prog("1", true, 19, 1)]).unwrap();
        assert_eq!((r.chapter.key.as_str(), r.page), ("2", 0));
        let r = resume(&list, &[prog("2", false, 7, 2), prog("1", true, 19, 1)]).unwrap();
        assert_eq!((r.chapter.key.as_str(), r.page), ("2", 7));
        // Everything read: stay on the last one.
        let all: Vec<_> = ["3", "2", "1"]
            .iter()
            .map(|k| prog(k, true, 19, 1))
            .collect();
        assert_eq!(resume(&list, &all).unwrap().chapter.key, "3");
        assert!(resume(&[], &[]).is_none());
    }

    #[test]
    fn labels() {
        let mut c = ch("x", Some(12.0), "");
        assert_eq!(label(&c), "Ch. 12");
        c.volume = Some(2.0);
        c.number = Some(12.5);
        assert_eq!(label(&c), "Vol. 2 Ch. 12.5");
        let mut t = ch("y", None, "");
        t.title = Some("Prologue".into());
        assert_eq!(label(&t), "Prologue");
    }
}
