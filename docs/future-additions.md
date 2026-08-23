# Future additions

Ideas we agreed are worth doing later, each with the context of the decision, so
they can be picked up without re-deriving why. Nothing here is committed work.

## Share overlay style

**Today:** a dialog card. `ShareActivity` uses a translucent floating dialog
theme; the sharing app stays visible and dimmed behind a Compose card.

**Future:** a user-selectable style in Setup, with "Bottom sheet" as the second
option — a Material bottom sheet sliding up from the bottom edge, the way the
system share sheet does.

**Trade-offs:** the bottom sheet reads as more native and puts the controls
under the thumb; against it, it needs an entry/exit animation and a defined
behaviour for a swipe-dismiss that arrives while the save is running (the save
must not be cancellable once the objects are being written). The dialog card has
neither problem, which is why it ships first.

**Implementation hook:** `ShareScreen`'s content composable is
container-agnostic by design — it takes state and callbacks and knows nothing
about its container. Adding the option is: a `ShareContainer` choice (dialog
card / bottom sheet) wrapping that same content, plus a setting in
`SettingsRepository` and a control in `SetupScreen`.
