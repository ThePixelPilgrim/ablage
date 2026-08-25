use crate::exit::Failure;
use std::path::{Path, PathBuf};
use std::process::Command;

/// `git` as a subprocess. Never linked.
#[derive(Clone, Debug)]
pub struct Git {
    pub dir: PathBuf,
}

impl Git {
    pub fn new(dir: impl Into<PathBuf>) -> Git {
        Git { dir: dir.into() }
    }

    /// `git --version`, or a failure with an install hint.
    pub fn preflight() -> Result<String, Failure> {
        match Command::new("git").arg("--version").output() {
            Ok(out) if out.status.success() => Ok(String::from_utf8_lossy(&out.stdout).trim().to_string()),
            Ok(out) => Err(Failure::git(format!("git --version failed: {}", String::from_utf8_lossy(&out.stderr)))),
            Err(e) => Err(Failure::git(format!(
                "git is not installed or not on PATH ({e}); install it with your package manager (e.g. `dnf install git`)"
            ))),
        }
    }

    /// Runs git in `dir`; trimmed stdout on success, `Failure::git` with stderr otherwise.
    pub fn run(&self, args: &[&str]) -> Result<String, Failure> {
        let out = self.spawn(args)?;
        if out.status.success() {
            Ok(String::from_utf8_lossy(&out.stdout).trim().to_string())
        } else {
            Err(Failure::git(format!(
                "git {} failed (exit {}):\n{}",
                args.join(" "),
                out.status.code().unwrap_or(-1),
                String::from_utf8_lossy(&out.stderr).trim()
            )))
        }
    }

    /// Runs git with its stdout piped, so another process can read it
    /// (`git archive … | tar -x`). The caller waits for the child.
    pub fn stdout_child(&self, args: &[&str]) -> Result<std::process::Child, Failure> {
        Command::new("git")
            .args(args)
            .current_dir(&self.dir)
            .stdout(std::process::Stdio::piped())
            .stderr(std::process::Stdio::piped())
            .spawn()
            .map_err(|e| Failure::git(format!("cannot run git in {}: {e}", self.dir.display())))
    }

    fn spawn(&self, args: &[&str]) -> Result<std::process::Output, Failure> {
        Command::new("git")
            .args(args)
            .current_dir(&self.dir)
            .output()
            .map_err(|e| Failure::git(format!("cannot run git in {}: {e}", self.dir.display())))
    }

    pub fn dir(&self) -> &Path {
        &self.dir
    }
}
