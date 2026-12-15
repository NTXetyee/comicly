use serde::{Deserialize, Serialize};
use std::collections::HashMap;

#[derive(Debug, Clone, Serialize, Deserialize)]
pub enum DefaultValue {
    Data(Vec<u8>),
    Bool(bool),
    Int(i32),
    Float(f32),
    String(String),
    StringArray(Vec<String>),
    Null,
    HashMap(HashMap<String, String>),
}

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum DefaultKind {
    Data,
    Bool,
    Int,
    Float,
    String,
    StringArray,
    Null,
}

impl From<u8> for DefaultKind {
    fn from(value: u8) -> Self {
        match value {
            0 => Self::Data,
            1 => Self::Bool,
            2 => Self::Int,
            3 => Self::Float,
            4 => Self::String,
            5 => Self::StringArray,
            6 => Self::Null,
            _ => panic!("Invalid default kind"),
        }
    }
}

#[derive(Debug, Clone, Default)]
pub struct UserDefaults(HashMap<String, DefaultValue>);

impl UserDefaults {
    pub fn new() -> Self {
        UserDefaults::default()
    }
}

impl UserDefaults {
    pub fn get(&self, key: &str) -> Option<&DefaultValue> {
        self.0.get(key)
    }

    pub fn set(&mut self, key: String, value: DefaultValue) {
        if let DefaultValue::HashMap(map) = value {
            // write the keys and values as separate arrays
            let (keys, values): (Vec<_>, Vec<_>) = map.into_iter().unzip();
            self.0
                .insert(format!("{}.keys", key), DefaultValue::StringArray(keys));
            self.0
                .insert(format!("{}.values", key), DefaultValue::StringArray(values));
        } else {
            self.0.insert(key, value);
        }
    }
}

/// Seeds defaults from a package's settings.json (`key` + `default` on any setting, nested
/// under `items`), the way Aidoku registers setting defaults.
pub fn seed_from_settings(defaults: &mut UserDefaults, json: &[u8]) {
    fn walk(d: &mut UserDefaults, v: &serde_json::Value) {
        match v {
            serde_json::Value::Array(items) => items.iter().for_each(|i| walk(d, i)),
            serde_json::Value::Object(o) => {
                if let (Some(key), Some(def)) =
                    (o.get("key").and_then(|k| k.as_str()), o.get("default"))
                {
                    let value = match def {
                        serde_json::Value::Bool(b) => Some(DefaultValue::Bool(*b)),
                        serde_json::Value::Number(n)
                            if n.is_i64()
                                && o.get("type").and_then(|t| t.as_str()) != Some("stepper") =>
                        {
                            Some(DefaultValue::Int(n.as_i64().unwrap_or(0) as i32))
                        }
                        serde_json::Value::Number(n) => {
                            Some(DefaultValue::Float(n.as_f64().unwrap_or(0.0) as f32))
                        }
                        serde_json::Value::String(s) => Some(DefaultValue::String(s.clone())),
                        serde_json::Value::Array(a) => Some(DefaultValue::StringArray(
                            a.iter()
                                .filter_map(|x| x.as_str().map(String::from))
                                .collect(),
                        )),
                        _ => None,
                    };
                    if let Some(value) = value {
                        d.set(key.to_string(), value);
                    }
                }
                if let Some(items) = o.get("items") {
                    walk(d, items);
                }
            }
            _ => {}
        }
    }
    if let Ok(v) = serde_json::from_slice::<serde_json::Value>(json) {
        walk(defaults, &v);
    }
}
