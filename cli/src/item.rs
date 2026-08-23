use anyhow::{bail, Context, Result};
use chrono::{DateTime, NaiveDateTime, Utc};
use rand::Rng;
use serde::{Deserialize, Serialize};
use std::path::PathBuf;

/// `<UTC yyyyMMdd'T'HHmmss'Z'>-<4 lowercase hex>`. Lexical order is arrival order.
#[derive(Clone, Debug, PartialEq, Eq, PartialOrd, Ord, Hash, Serialize, Deserialize)]
#[serde(transparent)]
pub struct ItemId(String);

const STAMP_LEN: usize = 16; // 20260821T141503Z
const ID_LEN: usize = STAMP_LEN + 1 + 4;

impl ItemId {
    pub fn generate(now: DateTime<Utc>) -> ItemId {
        let suffix: u16 = rand::rng().random();
        ItemId(format!("{}-{:04x}", now.format("%Y%m%dT%H%M%SZ"), suffix))
    }

    pub fn parse(s: &str) -> Result<ItemId> {
        if s.len() != ID_LEN || s.as_bytes()[STAMP_LEN] != b'-' {
            bail!("not an item id: {s:?}");
        }
        let hex = &s[STAMP_LEN + 1..];
        if !hex.chars().all(|c| c.is_ascii_digit() || ('a'..='f').contains(&c)) {
            bail!("not an item id (suffix must be 4 lowercase hex chars): {s:?}");
        }
        NaiveDateTime::parse_from_str(&s[..STAMP_LEN], "%Y%m%dT%H%M%SZ")
            .with_context(|| format!("not an item id (bad timestamp): {s:?}"))?;
        Ok(ItemId(s.to_string()))
    }

    pub fn as_str(&self) -> &str {
        &self.0
    }

    pub fn created_at(&self) -> DateTime<Utc> {
        NaiveDateTime::parse_from_str(&self.0[..STAMP_LEN], "%Y%m%dT%H%M%SZ")
            .expect("validated in parse/generate")
            .and_utc()
    }

    /// `items/YYYY/MM/<id>` — the shard is derived from the id.
    pub fn relative_dir(&self) -> PathBuf {
        PathBuf::from("items")
            .join(&self.0[..4])
            .join(&self.0[4..6])
            .join(&self.0)
    }
}

impl std::fmt::Display for ItemId {
    fn fmt(&self, f: &mut std::fmt::Formatter<'_>) -> std::fmt::Result {
        f.write_str(&self.0)
    }
}

/// `item.json`. Field order here IS the contract's key order.
#[derive(Clone, Debug, PartialEq, Eq, Serialize, Deserialize)]
pub struct Item {
    pub id: ItemId,
    pub created_at: String,
    pub source: String,
    pub title: Option<String>,
    pub url: Option<String>,
    pub text: Option<String>,
    pub comment: Option<String>,
    pub tags: Vec<String>,
}

impl Item {
    pub fn new(
        id: ItemId,
        source: String,
        title: Option<String>,
        url: Option<String>,
        text: Option<String>,
        comment: Option<String>,
    ) -> Item {
        let url = url.or_else(|| text.as_deref().and_then(first_url));
        let created_at = id.created_at().format("%Y-%m-%dT%H:%M:%SZ").to_string();
        Item { id, created_at, source, title, url, text, comment, tags: Vec::new() }
    }

    /// Exact contract bytes: two-space indent, key order as declared, trailing newline.
    pub fn to_json(&self) -> String {
        let mut s = serde_json::to_string_pretty(self).expect("Item always serialises");
        s.push('\n');
        s
    }

    pub fn from_json(s: &str) -> Result<Item> {
        serde_json::from_str(s).context("item.json does not parse")
    }

    /// A title alone is not content.
    pub fn is_valid(&self, has_files: bool) -> bool {
        has_files || self.text.is_some() || self.url.is_some() || self.comment.is_some()
    }

    /// `ablage: <id> <first 60 chars of comment, else url, else first file name>`.
    /// Newlines become spaces; trailing whitespace is trimmed; no detail → no trailing space.
    pub fn commit_subject(&self, first_file: Option<&str>) -> String {
        let detail = self
            .comment
            .as_deref()
            .or(self.url.as_deref())
            .or(first_file)
            .map(|d| d.replace(['\n', '\r'], " "))
            .map(|d| d.chars().take(60).collect::<String>().trim_end().to_string())
            .filter(|d| !d.is_empty());
        match detail {
            Some(d) => format!("ablage: {} {}", self.id, d),
            None => format!("ablage: {}", self.id),
        }
    }
}

/// First whitespace-separated token that starts with `http://` or `https://`,
/// with enclosing punctuation stripped. Deliberately not a URL parser.
pub fn first_url(text: &str) -> Option<String> {
    const LEADING: &[char] = &['(', '<', '[', '{', '"', '\''];
    const TRAILING: &[char] = &['.', ',', ';', ':', '!', '?', ')', ']', '}', '>', '"', '\''];
    text.split_whitespace()
        .map(|tok| tok.trim_start_matches(LEADING))
        .find(|tok| tok.starts_with("http://") || tok.starts_with("https://"))
        .map(|tok| tok.trim_end_matches(TRAILING).to_string())
        .filter(|u| u.len() > "https://".len())
}
