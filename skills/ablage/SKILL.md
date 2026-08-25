---
name: ablage
description: Drain items shared from the phone (links, text, images, files + a comment) out of the ablage git repository into a knowledge base, or post new items from the CLI. Use when asked to "drain ablage", "ingest what I shared", "what did I share", "post to ablage".
user_invocable: true
---

# Ablage

Items shared from Android land in a git repository as `items/<YYYY>/<MM>/<id>/`.
The `ablage` CLI turns that into a queue with one cursor per *consumer* — a name
you choose (`kb-ingest` below). Two consumers never interfere.

## Setup check

```bash
cd ~/knowledge-base                       # the ablage repository — cwd, not a fixed path
ablage doctor
```
All lines `ok` or `warn`. A `fail` on `repo` means this directory is not an ablage repository yet: `ablage clone ssh://git@<forgejo>/<user>/ablage.git` to check one out fresh, or `ablage init` to mark a repository that's already here (see `docs/superpowers/specs/2026-08-25-ablage-cli-cwd-design.md` for migrating an existing `~/ablage` checkout with `ablage import`). A `warn inbox N branch(es)` just means `pull` has work to do.

## Drain the queue

```bash
ablage pull                               # fetch inbox/* branches, graft onto main, push, delete them
while id=$(ablage next kb-ingest); do      # exit 1 = drained; the loop ends by itself
  ablage show "$id" --json                 # item + files with absolute paths, size, blob id
  # … do the knowledge-base action (see below) …
  ablage ack kb-ingest "$id"               # only after the action succeeded
done
```

Never `ack` before the action is durable. Never share a cursor name between two
purposes. Re-running the loop after a crash resumes at the first un-acked item.

## Deciding what to do with an item

`ablage show ID --json` → `{ "item": {id, created_at, source, title, url, text, comment, tags}, "dir": "…", "files": [{name, path, size, blob}] }`.

| item looks like | do |
| --- | --- |
| `url` set | the link is the payload; `comment` is the user's note about it. Route like the Telegram bot did: media hosts → media inbox, else web inbox; carry the comment along |
| `files` non-empty, images | screenshots/photos; `comment` says why they matter. Copy to `sources/<type>/`, keep the id in the target's frontmatter |
| `files` non-empty, PDF/doc | a document source; same as above |
| only `text`/`comment` | a note; treat `comment` as the note and `text` as quoted material |

The item directory is immutable history. Copy out of it; never edit inside it.

## Post from the CLI

```bash
ablage post -c "why this matters" -u https://example.com
ablage post -c "scan" ~/Downloads/invoice.pdf
ablage post --text "a thought" --no-push     # commit locally only
```
Prints the new id. `post` goes straight to `main` (the computer has the repository).

## Exit codes

0 ok · 1 drained / not found · 2 usage · 3 git failure (message on stderr).

## References

- `references/item-schema.md` — the contract, field by field
- `references/consumers.md` — naming consumers, cursors, multiple machines
- `references/recovery.md` — push rejected, host key changed, stale `inbox/*` branches
