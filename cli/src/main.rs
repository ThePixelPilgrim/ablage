#![forbid(unsafe_code)]

use ablage::cmd;
use ablage::cursor::CursorStore;
use ablage::exit::{CmdResult, Failure};
use ablage::git::Git;
use ablage::item::ItemId;
use ablage::repo::Repo;
use clap::{Parser, Subcommand};
use std::path::PathBuf;

#[derive(Parser)]
#[command(name = "ablage", version, about = "Drain items shared from a phone into a git repository")]
struct Cli {
    #[command(subcommand)]
    command: Command,
}

#[derive(Subcommand)]
enum Command {
    /// Mark the current git repository (creating one if needed) as an ablage repository
    Init,
    /// git clone <url> [dir] and mark the result as an ablage repository
    Clone {
        url: String,
        dir: Option<String>,
    },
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
    /// Copy items from another ablage repository (a local path or a git URL)
    Import { source: String },
    /// Pull main, integrate inbox/<id> branches onto main, push, delete them
    Pull,
    /// List item ids in arrival order
    Ls {
        /// Only ids greater than this one
        #[arg(long)]
        after: Option<String>,
        /// One item.json object per line
        #[arg(long)]
        json: bool,
    },
    /// Show one item and its files
    Show {
        id: String,
        #[arg(long)]
        json: bool,
    },
    /// Print the next item a consumer has not acked (exit 1 when drained)
    Next {
        consumer: String,
        /// Print the item.json object instead of the id
        #[arg(long)]
        json: bool,
    },
    /// Check git, repo, remote, pending inbox branches and cursors
    Doctor,
    /// Record that a consumer has processed an item
    Ack { consumer: String, id: String },
}

fn run(cli: Cli) -> CmdResult {
    match &cli.command {
        Command::Doctor => return cmd::doctor::run(),
        Command::Init => {
            Git::preflight()?;
            return cmd::init::run();
        }
        Command::Clone { url, dir } => {
            Git::preflight()?;
            return cmd::clone::run(url, dir.as_deref());
        }
        _ => {}
    }
    Git::preflight()?;
    let repo = Repo::open()?;
    match cli.command {
        Command::Doctor | Command::Init | Command::Clone { .. } => unreachable!(),
        Command::Post { comment, url, title, text, no_push, files } => cmd::post::run(
            &repo,
            cmd::post::PostArgs { comment, url, title, text, files, no_push },
        ),
        Command::Import { source } => cmd::import::run(&repo, &source),
        Command::Pull => cmd::pull::run(&repo),
        Command::Ls { after, json } => {
            let after = after.map(|a| ItemId::parse(&a).map_err(|e| Failure::usage(e.to_string()))).transpose()?;
            cmd::ls::run(&repo, after, json)
        }
        Command::Show { id, json } => {
            let id = ItemId::parse(&id).map_err(|e| Failure::usage(e.to_string()))?;
            cmd::show::run(&repo, &id, json)
        }
        Command::Next { consumer, json } => cmd::next::run(&repo, &CursorStore::in_repo(&repo), &consumer, json),
        Command::Ack { consumer, id } => {
            let id = ItemId::parse(&id).map_err(|e| Failure::usage(e.to_string()))?;
            cmd::ack::run(&repo, &CursorStore::in_repo(&repo), &consumer, &id)
        }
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
