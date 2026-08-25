#![allow(dead_code)]
use std::fs;
use std::path::{Path, PathBuf};
use std::process::{Command, Output};

pub struct Sandbox {
    pub tmp: PathBuf,
    pub remote: PathBuf, // bare
    pub clone: PathBuf,  // working clone the CLI operates on
}

fn git(cwd: &Path, args: &[&str]) -> String {
    let out = Command::new("git")
        .args(args)
        .current_dir(cwd)
        .env("GIT_AUTHOR_NAME", "Test")
        .env("GIT_AUTHOR_EMAIL", "test@example.invalid")
        .env("GIT_COMMITTER_NAME", "Test")
        .env("GIT_COMMITTER_EMAIL", "test@example.invalid")
        .output()
        .expect("git runs");
    assert!(out.status.success(), "git {args:?} failed: {}", String::from_utf8_lossy(&out.stderr));
    String::from_utf8(out.stdout).unwrap().trim().to_string()
}

impl Sandbox {
    /// A bare remote whose `main` has one empty commit and a marked clone of it.
    pub fn new(tag: &str) -> Sandbox {
        let tmp = std::env::temp_dir().join(format!("ablage-test-{tag}-{}", std::process::id()));
        let _ = fs::remove_dir_all(&tmp);
        fs::create_dir_all(&tmp).unwrap();
        let remote = tmp.join("remote.git");
        git(&tmp, &["init", "--bare", "-b", "main", remote.to_str().unwrap()]);
        let seed = tmp.join("seed");
        git(&tmp, &["clone", "-q", remote.to_str().unwrap(), seed.to_str().unwrap()]);
        git(&seed, &["commit", "-q", "--allow-empty", "-m", "init"]);
        git(&seed, &["push", "-q", "origin", "main"]);
        let clone = tmp.join("clone");
        git(&tmp, &["clone", "-q", remote.to_str().unwrap(), clone.to_str().unwrap()]);
        let sb = Sandbox { tmp, remote, clone };
        // The clone becomes an ablage repository the way a user makes one.
        let out = sb.run_in(&sb.clone, &["init"]);
        assert!(out.status.success(), "ablage init failed: {}", String::from_utf8_lossy(&out.stderr));
        sb
    }

    /// The binary, run in `dir` — the CLI discovers the repository from its cwd.
    pub fn ablage_in(&self, dir: &Path) -> Command {
        let mut c = Command::new(env!("CARGO_BIN_EXE_ablage"));
        c.current_dir(dir)
            .env("GIT_AUTHOR_NAME", "Test")
            .env("GIT_AUTHOR_EMAIL", "test@example.invalid")
            .env("GIT_COMMITTER_NAME", "Test")
            .env("GIT_COMMITTER_EMAIL", "test@example.invalid")
            .env_remove("HOME"); // no hidden default repository in tests
        c
    }

    pub fn ablage(&self) -> Command {
        self.ablage_in(&self.clone)
    }

    pub fn run(&self, args: &[&str]) -> Output {
        self.ablage().args(args).output().expect("ablage runs")
    }

    pub fn run_in(&self, dir: &Path, args: &[&str]) -> Output {
        self.ablage_in(dir).args(args).output().expect("ablage runs")
    }

    /// The repository root as the CLI resolves it (canonical).
    pub fn root(&self) -> PathBuf {
        self.clone.canonicalize().unwrap()
    }

    /// A directory inside the sandbox, created.
    pub fn dir(&self, name: &str) -> PathBuf {
        let p = self.tmp.join(name);
        fs::create_dir_all(&p).unwrap();
        p
    }

    pub fn ok(&self, args: &[&str]) -> String {
        let out = self.run(args);
        assert!(out.status.success(), "ablage {args:?} failed:\n{}", String::from_utf8_lossy(&out.stderr));
        String::from_utf8(out.stdout).unwrap()
    }

    /// `.ablage/cursors/<consumer>` in the working clone.
    pub fn cursor_path(&self, consumer: &str) -> PathBuf {
        self.clone.join(".ablage/cursors").join(consumer)
    }

    /// Write a cursor file verbatim, creating the directory.
    pub fn write_cursor(&self, consumer: &str, contents: &str) {
        let path = self.cursor_path(consumer);
        fs::create_dir_all(path.parent().unwrap()).unwrap();
        fs::write(path, contents).unwrap();
    }

    pub fn git_remote(&self, args: &[&str]) -> String {
        git(&self.remote, args)
    }

    pub fn git_clone(&self, args: &[&str]) -> String {
        git(&self.clone, args)
    }

    /// git in any directory of the sandbox, with the test identity.
    pub fn git_in(&self, dir: &Path, args: &[&str]) -> String {
        git(dir, args)
    }

    /// A directory with an ablage repository in it: `ablage init`, no commits yet.
    pub fn init_repo(&self, name: &str) -> PathBuf {
        let dir = self.dir(name);
        let out = self.run_in(&dir, &["init"]);
        assert!(out.status.success(), "ablage init failed: {}", String::from_utf8_lossy(&out.stderr));
        dir
    }

    /// A fresh clone of the remote, for asserting what was pushed.
    pub fn fresh_clone(&self, name: &str) -> PathBuf {
        let dir = self.tmp.join(name);
        git(&self.tmp, &["clone", "-q", self.remote.to_str().unwrap(), dir.to_str().unwrap()]);
        dir
    }
}

impl Sandbox {
    /// What the phone does: a parentless commit containing only this item, pushed to inbox/<id>.
    pub fn push_orphan(&self, id: &str, comment: &str, files: &[(&str, &[u8])]) {
        let phone = self.tmp.join(format!("phone-{id}"));
        git(&self.tmp, &["clone", "-q", self.remote.to_str().unwrap(), phone.to_str().unwrap()]);
        git(&phone, &["checkout", "-q", "--orphan", "tmp"]);
        let _ = Command::new("git").args(["rm", "-rfq", "."]).current_dir(&phone).output();
        let dir = phone.join("items").join(&id[..4]).join(&id[4..6]).join(id);
        fs::create_dir_all(&dir).unwrap();
        fs::write(
            dir.join("item.json"),
            format!("{{\n  \"id\": \"{id}\",\n  \"created_at\": \"2026-08-22T00:00:00Z\",\n  \"source\": \"ablage-android\",\n  \"title\": null,\n  \"url\": null,\n  \"text\": null,\n  \"comment\": \"{comment}\",\n  \"tags\": []\n}}\n"),
        )
        .unwrap();
        if !files.is_empty() {
            fs::create_dir(dir.join("files")).unwrap();
            for (name, bytes) in files {
                fs::write(dir.join("files").join(name), bytes).unwrap();
            }
        }
        git(&phone, &["add", "."]);
        git(&phone, &["commit", "-q", "-m", &format!("ablage: {id} {comment}")]);
        git(&phone, &["push", "-q", "origin", &format!("HEAD:refs/heads/inbox/{id}")]);
    }

    pub fn remote_branches(&self) -> Vec<String> {
        self.git_remote(&["for-each-ref", "--format=%(refname:short)", "refs/heads/"])
            .lines()
            .map(str::to_string)
            .collect()
    }
}
