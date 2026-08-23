use crate::cursor::CursorStore;
use crate::exit::{CmdResult, Failure};
use crate::repo::Repo;

/// First id greater than the consumer's cursor. Exit 1, silent, when drained.
pub fn run(repo: &Repo, cursors: &CursorStore, consumer: &str, json: bool) -> CmdResult {
    let cursor = cursors.get(consumer)?;
    let next = repo
        .list_ids()?
        .into_iter()
        .find(|id| cursor.as_ref().is_none_or(|c| id > c));
    match next {
        None => Err(Failure::not_found("")),
        Some(id) => {
            if json {
                println!("{}", serde_json::to_string(&repo.read_item(&id)?).expect("serialises"));
            } else {
                println!("{id}");
            }
            Ok(())
        }
    }
}
