Copied from docs/superpowers/specs/2026-08-21-ablage-design.md; the spec wins on conflict.

## Repository layout (the contract)

All producers write, and all consumers read, this layout. It is the only
interface between the three components.

```
items/<YYYY>/<MM>/<id>/item.json
items/<YYYY>/<MM>/<id>/files/<NN>-<name>      (directory absent when no files)
```

- `id` = `<UTC yyyyMMdd'T'HHmmss'Z'>-<4 lowercase hex chars, random>`, e.g.
  `20260821T141503Z-7f3a`. Lexical order of ids — and of full paths, because the
  shard is derived from the id — is arrival order. An id alone determines its
  path.
- The shard is by month. At a few shares per day that is ~100 entries per
  directory and 12 per year. The reason is not the filesystem (modern
  filesystems handle large directories) but git, which rewrites the parent tree
  object on every commit, and the forge UI, which renders a directory listing
  in one page with a last-commit lookup per entry.
- One item = one commit. A consumer doing `git pull` sees either the whole item
  or nothing. Commit message: `ablage: <id> <first 60 chars of comment, else
  url, else first file name>`.
- Nothing else lives in the repository. No cursors, no consumer state, no
  configuration. Consumer state is local to each consumer.

### Two stages: `inbox/<id>` branches and `main`

Producers on the phone do not know the remote's state. Each item is pushed as a
**parentless commit** whose tree contains only `items/<YYYY>/<MM>/<id>/…`, to
the branch **`refs/heads/inbox/<id>`**. Pushing a new ref can never be
rejected as non-fast-forward, needs no fetch, and no rebase.

Integration onto `main` is the CLI's job (`ablage pull`): fetch `inbox/*`,
cherry-pick each root commit onto `main` (author, date and message preserved;
paths are unique per item, so a cherry-pick cannot conflict), push `main`, then
delete the integrated `inbox/<id>` branches on the remote. `main` therefore
has exactly the linear one-commit-per-item history described above; it is
simply assembled on the computer rather than on the phone.

Consequence: until someone runs `ablage pull`, an item exists only as an
`inbox/<id>` branch. Forgejo shows those as branches immediately, so nothing is
invisible; consumers always start with `pull` anyway. `ablage post` on the
computer writes to `main` directly — it has the repository.

### `item.json`

```json
{
  "id": "20260821T141503Z-7f3a",
  "created_at": "2026-08-21T14:15:03Z",
  "source": "ablage-android",
  "title": "Using AI to write better code more slowly",
  "url": "https://nolanlawson.com/2026/05/25/using-ai-to-write-better-code-more-slowly/",
  "text": "Using AI to write better code more slowly | Read the Tea Leaves\nhttps://nolanlawson.com/2026/05/25/using-ai-to-write-better-code-more-slowly/",
  "comment": "Worth cross-referencing with the slow-is-smooth note.",
  "tags": []
}
```

| field | meaning |
| --- | --- |
| `id` | as above |
| `created_at` | RFC 3339, UTC, second precision; equals the id's timestamp |
| `source` | `ablage-android` or `ablage-cli`; free string for future producers |
| `title` | Android `EXTRA_SUBJECT` / CLI `--title`, else `null` |
| `url` | first `http(s)://` URL found in `text`, or `--url`, else `null` |
| `text` | the shared text verbatim, else `null` |
| `comment` | the user's comment, else `null` |
| `tags` | always `[]` in v1; reserved for consumers' conventions |

Rules:

- Absent values are `null`, never omitted, so `jq` filters stay simple.
- Keys are written in the order above; two-space indentation; UTF-8; trailing
  newline. This makes the app and the CLI output byte-identical.
- `item.json` carries no file manifest. The `files/` directory is the
  manifest: order, name and type are in the filenames, size and content hash
  come from git (`git ls-tree -l`). A second copy would have to be kept in
  sync on every `git rm`, for no information gain.
- An item with `text`, `url`, `comment` all `null` and no `files/` directory is
  invalid. Producers refuse to create it.
- Field names follow the W3C Web Share Target vocabulary (`title`, `text`,
  `url`), which maps one-to-one onto Android's `EXTRA_SUBJECT`/`EXTRA_TEXT`;
  `EXTRA_STREAM` maps onto `files/`.

JSON was chosen over YAML/Markdown-with-frontmatter because it has the broadest
tooling with the fewest dependencies: `org.json` ships in Android, `jq` is
ubiquitous, `serde_json` is standard, and JSON cannot be mis-parsed by an
indentation slip.

### File names

`files/<NN>-<name>`, e.g. `files/01-IMG_2041.jpg`, `files/02-IMG_2042.jpg`.

1. `NN` is the 1-based position in share order, two digits (three from the
   100th file on). Sorting `files/` by name is share order; the prefix also
   makes collisions impossible.
2. `name` is the provider's display name, with every character outside
   `[A-Za-z0-9._-]` replaced by `_`, leading dots stripped, capped at 100
   characters keeping the extension.
3. If the provider gives no display name (common for `content://…/media/1234`),
   `name` is `file.<ext>` with `ext` derived from the MIME type (`bin` if
   unknown). If it gives a name without an extension but a known MIME type,
   the extension is appended. The type therefore always survives in the name.
