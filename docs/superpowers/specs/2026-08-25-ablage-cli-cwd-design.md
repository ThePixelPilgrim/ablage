# Ablage CLI — the repository is the current directory

**Status:** approved design, 2026-08-25. Supersedes the "Repository path" bullet in
`2026-08-21-ablage-design.md` ("`--repo PATH`, else `$ABLAGE_DIR`, else `~/ablage`")
and the cursor-storage rules there. Everything else in the main spec stands; the
Android app is unchanged.

## Why

`ablage pull` worked, and the user could not find the data: the CLI resolved a hidden
default (`~/ablage`), printed ids without paths, and `show` named the item directory
only in `--json` mode. The fix is not more output but less magic: the CLI behaves like
git. The repository is the one you are standing in, it has to be set up deliberately,
and every ablage repository is a **knowledge base** — the raw archive of what arrived
plus the distilled knowledge derived from it, edited by any tool, pushed back like any
git repository. Different directories are different knowledge bases with their own,
non-overlapping inboxes.

## Settled decisions

1. **Discovery is git's.** From the current directory the CLI runs
   `git rev-parse --show-toplevel`; that is the repository. There is no `--repo`
   flag, no `$ABLAGE_DIR`, no `~/ablage`.
2. **A repository must be marked.** The mark is `ablage.initialized = true` in the
   clone's own `.git/config` (`git config --local`). It is not committed, so cloning
   a knowledge base does not silently make the clone an ablage repository —
   `ablage clone` does, `git clone` does not. Not in a git repository, or not marked:
   exit with usage error `not an ablage repository (run 'ablage init' here, or
   'ablage clone <url>')`.
3. **`items/` is the immutable raw archive.** `items/<YYYY>/<MM>/<id>/` stays exactly
   the contract of the main spec, append-only. Distilled knowledge lives anywhere
   else in the same repository, in whatever structure the user and their tools
   evolve. The CLI never reads, writes, moves or interprets anything outside
   `items/` and `.ablage/`.
4. **Cursors live in the repository.** `.ablage/cursors/<consumer>` holds one line:
   the id of the last item that consumer processed (a high-water mark; ids sort by
   creation time). The file is tracked by git and written by `ack`; the CLI never
   commits it — it rides along with the commit that carries the distilled result.
5. **Conflicts are a naming error, not a merge problem.** No merge driver, no
   `.gitattributes`. If two parties ack under the same consumer name they conflict in
   git like any edit; the CLI refuses to read a cursor file that has conflict
   markers or more than one non-empty line and says why (see `next`/`ack`).
   `ack --force` is removed; moving a cursor backwards is editing the file.
6. **Import copies.** Bringing items from another ablage repository never touches the
   source, never overwrites, never pushes. Item ids are globally unique, so nothing
   collides; present items are skipped.
7. **Output names places.** `pull` and `show` print where items are; `doctor` prints
   the resolved root. There is no `path` command: the root is `pwd`.

## Commands

Unchanged unless listed. All commands except `init`, `clone` and `doctor` require an
initialized repository (decision 2) and run `Git::preflight` first, as today.

### `ablage init`

- Not inside a git repository (`git rev-parse --show-toplevel` fails): `git init` in
  the current directory, then mark.
- Inside a git repository (any depth): mark its top level.
- Already marked: no-op, exit 0.
- Prints `initialized <abs root>`. Creates no directories and no files besides the
  config entry; `items/` and `.ablage/` appear on first use.

### `ablage clone <url> [dir]`

`git clone <url> [dir]` (directory defaults to git's choice), then mark it. Prints
`initialized <abs root>`. Fails if `dir` exists and is non-empty (git's own error,
passed through).

### `ablage pull`

Unchanged mechanics (ff-only pull of `main`, fetch `inbox/*`, cherry-pick unseen
items in id order, push `main`, delete integrated inbox branches). Output:

```
integrated <id>  items/<YYYY>/<MM>/<id>/
integrated <id>  items/<YYYY>/<MM>/<id>/
2 item(s) integrated into /abs/path/of/repo
```

or `up to date`. The id stays in column 2; the path is relative to the root. Errors
unchanged.

### `ablage import <path-or-url>`

Copy items from another ablage repository (a local path or a git URL) into this one.

1. `git fetch <source> main` into `FETCH_HEAD` (a local path is a valid git remote).
2. List candidate ids: every `items/*/*/*/item.json` in `FETCH_HEAD`'s tree, sorted.
   Skip ids already present on `HEAD` (the same `ls-tree` presence check `pull`
   uses).
3. For each remaining id, in order: find the commit in `FETCH_HEAD`'s history that
   added `items/<dir>/item.json` (`git log --diff-filter=A --format=%H FETCH_HEAD --
   <path>`, first result). If that commit touches **only** paths under
   `items/<dir>/` (`git show --name-only --format=`), `git cherry-pick` it — this is
   the normal case, because `pull` creates exactly such commits. Otherwise copy the
   directory out of `FETCH_HEAD` (`git archive FETCH_HEAD items/<dir> | tar -x`),
   `git add` it and commit `ablage: import <id>` — provenance is the id and
   `item.json`, which is enough.
4. Print one `imported <id>  items/<YYYY>/<MM>/<id>/` line per item and
   `N item(s) imported from <source>`, or `nothing to import`.

If `HEAD` is unborn (a repository fresh from `ablage init` with no commits), `import`
first creates an empty root commit `ablage: init` so there is something to cherry-pick
onto. Does not push. Refuses to run on a dirty working tree (`git status --porcelain`
non-empty) so a failed cherry-pick cannot mix with uncommitted work; a cherry-pick
conflict aborts with git's message and the instruction to resolve or
`git cherry-pick --abort` and re-run — import is idempotent, everything already
integrated is skipped on the next run.

### `ablage show <id>`

Human output gains a first line `dir: /abs/path/items/<YYYY>/<MM>/<id>`; the rest
is unchanged. JSON output unchanged (it already carries `dir`).

### `ablage next <consumer>` / `ablage ack <consumer> <id>`

Same semantics as today over `.ablage/cursors/<consumer>` instead of the XDG state
directory. `ack` creates `.ablage/cursors/` on first use and writes the file
atomically (temp file + rename) with exactly one line. `--force` is removed;
`ack` with an id not above the current cursor is a usage error, as today.

Reading a cursor file that contains `<<<<<<<`, `=======`, `>>>>>>>` or more than one
non-empty line fails with:

```
cursor for <consumer> has conflicting acks: two parties used the same consumer name.
Give each its own consumer name, then keep the higher id in .ablage/cursors/<consumer>.
```

### `ablage doctor`

Row `repo` prints the resolved root or, without one, the `not an ablage repository`
message as `fail`. Row `cursors` lists `.ablage/cursors/*` as `<consumer>=<id>`
(or `none yet`), and reports a conflicted cursor as `fail` with the message above.
`ABLAGE_STATE_DIR`, `XDG_STATE_HOME` and `ABLAGE_DIR` are no longer consulted
anywhere.

### `ablage ls`, `ablage post`

Unchanged, apart from discovery.

## Migration

For the existing setup (data repo cloned at `~/ablage`, knowledge base elsewhere):

```bash
cd ~/knowledge-base
ablage init
ablage import ~/ablage
git remote add origin ssh://git@code.nereide.de/ThePixelPilgrim/ablage-dokumente.git   # if none
git push -u origin main
```

`pull` finds inbox branches on this repository's `origin`; the phone keeps pushing to
the same remote, so the knowledge base's `origin` must be that remote. Old cursors in
`~/.local/state/ablage/cursors/` are not migrated automatically: copy the file for
each consumer into `.ablage/cursors/` if its history matters, otherwise let the
consumer start over (it skips nothing it cannot see anyway — `next` only ever
offers items present under `items/`).

## Testing

`cli/tests/cli.rs` already drives the binary against temporary repositories with a
local bare "remote"; the pattern extends:

- discovery: unmarked git repo → usage error and exit code; marked repo found from a
  subdirectory; `init` in an empty dir creates `.git` and the mark; `init` twice is a
  no-op; `clone` marks the result.
- `pull` output: the relative path per line and the trailing count line, against the
  same fixtures as today.
- `import`: two local repositories, one with items integrated via `pull` (pure item
  commits → cherry-picked, commit message preserved) and one where an item was
  committed together with a note (mixed commit → copied, message `ablage: import
  <id>`); re-running imports nothing; dirty tree refuses.
- cursors: `ack` writes `.ablage/cursors/<consumer>` with one line; `next` reads it;
  a two-line file and a conflict-marker file produce the naming-error message and a
  usage exit; `doctor` shows `<consumer>=<id>`.
- `show` first line is `dir: <abs path>`.

`cli/tests/contract.rs` and the fixtures are untouched — the item layout does not
change.

## Documentation to update

- `docs/superpowers/specs/2026-08-21-ablage-design.md`: the "Repository path" bullet
  and the cursor-storage text point here.
- `README.md`, `CLAUDE.md`: replace the `~/ablage` / `$ABLAGE_DIR` sentences with
  "the repository is the current directory; `ablage init` or `ablage clone` first".
- `skills/ablage/SKILL.md`: `cd` into the knowledge base instead of relying on
  `~/ablage`; the `doctor` repair hint becomes `ablage clone <url>` / `ablage init`.

## Out of scope

The Android app; any structure, tooling or conventions for the distilled part of the
knowledge base; moving or deleting raw items; a config file; multiple remotes.
