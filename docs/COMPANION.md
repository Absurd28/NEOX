# The NEOX companion hook

NEOX has no assistant built in. It has one place where a companion (an assistant such as AIRA) can
connect. With no companion installed, the hook does nothing and NEOX works in full; the tests check
this on every platform.

## Desktop: a companion add-on

- A companion is a separate add-on whose id is on NEOX's list (`COMPANION_IDS` in
  `shared/addon/lib/companion.js`; today only `aira@airux.os`).
- The user must allow it in NEOX's panel (Companion apps). Until then NEOX answers every message with
  `{"ok": false, "error": "companion-not-allowed", "protocol": 1}`.
- Messages go through `browser.runtime.sendMessage("neox@neox.browser", message)`.
- Messages from any other add-on are ignored (no answer).
- Commands run one at a time, in the active tab of the user's last normal window (a new window if
  none is open). They never run in a private window, so Tor browsing is out of a companion's reach.

## Android: a companion app

- The service is `org.neox.browser/.CompanionService`. Bind to it with the intent action
  `org.neox.browser.COMPANION`.
- It is guarded by the signature permission `org.neox.browser.permission.COMPANION`, so only an app
  signed with NEOX's own key can bind.
- Talk to it with `android.os.Messenger`. Each request is a `Message` whose data `Bundle` holds the
  JSON text under `"json"`, with `replyTo` set. The answer comes back the same way.
- NEOX for Android answers `hello` and runs no commands yet (`"commands": []`).

## Protocol 1

`commands` in the hello answer lists the commands this NEOX runs. A companion must check it and must
not send a command that isn't listed. NEOX 0.1.1 on desktop runs all five; NEOX 0.1.0 and NEOX for
Android run none.

| Request | Answer |
| --- | --- |
| `{"type": "hello"}` | `{"ok": true, "neox": "0.1.1", "protocol": 1, "commands": ["open", "search", "read", "click", "back"]}` |
| `{"type": "open", "url": "…"}` | the page's new state (below). Only `http` and `https` addresses; `example.com/x` means `https://example.com/x` |
| `{"type": "search", "query": "…"}` | the new state and `"engine"`: the search engine the user chose in NEOX (1 to 500 characters) |
| `{"type": "read"}` | the state, `"text"` (the page's visible text, at most 20,000 characters), `"truncated"`, and `"links"` (up to 20 `{text, href}`) |
| `{"type": "click", "target": "…"}` | clicks the one visible link or button labelled `target` (an exact label first, then one that contains it), then the new state and `"clicked"`; 1 to 200 characters |
| `{"type": "back"}` | goes back one page in that tab, then the new state |
| a command this NEOX doesn't run | `{"ok": false, "error": "not-available", "detail": "…"}` |
| a wrong or missing argument | `{"ok": false, "error": "bad-argument", "detail": "…"}` |
| anything else | `{"ok": false, "error": "unknown-command"}` |
| something that isn't a JSON object | `{"ok": false, "error": "bad-message"}` |

The page's state is `{"ok": true, "url": "…", "title": "…", "loading": false}`. NEOX waits up to 30
seconds for the page to load; `"loading": true` means it was still loading then. A companion checks
the state before it tells anyone a page is open.

Errors while running a command:

| Error | When |
| --- | --- |
| `not-found` | `click`: no visible link or button has that label, or the tab shows a NEOX page |
| `ambiguous` | `click`: several do; `"candidates"` lists up to five labels. NEOX never guesses |
| `failed` | anything else, for example `back` with no earlier page; `"detail"` says what |

`read` on a NEOX page (NEOX Home, settings) answers with its address and title and `"text": ""`.
