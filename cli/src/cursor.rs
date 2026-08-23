use crate::exit::Failure;
use crate::item::ItemId;
use std::fs;
use std::path::PathBuf;

/// One file per consumer, one line: the last acked id. Missing file = nothing acked.
pub struct CursorStore {
    pub dir: PathBuf,
}

impl CursorStore {
    /// `$ABLAGE_STATE_DIR` → `$XDG_STATE_HOME/ablage/cursors` → `~/.local/state/ablage/cursors`.
    pub fn open() -> Result<CursorStore, Failure> {
        let dir = std::env::var_os("ABLAGE_STATE_DIR")
            .map(PathBuf::from)
            .or_else(|| std::env::var_os("XDG_STATE_HOME").map(|x| PathBuf::from(x).join("ablage/cursors")))
            .or_else(|| std::env::var_os("HOME").map(|h| PathBuf::from(h).join(".local/state/ablage/cursors")))
            .ok_or_else(|| Failure::usage("no cursor directory: set ABLAGE_STATE_DIR or XDG_STATE_HOME"))?;
        fs::create_dir_all(&dir)?;
        Ok(CursorStore { dir })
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
            Ok(s) => ItemId::parse(s.trim()).map(Some).map_err(Failure::other),
            Err(e) if e.kind() == std::io::ErrorKind::NotFound => Ok(None),
            Err(e) => Err(e.into()),
        }
    }

    pub fn set(&self, consumer: &str, id: &ItemId) -> Result<(), Failure> {
        Self::validate_name(consumer)?;
        let path = self.dir.join(consumer);
        let tmp = self.dir.join(format!("{consumer}.tmp"));
        fs::write(&tmp, format!("{id}\n"))?;
        fs::rename(&tmp, &path)?;
        Ok(())
    }

    pub fn list(&self) -> Result<Vec<(String, ItemId)>, Failure> {
        let mut v = Vec::new();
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
