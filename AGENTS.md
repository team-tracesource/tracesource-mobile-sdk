# Working here

- The API contract is `openapi/scheduling.yaml`, a copy. Change it in the design repository first.
- Logic goes in `core` or `scheduling`. Screens hold no logic: both draw `MyShiftsPresenter`'s state.
- Swift never sees Kotlin types. A new call needs a bridge in `apple/` that returns a `BridgeResult`, so no Kotlin exception can reach Swift.
- New products join the `TraceSourceKit` binary. Never build a second one.
- Never put ids, tokens, names or answer bodies in logs, exception messages or causes.
- Keep the "What is built on the server" table in the README true.
- Before committing, run the four commands under "Work on it" in the README.
