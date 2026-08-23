use std::fmt;

/// 0 ok · 1 drained / not found · 2 usage · 3 git failure.
#[derive(Debug)]
pub struct Failure {
    pub code: i32,
    pub message: String,
}

pub type CmdResult = Result<(), Failure>;

impl Failure {
    pub fn not_found(m: impl Into<String>) -> Failure { Failure { code: 1, message: m.into() } }
    pub fn usage(m: impl Into<String>) -> Failure { Failure { code: 2, message: m.into() } }
    pub fn git(m: impl Into<String>) -> Failure { Failure { code: 3, message: m.into() } }
    pub fn other(e: anyhow::Error) -> Failure { Failure { code: 3, message: format!("{e:#}") } }
}

impl fmt::Display for Failure {
    fn fmt(&self, f: &mut fmt::Formatter<'_>) -> fmt::Result { f.write_str(&self.message) }
}

impl From<anyhow::Error> for Failure {
    fn from(e: anyhow::Error) -> Failure { Failure::other(e) }
}

impl From<std::io::Error> for Failure {
    fn from(e: std::io::Error) -> Failure { Failure::other(e.into()) }
}
