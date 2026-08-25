use crate::exit::{CmdResult, Failure};
use crate::git::Git;
use crate::repo::{mark_initialized, toplevel};

/// `git clone <url> <dir>`, then mark the clone as an ablage repository. The
/// directory is always passed explicitly, so the CLI marks the clone git made and
/// not whatever it guessed git would make.
pub fn run(url: &str, dir: Option<&str>) -> CmdResult {
    let cwd = std::env::current_dir()?;
    let git = Git::new(&cwd);
    let default = default_dir(url);
    let dir = match dir {
        Some(dir) => dir,
        None => default.as_deref().ok_or_else(|| {
            Failure::usage(format!("cannot tell which directory to clone {url} into; name one"))
        })?,
    };
    git.run(&["clone", "-q", url, dir])?;

    let root = toplevel(&Git::new(cwd.join(dir)))?;
    mark_initialized(&Git::new(&root))?;
    println!("initialized {}", root.display());
    Ok(())
}

/// git's own choice: the last path component of the url, without a trailing `.git`
/// and without a trailing `/.git` (`…/kb/.git` clones into `kb`). `None` when
/// nothing is left — then git would not know either.
fn default_dir(url: &str) -> Option<String> {
    let mut trimmed = url.trim_end_matches('/');
    if let Some(rest) = trimmed.strip_suffix("/.git") {
        trimmed = rest.trim_end_matches('/');
    }
    let last = trimmed.rsplit(['/', ':']).next().unwrap_or(trimmed);
    let last = last.strip_suffix(".git").unwrap_or(last);
    if last.is_empty() || last == "." || last == ".." { None } else { Some(last.to_string()) }
}
