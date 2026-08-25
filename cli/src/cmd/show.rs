use crate::exit::CmdResult;
use crate::item::ItemId;
use crate::repo::Repo;

pub fn run(repo: &Repo, id: &ItemId, json: bool) -> CmdResult {
    let item = repo.read_item(id)?;
    let files = repo.list_files(id)?;
    let dir = repo.item_dir(id);
    if json {
        let doc = serde_json::json!({ "item": item, "dir": dir, "files": files });
        println!("{}", serde_json::to_string(&doc).expect("serialises"));
        return Ok(());
    }
    println!("dir: {}", dir.display());
    print!("{}", item.to_json());
    if !files.is_empty() {
        println!("files:");
        for f in &files {
            println!("  {}  {} B  {}  {}", f.name, f.size, f.blob, f.path.display());
        }
    }
    Ok(())
}
