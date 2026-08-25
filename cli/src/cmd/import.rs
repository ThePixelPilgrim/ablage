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
    if !git.run(&["status", "--porcelain"])?.is_empty() {
        return Err(Failure::usage(
            "the working tree has uncommitted changes; commit or stash them, then re-run 'ablage import'",
        ));
    }
    // A repository fresh from `ablage init` has nothing to cherry-pick onto.
    if git.run(&["rev-parse", "--verify", "HEAD"]).is_err() {
        git.run(&["commit", "-q", "--allow-empty", "-m", "ablage: init"])?;
    }

    git.run(&["fetch", "-q", &remote_arg(source), "main"])?;

    let mut imported: Vec<ItemId> = Vec::new();
    for id in candidates(repo)? {
        if repo.on_main(&id)? {
            continue;
        }
        import_one(repo, &id)?;
        imported.push(id);
    }

    if imported.is_empty() {
        println!("nothing to import");
        return Ok(());
    }
    for id in &imported {
        println!("imported {id}  {}/", id.relative_dir().display());
    }
    println!("{} item(s) imported from {source}", imported.len());
    Ok(())
}

/// A local path is a valid git remote, but it must not be read relative to the
/// repository root the CLI runs git in.
fn remote_arg(source: &str) -> String {
    let path = Path::new(source);
    if path.exists()
        && let Ok(abs) = path.canonicalize()
    {
        return abs.to_string_lossy().into_owned();
    }
    source.to_string()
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
        if let Ok(id) = ItemId::parse(parts[3]) {
            ids.push(id);
        }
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
    let pure = touched.lines().filter(|l| !l.trim().is_empty()).all(|l| l.starts_with(&prefix));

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
