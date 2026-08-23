use crate::exit::Failure;
use crate::git::Git;
use crate::item::{Item, ItemId};
use std::fs;
use std::path::{Path, PathBuf};

/// The local clone of the ablage repository.
pub struct Repo {
    pub root: PathBuf,
    pub git: Git,
}

impl Repo {
    /// `--repo` → `$ABLAGE_DIR` → `~/ablage`. Must be a git working tree.
    pub fn open(explicit: Option<PathBuf>) -> Result<Repo, Failure> {
        let root = explicit
            .or_else(|| std::env::var_os("ABLAGE_DIR").map(PathBuf::from))
            .or_else(|| std::env::var_os("HOME").map(|h| PathBuf::from(h).join("ablage")))
            .ok_or_else(|| Failure::usage("no repository: pass --repo, set ABLAGE_DIR, or have a HOME"))?;
        if !root.join(".git").exists() {
            return Err(Failure::usage(format!(
                "{} is not a git working tree; clone the ablage repository there or pass --repo",
                root.display()
            )));
        }
        Ok(Repo { git: Git::new(&root), root })
    }

    pub fn item_dir(&self, id: &ItemId) -> PathBuf {
        self.root.join(id.relative_dir())
    }

    /// Every id under `items/*/*/*/item.json`, sorted (= arrival order).
    pub fn list_ids(&self) -> Result<Vec<ItemId>, Failure> {
        let mut ids = Vec::new();
        let items = self.root.join("items");
        if !items.is_dir() {
            return Ok(ids);
        }
        for year in dirs(&items)? {
            for month in dirs(&year)? {
                for item in dirs(&month)? {
                    if item.join("item.json").is_file() {
                        let name = item.file_name().unwrap().to_string_lossy();
                        if let Ok(id) = ItemId::parse(&name) {
                            ids.push(id);
                        }
                    }
                }
            }
        }
        ids.sort();
        Ok(ids)
    }

    pub fn read_item(&self, id: &ItemId) -> Result<Item, Failure> {
        let path = self.item_dir(id).join("item.json");
        let text = fs::read_to_string(&path)
            .map_err(|_| Failure::not_found(format!("no item {id} ({} missing)", path.display())))?;
        Item::from_json(&text).map_err(Failure::other)
    }

    /// Writes `item.json` and `files/<name>` (names already final). Fails if the directory exists.
    pub fn write_item(&self, item: &Item, files: &[(String, Vec<u8>)]) -> Result<(), Failure> {
        let dir = self.item_dir(&item.id);
        if dir.exists() {
            return Err(Failure::usage(format!("item directory already exists: {}", dir.display())));
        }
        fs::create_dir_all(&dir)?;
        fs::write(dir.join("item.json"), item.to_json())?;
        if !files.is_empty() {
            let files_dir = dir.join("files");
            fs::create_dir(&files_dir)?;
            for (name, bytes) in files {
                fs::write(files_dir.join(name), bytes)?;
            }
        }
        Ok(())
    }

    /// `git add <item dir> && git commit`; returns the new commit sha.
    pub fn commit_item(&self, item: &Item, first_file: Option<&str>) -> Result<String, Failure> {
        let rel = item.id.relative_dir();
        let rel = rel.to_str().expect("ascii path");
        self.git.run(&["add", "--", rel])?;
        self.git.run(&["commit", "-q", "-m", &item.commit_subject(first_file), "--", rel])?;
        self.git.run(&["rev-parse", "HEAD"])
    }
}

fn dirs(parent: &Path) -> Result<Vec<PathBuf>, Failure> {
    let mut v: Vec<PathBuf> = fs::read_dir(parent)?
        .filter_map(|e| e.ok().map(|e| e.path()))
        .filter(|p| p.is_dir())
        .collect();
    v.sort();
    Ok(v)
}

#[derive(Debug, serde::Serialize)]
pub struct FileEntry {
    pub name: String,
    pub path: PathBuf,
    pub size: u64,
    pub blob: String,
}

impl Repo {
    /// Files of an item as committed at HEAD: `git ls-tree -l` gives size and blob id for free.
    pub fn list_files(&self, id: &ItemId) -> Result<Vec<FileEntry>, Failure> {
        let rel = id.relative_dir().join("files");
        let rel = rel.to_str().expect("ascii path").to_string();
        let abs_dir = self.root.join(&rel);
        if !abs_dir.is_dir() {
            return Ok(Vec::new());
        }
        // Lines: `100644 blob <sha> <size>\t<path>`
        let out = self.git.run(&["ls-tree", "-l", "HEAD", "--", &format!("{rel}/")])?;
        let mut entries = Vec::new();
        for line in out.lines() {
            let (meta, path) = match line.split_once('\t') {
                Some(x) => x,
                None => continue,
            };
            let cols: Vec<&str> = meta.split_whitespace().collect();
            if cols.len() != 4 || cols[1] != "blob" {
                continue;
            }
            let name = path.rsplit('/').next().unwrap_or(path).to_string();
            entries.push(FileEntry {
                path: self.root.join(path),
                name,
                size: cols[3].parse().unwrap_or(0),
                blob: cols[2].to_string(),
            });
        }
        entries.sort_by(|a, b| a.name.cmp(&b.name));
        Ok(entries)
    }
}
