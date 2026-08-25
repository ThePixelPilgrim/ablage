use crate::exit::{CmdResult, Failure};
use crate::item::ItemId;
use crate::repo::Repo;

const INBOX_REFSPEC: &str = "+refs/heads/inbox/*:refs/remotes/origin/inbox/*";

pub fn run(repo: &Repo) -> CmdResult {
    let git = &repo.git;
    git.run(&["pull", "-q", "--ff-only", "origin", "main"])?;
    git.run(&["fetch", "-q", "--prune", "origin", INBOX_REFSPEC])?;

    let mut pending: Vec<(ItemId, String)> = Vec::new();
    let refs = git.run(&["for-each-ref", "--format=%(refname:short) %(objectname)", "refs/remotes/origin/inbox/"])?;
    for line in refs.lines() {
        let Some((name, sha)) = line.split_once(' ') else { continue };
        let suffix = name.rsplit('/').next().unwrap_or(name);
        match ItemId::parse(suffix) {
            Ok(id) => pending.push((id, sha.to_string())),
            Err(_) => eprintln!("ablage: ignoring {name}: not an item id"),
        }
    }
    pending.sort();

    let mut integrated: Vec<ItemId> = Vec::new();
    let mut picked = false;
    for (id, sha) in &pending {
        if !on_main(repo, id)? {
            git.run(&["cherry-pick", sha])?;
            picked = true;
        }
        integrated.push(id.clone());
    }

    if picked && git.run(&["push", "-q", "origin", "main"]).is_err() {
        // Someone else pushed meanwhile. Replay on top of them; commits that
        // already landed upstream (same item integrated twice) are dropped by
        // rebase's patch-id comparison.
        git.run(&["pull", "-q", "--rebase", "origin", "main"])?;
        git.run(&["push", "-q", "origin", "main"])?;
    }

    if integrated.is_empty() {
        println!("up to date");
        return Ok(());
    }
    // Only after main is safely pushed.
    let mut args: Vec<String> = vec!["push".into(), "-q".into(), "origin".into(), "--delete".into()];
    args.extend(integrated.iter().map(|id| format!("inbox/{id}")));
    let args: Vec<&str> = args.iter().map(String::as_str).collect();
    git.run(&args).map_err(|e| Failure::git(format!("main is pushed, but deleting inbox branches failed; re-run pull.\n{e}")))?;
    for id in &integrated {
        println!("integrated {id}  {}/", id.relative_dir().display());
    }
    println!("{} item(s) integrated into {}", integrated.len(), repo.root.display());
    Ok(())
}

/// `ls-tree` prints nothing for an absent path and still exits 0 — unlike
/// `cat-file -e`, which exits 128 and would be indistinguishable from a real error.
fn on_main(repo: &Repo, id: &ItemId) -> Result<bool, Failure> {
    let path = id.relative_dir().join("item.json");
    let out = repo.git.run(&["ls-tree", "HEAD", "--", path.to_str().expect("ascii")])?;
    Ok(!out.is_empty())
}
