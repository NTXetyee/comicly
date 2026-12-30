//! v2: which language a title is in, for the label the platforms show on it.
//!
//! A source in one language settles it. A title of a source with several (or none given, like the
//! reader's own files) takes the language of its chapters, when they all agree.

use crate::db::Db;
use crate::source::{self, files};
use crate::{Core, CoreError};
use std::collections::{BTreeSet, HashMap};

/// A title whose own language is known although its source has several.
#[derive(Debug, Clone, PartialEq, uniffi::Record)]
pub struct TitleLanguage {
    pub source_id: String,
    pub key: String,
    /// Language code: "tr", "en", "pt".
    pub lang: String,
}

/// Everything needed to label titles without asking again for each one.
#[derive(Debug, Clone, PartialEq, uniffi::Record)]
pub struct TitleLanguages {
    /// By source id: a language code, or "multi" for a source with several. A source that isn't
    /// here has no known language.
    pub sources: HashMap<String, String>,
    /// These go before the source's language.
    pub titles: Vec<TitleLanguage>,
}

/// "pt-BR", "pt_br" → "pt"; None when it isn't a language code.
fn code(lang: &str) -> Option<String> {
    let c = lang.split(['-', '_']).next()?.trim().to_lowercase();
    ((2..=3).contains(&c.len()) && c.chars().all(|c| c.is_ascii_lowercase())).then_some(c)
}

/// The language of a source: the one it gives, else the one its id starts with ("tr.example").
fn of_source(id: &str, languages: &[String]) -> Option<String> {
    let mut codes: BTreeSet<String> = languages.iter().filter_map(|l| code(l)).collect();
    if codes.len() > 1 || languages.iter().any(|l| l == "multi" || l == "all") {
        return Some("multi".into());
    }
    if let Some(one) = codes.pop_first() {
        return Some(one);
    }
    match id.split_once('.')?.0 {
        "multi" | "all" => Some("multi".into()),
        // Three letters could be anything ("com.example").
        p if p.len() == 2 => code(p),
        _ => None,
    }
}

fn title_languages(db: &Db) -> Result<TitleLanguages, CoreError> {
    let mut sources = HashMap::new();
    let mut add = |m: &source::SourceManifest| {
        if m.id != files::ID {
            if let Some(l) = of_source(&m.id, &m.languages) {
                sources.insert(m.id.clone(), l);
            }
        }
    };
    db.list_entries()?
        .iter()
        .for_each(|(_, e)| add(&e.manifest));
    // What is installed counts more than what a list says.
    db.installed()?.iter().for_each(|r| add(&r.manifest));

    let used: Vec<String> = db
        .conn
        .prepare("SELECT DISTINCT source_id FROM title")?
        .query_map([], |r| r.get(0))?
        .collect::<Result<_, _>>()?;
    let mut titles = Vec::new();
    let mut st = db.conn.prepare(
        "SELECT t.source_key, GROUP_CONCAT(DISTINCT c.lang) FROM title t
         JOIN chapter c ON c.title_id = t.id
         WHERE t.source_id = ?1 AND c.lang <> '' GROUP BY t.id",
    )?;
    for id in used {
        if !sources.contains_key(&id) && id != files::ID {
            // Uninstalled, or from another app.
            if let Some(l) = of_source(&id, &[]) {
                sources.insert(id.clone(), l);
            }
        }
        if sources.get(&id).is_some_and(|l| l != "multi") {
            continue;
        }
        let rows = st.query_map([&id], |r| {
            Ok((r.get::<_, String>(0)?, r.get::<_, String>(1)?))
        })?;
        for row in rows {
            let (key, langs) = row?;
            let codes: BTreeSet<Option<String>> = langs.split(',').map(code).collect();
            if let [Some(lang)] = codes.into_iter().collect::<Vec<_>>().as_slice() {
                titles.push(TitleLanguage {
                    source_id: id.clone(),
                    key,
                    lang: lang.clone(),
                });
            }
        }
    }
    Ok(TitleLanguages { sources, titles })
}

#[uniffi::export]
impl Core {
    /// The languages to label titles with. Ask again after `SourcesChanged` and `LibraryChanged`.
    pub fn title_languages(&self) -> Result<TitleLanguages, CoreError> {
        title_languages(&self.db.lock().unwrap())
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn knows_the_language_of_sources_and_titles() {
        let list = |l: &[&str]| l.iter().map(|s| s.to_string()).collect::<Vec<_>>();
        assert_eq!(
            of_source("x", &list(&["pt-BR", "pt"])).as_deref(),
            Some("pt")
        );
        assert_eq!(
            of_source("x", &list(&["en", "tr"])).as_deref(),
            Some("multi")
        );
        assert_eq!(of_source("tr.example", &[]).as_deref(), Some("tr"));
        assert_eq!(of_source("multi.example", &[]).as_deref(), Some("multi"));
        assert_eq!(of_source("com.example", &[]), None);
        assert_eq!(of_source("8463728", &[]), None);

        let core = Core::in_memory().unwrap();
        {
            let db = core.db.lock().unwrap();
            db.conn
                .execute_batch(
                    "INSERT INTO title (id, source_id, source_key, name) VALUES
                        (101, 'multi.a', 'one', 'One'), (102, 'multi.a', 'two', 'Two'),
                        (103, 'multi.a', 'none', 'None'), (104, 'tr.gone', 'x', 'X'),
                        (105, 'comicly.files', 'mine', 'Mine');
                     INSERT INTO chapter (title_id, key, sort, lang) VALUES
                        (101, 'a', 0, 'tr'), (101, 'b', 1, 'tr'), (102, 'a', 0, 'tr'), (102, 'b', 1, 'en'),
                        (103, 'a', 0, NULL), (104, 'a', 0, 'en'), (105, 'a', 0, 'en-US');",
                )
                .unwrap();
        }
        let l = core.title_languages().unwrap();
        assert_eq!(l.sources["comicly.demo"], "en");
        assert_eq!(l.sources["multi.a"], "multi");
        assert_eq!(l.sources["tr.gone"], "tr");
        assert!(!l.sources.contains_key("comicly.files"));
        let mut titles: Vec<_> = l
            .titles
            .iter()
            .map(|t| (t.key.as_str(), t.lang.as_str()))
            .collect();
        titles.sort_unstable();
        assert_eq!(titles, [("mine", "en"), ("one", "tr")]);
    }
}
