use crate::exit::CmdResult;
use crate::item::ItemId;
use crate::repo::Repo;

pub fn run(repo: &Repo, after: Option<ItemId>, json: bool) -> CmdResult {
    for id in repo.list_ids()? {
        if after.as_ref().is_some_and(|a| id <= *a) {
            continue;
        }
        if json {
            let item = repo.read_item(&id)?;
            println!("{}", serde_json::to_string(&item).expect("Item serialises"));
        } else {
            println!("{id}");
        }
    }
    Ok(())
}
