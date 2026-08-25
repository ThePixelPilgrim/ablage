use crate::exit::CmdResult;
use crate::git::Git;
use crate::repo::{mark_initialized, toplevel};

/// `git init` here when needed, then mark the top level as an ablage repository.
pub fn run() -> CmdResult {
    let cwd = std::env::current_dir()?;
    let git = Git::new(&cwd);
    if toplevel(&git).is_err() {
        git.run(&["init", "-q"])?;
    }
    let root = toplevel(&git)?;
    mark_initialized(&Git::new(&root))?;
    println!("initialized {}", root.display());
    Ok(())
}
