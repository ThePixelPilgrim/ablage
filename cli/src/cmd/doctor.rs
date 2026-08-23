use crate::cursor::CursorStore;
use crate::exit::{CmdResult, Failure};
use crate::git::Git;
use crate::repo::Repo;
use std::path::PathBuf;

pub fn run(repo_arg: Option<PathBuf>) -> CmdResult {
    let mut failed = false;
    let mut report = |level: &str, what: &str, detail: String| {
        if level == "fail" {
            failed = true;
        }
        println!("{level:<4} {what} {detail}");
    };

    match Git::preflight() {
        Ok(v) => report("ok", "git", v),
        Err(e) => report("fail", "git", e.message),
    }

    let repo = match Repo::open(repo_arg) {
        Ok(r) => {
            report("ok", "repo", r.root.display().to_string());
            Some(r)
        }
        Err(e) => {
            report("fail", "repo", e.message);
            None
        }
    };

    if let Some(repo) = &repo {
        match repo.git.run(&["ls-remote", "--heads", "origin"]) {
            Ok(out) => {
                report("ok", "remote", repo.git.run(&["remote", "get-url", "origin"]).unwrap_or_default());
                let inbox = out.lines().filter(|l| l.contains("\trefs/heads/inbox/")).count();
                if inbox > 0 {
                    report("warn", "inbox", format!("{inbox} branch(es) not yet integrated — run `ablage pull`"));
                } else {
                    report("ok", "inbox", "nothing pending".into());
                }
            }
            Err(e) => report("fail", "remote", e.message),
        }
        match repo.list_ids() {
            Ok(ids) => report("ok", "items", format!("{} on main", ids.len())),
            Err(e) => report("fail", "items", e.message),
        }
    }

    match CursorStore::open().and_then(|c| c.list().map(|l| (c.dir, l))) {
        Ok((dir, list)) => {
            let summary = if list.is_empty() {
                "none yet".to_string()
            } else {
                list.iter().map(|(c, id)| format!("{c}={id}")).collect::<Vec<_>>().join(" ")
            };
            report("ok", "cursors", format!("{} ({summary})", dir.display()));
        }
        Err(e) => report("fail", "cursors", e.message),
    }

    if failed { Err(Failure::git("")) } else { Ok(()) }
}
