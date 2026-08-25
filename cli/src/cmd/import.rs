use crate::exit::{CmdResult, Failure};
use crate::item::ItemId;
use crate::repo::Repo;
use std::io::Read;
use std::path::Path;
use std::process::{Command, Stdio};

/// Copy items from another ablage repository into this one. Never touches the
/// source, never overwrites, never pushes.
pub fn run(repo: &Repo, source: &str) -> CmdResult {
    let git = &repo.git;
    // Only what a cherry-pick would touch has to be clean: `.ablage/cursors/*` is
    // written by `ack` and deliberately never committed by the CLI (decision 4).
    if git.run(&["rev-parse", "-q", "--verify", "CHERRY_PICK_HEAD"]).is_ok() {
        return Err(Failure::usage(
            "a cherry-pick is in progress; resolve it, or run 'git cherry-pick --abort', then re-run 'ablage import'",
        ));
    }
    if dirty(repo)? {
        return Err(Failure::usage(
            "the working tree has uncommitted changes; commit or stash them, then re-run 'ablage import'",
        ));
    }

    let cwd = std::env::current_dir()?;
    git.run(&["fetch", "-q", &remote_arg(&cwd, source), "main"])?;

    // A repository fresh from `ablage init` has no HEAD, so nothing can be present yet.
    let unborn = git.run(&["rev-parse", "--verify", "HEAD"]).is_err();
    let mut todo: Vec<ItemId> = Vec::new();
    for id in candidates(repo)? {
        if !unborn && repo.on_main(&id)? {
            continue;
        }
        todo.push(id);
    }

    if todo.is_empty() {
        println!("nothing to import");
        return Ok(());
    }
    // Only now, with something to import: a failed fetch leaves the repository alone.
    if unborn {
        git.run(&["commit", "-q", "--allow-empty", "-m", "ablage: init"])?;
    }

    let total = todo.len();
    for id in &todo {
        import_one(repo, id)?;
        // Printed as it lands, so an interrupted import still says what arrived.
        println!("imported {id}  {}/", id.relative_dir().display());
    }
    println!("{total} item(s) imported from {source}");
    Ok(())
}

/// Uncommitted work a cherry-pick could collide with. `.ablage/` is the CLI's own
/// area and never part of an item commit.
fn dirty(repo: &Repo) -> Result<bool, Failure> {
    let out = repo.git.run(&["status", "--porcelain"])?;
    Ok(out.lines().any(|line| {
        let path = line.get(3..).unwrap_or("").trim_matches('"');
        !path.starts_with(".ablage/") && path != ".ablage"
    }))
}

/// A local path is a valid git remote, but git runs in the repository root, so a
/// relative source would be read from there instead of from where the user typed it.
fn remote_arg(cwd: &Path, source: &str) -> String {
    if is_url(source) {
        return source.to_string();
    }
    let path = cwd.join(source);
    match path.canonicalize() {
        Ok(abs) => abs.to_string_lossy().into_owned(),
        Err(_) => path.to_string_lossy().into_owned(),
    }
}

/// `scheme://…`, or git's scp-like `host:path` — anything else is a local path.
fn is_url(source: &str) -> bool {
    if source.contains("://") {
        return true;
    }
    match source.split_once(':') {
        Some((host, _)) => !host.is_empty() && !host.contains('/') && !source.starts_with('.'),
        None => false,
    }
}

/// Every `items/*/*/*/item.json` in what was fetched, sorted (= arrival order).
fn candidates(repo: &Repo) -> Result<Vec<ItemId>, Failure> {
    let out = repo.git.run(&["ls-tree", "-r", "--name-only", "FETCH_HEAD", "--", "items/"])?;
    let mut ids = Vec::new();
    for line in out.lines() {
        let parts: Vec<&str> = line.split('/').collect();
        if parts.len() != 5 || parts[0] != "items" || parts[4] != "item.json" {
            continue;
        }
        let Ok(id) = ItemId::parse(parts[3]) else { continue };
        // A directory filed under a shard that disagrees with its id is not
        // addressable by `id.relative_dir()`; skip it instead of failing the import.
        if id.relative_dir().join("item.json").to_str() != Some(line) {
            continue;
        }
        ids.push(id);
    }
    ids.sort();
    ids.dedup();
    Ok(ids)
}

fn import_one(repo: &Repo, id: &ItemId) -> Result<(), Failure> {
    let git = &repo.git;
    let rel = id.relative_dir();
    let rel = rel.to_str().expect("ascii path");
    let item_json = format!("{rel}/item.json");

    let log = git.run(&["log", "--diff-filter=A", "--format=%H", "FETCH_HEAD", "--", &item_json])?;
    let sha = log
        .lines()
        .next()
        .ok_or_else(|| Failure::git(format!("no commit in the source added {item_json}")))?
        .to_string();

    let touched = git.run(&["show", "--name-only", "--format=", &sha])?;
    let prefix = format!("{rel}/");
    let touched: Vec<&str> = touched.lines().filter(|l| !l.trim().is_empty()).collect();
    // An empty name-only diff (a merge commit) is not a pure item commit: cherry-pick
    // would refuse it, while the copy path handles it.
    let pure = !touched.is_empty() && touched.iter().all(|l| l.starts_with(&prefix));

    if pure {
        // The normal case: `pull` creates exactly such commits, so the subject survives.
        git.run(&["cherry-pick", &sha]).map_err(|e| {
            Failure::git(format!(
                "{e}\nresolve, or run 'git cherry-pick --abort', then re-run 'ablage import'"
            ))
        })?;
    } else {
        copy_out(repo, rel)?;
        git.run(&["add", "--", rel])?;
        git.run(&["commit", "-q", "-m", &format!("ablage: import {id}"), "--", rel])?;
    }
    Ok(())
}

/// `git archive FETCH_HEAD items/<dir> | tar -x` in the repository root.
fn copy_out(repo: &Repo, rel: &str) -> Result<(), Failure> {
    let mut archive = repo.git.stdout_child(&["archive", "FETCH_HEAD", "--", rel])?;
    let stdout = archive.stdout.take().expect("piped");
    let tar = Command::new("tar")
        .args(["-x", "-f", "-"])
        .current_dir(&repo.root)
        .stdin(Stdio::from(stdout))
        .stderr(Stdio::piped())
        .spawn()
        .map_err(|e| Failure::git(format!("cannot run tar: {e}")))?;
    let tar_out = tar.wait_with_output().map_err(|e| Failure::git(format!("tar failed: {e}")))?;
    let status = archive.wait().map_err(|e| Failure::git(format!("git archive failed: {e}")))?;
    if !status.success() {
        let mut err = String::new();
        if let Some(mut s) = archive.stderr.take() {
            let _ = s.read_to_string(&mut err);
        }
        return Err(Failure::git(format!("git archive FETCH_HEAD -- {rel} failed:\n{}", err.trim())));
    }
    if !tar_out.status.success() {
        return Err(Failure::git(format!(
            "tar failed while copying {rel}:\n{}",
            String::from_utf8_lossy(&tar_out.stderr).trim()
        )));
    }
    Ok(())
}
