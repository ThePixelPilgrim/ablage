#![forbid(unsafe_code)]

use ablage::cmd;
use ablage::exit::{CmdResult, Failure};
use ablage::git::Git;
use ablage::repo::Repo;
use clap::{Parser, Subcommand};
use std::path::PathBuf;

#[derive(Parser)]
#[command(name = "ablage", version, about = "Drain items shared from a phone into a git repository")]
struct Cli {
    /// Path of the local clone (default: $ABLAGE_DIR, then ~/ablage)
    #[arg(long, global = true)]
    repo: Option<PathBuf>,
    #[command(subcommand)]
    command: Command,
}

#[derive(Subcommand)]
enum Command {
    /// Create an item exactly as the app would, commit, push
    Post {
        #[arg(short, long)]
        comment: Option<String>,
        #[arg(short, long)]
        url: Option<String>,
        #[arg(short, long)]
        title: Option<String>,
        #[arg(long)]
        text: Option<String>,
        /// Commit locally only
        #[arg(long)]
        no_push: bool,
        /// Files to attach, in order
        files: Vec<PathBuf>,
    },
}

fn run(cli: Cli) -> CmdResult {
    Git::preflight()?;
    let repo = Repo::open(cli.repo)?;
    match cli.command {
        Command::Post { comment, url, title, text, no_push, files } => cmd::post::run(
            &repo,
            cmd::post::PostArgs { comment, url, title, text, files, no_push },
        ),
    }
}

fn main() {
    let cli = Cli::parse();
    if let Err(Failure { code, message }) = run(cli) {
        if !message.is_empty() {
            eprintln!("ablage: {message}");
        }
        std::process::exit(code);
    }
}
