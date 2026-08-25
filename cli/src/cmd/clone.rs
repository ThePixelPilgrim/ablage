use crate::exit::CmdResult;
use crate::git::Git;
use crate::repo::{mark_initialized, toplevel};
use std::path::PathBuf;

/// `git clone <url> [dir]`, then mark the clone as an ablage repository.
pub fn run(url: &str, dir: Option<&str>) -> CmdResult {
    let cwd = std::env::current_dir()?;
    let git = Git::new(&cwd);
    let mut args = vec!["clone", "-q", url];
    if let Some(dir) = dir {
        args.push(dir);
    }
    git.run(&args)?;

    let target = cwd.join(dir.map(PathBuf::from).unwrap_or_else(|| PathBuf::from(default_dir(url))));
    let root = toplevel(&Git::new(&target))?;
    mark_initialized(&Git::new(&root))?;
    println!("initialized {}", root.display());
    Ok(())
}

/// git's own choice: the last path component of the url, without a trailing `.git`.
fn default_dir(url: &str) -> &str {
    let trimmed = url.trim_end_matches('/');
    let last = trimmed.rsplit(['/', ':']).next().unwrap_or(trimmed);
    last.strip_suffix(".git").unwrap_or(last)
}
