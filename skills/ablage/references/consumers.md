# Consumers and cursors

- A consumer is a name: `[A-Za-z0-9_-]{1,64}`. Pick one per *purpose*
  (`kb-ingest`, `backup`, `review`), not per machine or per session.
- The cursor is one file, `$XDG_STATE_HOME/ablage/cursors/<name>`
  (`~/.local/state/…`), containing the last acked id. It is local to the
  machine. Two machines draining with the same consumer name will each process
  every item once — usually wrong; give them different names or drain from one.
- `ablage ack` refuses to move backwards; `--force` re-queues everything after
  the given id for that consumer. To replay from the start, delete the file.
- Cursors are never in the repository. Nothing you do with cursors changes git.
