# Recovery

## `ablage pull` exits 3 with "push … rejected"
Another machine pushed `main` in between. `pull` already retried once with a
rebase. Run `ablage pull` again; if it still fails, `git status` in the knowledge base
— a cherry-pick in progress means a conflict, which the layout makes impossible
unless someone hand-edited `main`. `git cherry-pick --abort`, then `pull`.

## "main is pushed, but deleting inbox branches failed"
Harmless. `main` is correct; re-run `ablage pull` and the branches go away
(already-integrated items are recognised and skipped).

## Host key changed (on the phone)
The app refuses to push and says so. If the server really changed its key,
re-trust in the app's setup screen. If it did not, stop and find out why.

## `inbox/*` branches that are not item ids
`pull` warns and ignores them. Delete by hand if they are junk:
`git push origin --delete inbox/<name>`.

## The phone shows items pending for a long time
It has no network, or the key was removed from the forge. `ablage doctor` on
the computer shows whether `inbox/*` branches are arriving. The phone keeps
every unpushed item until it succeeds; nothing is lost by waiting.
