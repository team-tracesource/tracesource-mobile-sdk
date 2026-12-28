# Working here

- The API contracts in `openapi/` are copies. Change them in the design repository first.
- Logic goes in `core`, `scheduling` or `tracesight`. Screens hold no logic: both phones draw the state of `MyShiftsPresenter` or `CheckFlow`.
- One look: every ready screen takes `TraceSourceTheme`, from `ui` or `TraceSourceUI`. Add no second one.
- Camera code stays in `tracesight-camera` and the Swift target `TraceSight`. Scheduling must never bring it in; `:scheduling-ui:hasNoCamera` fails if it does.
- The phone never says pass or fail, and texts make no claim about accuracy. Say "region".
- `tracesight-testing` is for tests, the mock and the sample. It is never published.
- Swift never sees Kotlin types. A new call needs a bridge in `apple/` that returns a `BridgeResult`, so no Kotlin exception can reach Swift.
- Phones are shared. A model empties itself at `awaitSignOut`, and a SwiftUI screen takes its `.id` from `sessionID`.
- Work that waits on the phone is counted in an `UnsentFile`, or signing out loses it without a word.
- New products join the `TraceSourceKit` binary. Never build a second one.
- Never put ids, tokens, names or answer bodies in logs, exception messages or causes.
- Keep the "What is built on the server" table in the README true.
- Before committing, run the five commands under "Work on it" in the README.
