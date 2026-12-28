use super::html::{HtmlDocument, HtmlElement, HtmlElementList, HtmlNode};
use super::net_types::NetRequest;
use super::Rid;
use serde::Serialize;
use std::collections::HashMap;

pub enum StoreItem {
    String(String),
    Request(Box<NetRequest>),
    HtmlDocument(HtmlDocument),
    HtmlElement(HtmlElement),
    HtmlNode(HtmlNode),
    HtmlNodeList(Vec<HtmlNode>),
    HtmlElementList(HtmlElementList),
    Encoded(Vec<u8>),
    JsContext(super::js::JsContext),
}

impl StoreItem {
    pub fn as_request(&mut self) -> Option<&mut NetRequest> {
        if let StoreItem::Request(r) = self {
            Some(r)
        } else {
            None
        }
    }

    pub fn as_html_document(&mut self) -> Option<&mut HtmlDocument> {
        if let StoreItem::HtmlDocument(h) = self {
            Some(h)
        } else {
            None
        }
    }

    pub fn as_html_node(&mut self) -> Option<&mut HtmlNode> {
        if let StoreItem::HtmlNode(h) = self {
            Some(h)
        } else if let StoreItem::HtmlElement(h) = self {
            Some(&mut h.0)
        } else {
            None
        }
    }

    pub fn as_html_element(&mut self) -> Option<&mut HtmlElement> {
        if let StoreItem::HtmlElement(h) = self {
            Some(h)
        } else {
            None
        }
    }

    pub fn as_html_element_list(&mut self) -> Option<&mut HtmlElementList> {
        if let StoreItem::HtmlElementList(h) = self {
            Some(h)
        } else {
            None
        }
    }

    pub fn as_encoded(&self) -> Option<&[u8]> {
        if let StoreItem::Encoded(data) = self {
            Some(data)
        } else if let StoreItem::String(s) = self {
            Some(s.as_bytes())
        } else {
            None
        }
    }
}

pub struct GlobalStore {
    pointer: Rid,
    storage: HashMap<i32, StoreItem>,
}

// SAFETY: HTML items share their tree through `Rc`. Every `Rc` clone lives inside this one
// store (host functions only move them between its items, never out of it), and the store is
// only used under its `WasmSource`'s mutex, so no two threads ever touch the same counts.
unsafe impl Send for GlobalStore {}

impl GlobalStore {
    pub fn new() -> Self {
        GlobalStore {
            pointer: 1,
            storage: HashMap::new(),
        }
    }

    pub fn store(&mut self, item: StoreItem) -> Rid {
        let rid = self.pointer;
        self.storage.insert(rid, item);
        self.pointer += 1;
        rid
    }

    pub fn store_encoded<T: Serialize>(&mut self, item: &T) -> Result<i32, postcard::Error> {
        let encoded = postcard::to_allocvec(item)?;
        Ok(self.store(StoreItem::Encoded(encoded)))
    }

    pub fn get(&self, rid: Rid) -> Option<&StoreItem> {
        self.storage.get(&rid)
    }

    pub fn get_mut(&mut self, rid: Rid) -> Option<&mut StoreItem> {
        self.storage.get_mut(&rid)
    }

    /// Drops everything a call left behind, except JavaScript contexts: sources start one, load their code into it
    /// (some 300 KB) and use it in later calls. One that starts another every time keeps the newest few.
    pub fn end_call(&mut self) {
        const KEPT: usize = 4;
        self.storage
            .retain(|_, item| matches!(item, StoreItem::JsContext(_)));
        let mut contexts: Vec<Rid> = self.storage.keys().copied().collect();
        contexts.sort_unstable();
        for old in contexts.iter().rev().skip(KEPT) {
            self.storage.remove(old);
        }
        if self.storage.is_empty() {
            self.pointer = 1;
        }
    }

    pub fn remove(&mut self, rid: Rid) {
        self.storage.remove(&rid);
        if self.storage.is_empty() {
            self.pointer = 1;
        }
    }
}

impl Default for GlobalStore {
    fn default() -> Self {
        GlobalStore::new()
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::runtime::js::JsContext;

    #[test]
    fn only_the_newest_javascript_contexts_outlive_a_call() {
        let mut store = GlobalStore::new();
        store.store(StoreItem::String("gone after the call".into()));
        store.end_call();
        // Nothing left: numbers start again, as before.
        assert_eq!(store.store(StoreItem::String("a".into())), 1);
        let js: Vec<Rid> = (0..6)
            .map(|_| store.store(StoreItem::JsContext(JsContext::new().unwrap())))
            .collect();
        store.end_call();
        assert!(store.get(1).is_none());
        assert!(store.get(js[0]).is_none() && store.get(js[1]).is_none());
        assert!(js[2..].iter().all(|r| store.get(*r).is_some()));
        // A new item never takes the number of a context that is still there.
        assert!(!js.contains(&store.store(StoreItem::String("b".into()))));
        store.remove(js[5]);
        assert!(store.get(js[5]).is_none());
    }
}
