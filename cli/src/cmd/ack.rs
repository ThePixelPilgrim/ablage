use crate::cursor::CursorStore;
use crate::exit::{CmdResult, Failure};
use crate::item::ItemId;
use crate::repo::Repo;

pub fn run(repo: &Repo, cursors: &CursorStore, consumer: &str, id: &ItemId, force: bool) -> CmdResult {
    repo.read_item(id)?; // exit 1 if the item does not exist
    if let Some(current) = cursors.get(consumer)?
        && *id <= current
        && !force
    {
        return Err(Failure::usage(format!(
            "cursor for {consumer} is already at {current}; {id} is not newer (use --force to move it back)"
        )));
    }
    cursors.set(consumer, id)
}
