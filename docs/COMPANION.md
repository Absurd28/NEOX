# The NEOX companion hook

NEOX 0.1 has no assistant built in. It has one place where a companion (an assistant such as AIRA,
later) can connect. With no companion installed, the hook does nothing and NEOX works in full;
the tests check this on every platform.

## Desktop: a companion add-on

- A companion is a separate add-on whose id is on NEOX's list (`COMPANION_IDS` in
  `shared/addon/lib/companion.js`; today only `aira@airux.os`).
- The user must allow it in NEOX's panel. Until then NEOX answers
  `{"ok": false, "error": "companion-not-allowed"}`.
- Messages go through `browser.runtime.sendMessage("neox@neox.browser", message)`.
- Messages from any other add-on are ignored (no answer).

## Android: a companion app

- The service is `org.neox.browser/.CompanionService`. Bind to it with the intent action
  `org.neox.browser.COMPANION`.
- It is guarded by the signature permission `org.neox.browser.permission.COMPANION`, so only an app
  signed with NEOX's own key can bind.
- Talk to it with `android.os.Messenger`. Each request is a `Message` whose data `Bundle` holds the
  JSON text under `"json"`, with `replyTo` set. The answer comes back the same way.

## Protocol 1

| Request | NEOX 0.1 answers |
| --- | --- |
| `{"type": "hello"}` | `{"ok": true, "neox": "0.1.0", "protocol": 1, "commands": []}` |
| `{"type": "open", "url": …}` | `{"ok": false, "error": "not-available", "detail": …}` |
| `{"type": "search", "query": …}` | not available |
| `{"type": "read"}` (the current page's title, address and text) | not available |
| `{"type": "click", "target": …}` | not available |
| `{"type": "back"}` | not available |
| anything else | `{"ok": false, "error": "unknown-command"}` |
| text that isn't a JSON object | `{"ok": false, "error": "bad-message"}` |

`commands` in the hello answer lists the commands this NEOX runs. A companion must check it and must
not send a command that isn't listed. A later NEOX adds commands there.

When the commands are turned on, each one that changes a page (open, search, click, back) answers
with the page's new state (`url`, `title`, `loading`). That way a companion can check what happened
before it reports "done".
