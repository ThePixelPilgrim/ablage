# Consumers and cursors

- A consumer is a name: `[A-Za-z0-9_-]{1,64}`. Pick one per *purpose*
  (`kb-ingest`, `backup`, `review`), not per machine or per session.
- The cursor is one file in the repository, `.ablage/cursors/<name>`, containing
  the last acked id. It is tracked by git and rides along with the commit that
  carries the distilled result. Two parties acking under the same consumer name
  conflict in git; `next`/`ack` then refuse with a naming-error message — give
  each its own name and keep the higher id in the file.
- `ablage ack` refuses to move backwards. To re-queue, edit the file to a lower
  id; to replay from the start, delete it.
- Cursors are never in the repository. Nothing you do with cursors changes git.
