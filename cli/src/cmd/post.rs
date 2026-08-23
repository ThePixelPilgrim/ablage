use crate::exit::{CmdResult, Failure};
use crate::item::{Item, ItemId};
use crate::naming::file_name;
use crate::repo::Repo;
use std::fs;
use std::path::PathBuf;

pub struct PostArgs {
    pub comment: Option<String>,
    pub url: Option<String>,
    pub title: Option<String>,
    pub text: Option<String>,
    pub files: Vec<PathBuf>,
    pub no_push: bool,
}

/// Creates an item exactly as the app would, commits on the current branch, pushes.
/// Prints the new id on stdout.
pub fn run(repo: &Repo, args: PostArgs) -> CmdResult {
    let mut files: Vec<(String, Vec<u8>)> = Vec::with_capacity(args.files.len());
    let total = args.files.len();
    for (i, path) in args.files.iter().enumerate() {
        let bytes = fs::read(path)
            .map_err(|e| Failure::usage(format!("cannot read {}: {e}", path.display())))?;
        let display = path.file_name().map(|n| n.to_string_lossy().to_string());
        files.push((file_name(i + 1, total, display.as_deref(), None), bytes));
    }

    let id = ItemId::generate(chrono::Utc::now());
    let item = Item::new(id, "ablage-cli".to_string(), args.title, args.url, args.text, args.comment);
    if !item.is_valid(!files.is_empty()) {
        return Err(Failure::usage("nothing to store: give --text, --url, -c/--comment, or at least one FILE"));
    }

    repo.write_item(&item, &files)?;
    repo.commit_item(&item, files.first().map(|(n, _)| n.as_str()))?;
    if !args.no_push {
        repo.git.run(&["push", "-q", "origin", "HEAD"])?;
    }
    println!("{}", item.id);
    Ok(())
}
