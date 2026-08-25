use crate::exit::Failure;
use crate::item::ItemId;
use crate::repo::Repo;
use std::fs;
use std::path::{Path, PathBuf};

/// One file per consumer under `<root>/.ablage/cursors`, one line: the last acked id.
/// Missing file = nothing acked. Tracked by git, written by `ack`, never committed by the CLI.
pub struct CursorStore {
    pub dir: PathBuf,
}

fn conflicting(consumer: &str) -> Failure {
    Failure::usage(format!(
        "cursor for {consumer} has conflicting acks: two parties used the same consumer name.\n\
         Give each its own consumer name, then keep the higher id in .ablage/cursors/{consumer}."
    ))
}

impl CursorStore {
    /// `<root>/.ablage/cursors`. The directory is created lazily, by `set`.
    pub fn in_repo(repo: &Repo) -> CursorStore {
        CursorStore { dir: repo.root.join(".ablage/cursors") }
    }

    /// Consumer names are file names; keep them boring.
    pub fn validate_name(consumer: &str) -> Result<(), Failure> {
        let ok = !consumer.is_empty()
            && consumer.len() <= 64
            && consumer.chars().all(|c| c.is_ascii_alphanumeric() || c == '_' || c == '-');
        if ok {
            Ok(())
        } else {
            Err(Failure::usage(format!("consumer name must match [A-Za-z0-9_-]{{1,64}}: {consumer:?}")))
        }
    }

    pub fn get(&self, consumer: &str) -> Result<Option<ItemId>, Failure> {
        Self::validate_name(consumer)?;
        match fs::read_to_string(self.dir.join(consumer)) {
            Ok(s) => {
                let line = sole_line(&s).ok_or_else(|| conflicting(consumer))?;
                ItemId::parse(line).map(Some).map_err(Failure::other)
            }
            Err(e) if e.kind() == std::io::ErrorKind::NotFound => Ok(None),
            Err(e) => Err(e.into()),
        }
    }

    pub fn set(&self, consumer: &str, id: &ItemId) -> Result<(), Failure> {
        Self::validate_name(consumer)?;
        fs::create_dir_all(&self.dir)?;
        let path = self.dir.join(consumer);
        let tmp = self.dir.join(format!("{consumer}.tmp"));
        fs::write(&tmp, format!("{id}\n"))?;
        fs::rename(&tmp, &path)?;
        Ok(())
    }

    pub fn list(&self) -> Result<Vec<(String, ItemId)>, Failure> {
        let mut v = Vec::new();
        if !Path::new(&self.dir).is_dir() {
            return Ok(v);
        }
        for entry in fs::read_dir(&self.dir)? {
            let entry = entry?;
            let name = entry.file_name().to_string_lossy().to_string();
            if name.ends_with(".tmp") || Self::validate_name(&name).is_err() {
                continue;
            }
            if let Some(id) = self.get(&name)? {
                v.push((name, id));
            }
        }
        v.sort();
        Ok(v)
    }
}

/// The single non-empty line of a cursor file, or `None` when it carries a merge conflict.
fn sole_line(text: &str) -> Option<&str> {
    if text.lines().any(|l| l.starts_with("<<<<<<<") || l.starts_with("=======") || l.starts_with(">>>>>>>")) {
        return None;
    }
    let mut lines = text.lines().map(str::trim).filter(|l| !l.is_empty());
    let first = lines.next()?;
    if lines.next().is_some() { None } else { Some(first) }
}
