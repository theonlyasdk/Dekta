# Dekta wire protocol v1

Dekta uses one UTF-8 JSON object per WebSocket text message over TLS on `/deck`. The default TCP port is 48261. There is no plaintext endpoint. Binary messages are unsupported. All messages include integer `v: 1` and a string `type`. There is no batch envelope. Unknown fields may be ignored. Unknown message types, unsupported versions and invalid fields are errors.

## Discovery and transport

The host advertises DNS-SD service `_dekta._tcp.local.`, using its stable host ID as the instance name. The SRV port and IPv4 A records give candidate addresses. TXT fields are `id` (host ID) and `v` (protocol version as text). Discovery supplies addresses only. It never changes a saved pin, device ID or token.

A pairing QR encodes the following JSON directly. All keys shown are required.

```json
{"v":1,"type":"pairing","host_id":"8a813a87bf9d44158ea978087b5408976","addresses":["192.168.1.20"],"port":48261,"fingerprint":"2cf24dba5fb0a30e26e83b2ac5b9e29e1b161e5c1fa7425e73043362938b9824","device_id":"fb4a53060d504100a416e356259147cc","token":"64 lowercase hexadecimal digits"}
```

`addresses` contains private or link-local IPv4 addresses. The client can also try the same port on `127.0.0.1` for a local `adb reverse` mapping. A USB pairing QR has the optional field `"transport":"usb"` and an empty `addresses` array. The host creates the reverse mapping before generating the QR and accepts the USB invitation only over loopback. A client using a USB pairing connects to loopback and skips DNS-SD. The Android app authenticates the peer by matching the SHA-256 digest of the full DER-encoded leaf certificate against `fingerprint` before sending any application data. The pinned certificate is the host identity for every address. A mismatched, expired, missing or changed certificate fails closed. The Windows host accepts only private, link-local, or loopback IPv4 peers.

`host_id` and `device_id` are 32 lowercase hexadecimal digits. `token` is 32 cryptographically random bytes encoded as 64 lowercase hexadecimal digits. A QR grants one candidate device credential for 120 seconds. Generating a QR invalidates any unused QR. The host displays the candidate's name and requires an explicit approval. Approval registers that credential. Denying the pairing consumes the QR. A registered credential remains valid until revoked.

## Android to Windows

| Type | Fields |
| --- | --- |
| `hello` | `device_id`: ID, `token`: credential, `name`: nonblank string up to 48 characters. Must be first. |
| `press` | `id`: interaction ID, `action`: action object. Executes once per matched press/release pair. |
| `release` | `id`: the interaction ID sent by `press`. Clears the active press. |
| `slider` | `id`: interaction ID, `action`: a `volume` or `app_volume` action in `set` mode, `value`: number in [0, 1]. This value takes precedence over `action.value`. |
| `request_state` | No fields. Requests the current snapshot. |

An interaction ID is a nonempty string of at most 64 ASCII characters using letters, digits, hyphens and underscores. The host forgets active interactions on disconnect. Actions run in message order within an interaction stream. A sequence executes serially but does not block other independent presses or fader changes. Each authenticated connection accepts a burst of 80 messages and replenishes at 50 messages per second. Maximum client message size is 65,536 bytes. The host closes unauthenticated connections after five seconds unless a pairing is awaiting approval.

### Action objects

Each object has a string `kind` plus the fields below. Volume values are normalized. All fields are required unless marked optional.

| Kind | Fields and semantics |
| --- | --- |
| `hotkey` | `keys`: ordered list of 1–8 Windows virtual-key codes (integers 1–254). Press in order and release in reverse order. |
| `text` | `text`: string up to 2,048 UTF-16 code units. Types Unicode into the focused window. |
| `launch` | `target`: app, path or URL, up to 2,048 characters. Windows resolves the target. |
| `media` | `operation`: `play_pause`, `next`, `previous`, `stop`. |
| `volume` | `operation`: `set`, `up`, `down`, `mute`. `value` is optional and defaults to 0.05. For `set` it is the absolute level. For `up` and `down` it is the step. `mute` toggles output mute. |
| `app_volume` | Same as `volume` with `app`, a case-insensitive executable basename, up to 260 characters. Applies to matching sessions on the current output. |
| `mic_mute` | Toggles the default input endpoint mute. |
| `output` | `device`: active endpoint ID from `state.outputs`, up to 512 characters. Sets all Windows output roles. |
| `command` | `program`: executable path or name up to 2,048 characters, `args`: array of at most 32 strings of at most 2,048 characters each, optional `cwd`: working directory path up to 2,048 characters. Direct process launch using the Windows host account. To run a script, specify its interpreter and arguments. |
| `window` | `operation`: `minimize`, `maximize`, `restore`, `close`. Applies to the foreground window. |
| `power` | `operation`: `lock` or `sleep`. |
| `sequence` | `steps`: 1–32 action objects, no nested sequences. Total delay at most 30 seconds. Stops at the first failed step, or if the device is disconnected, revoked or paused. |
| `delay` | `ms`: integer from 0 to 10,000. Valid only inside a sequence. |

Navigation is local to the Android deck. Toggles bind to actual host state when applicable. Custom toggles can use separate on/off actions and remember their state on the phone.

## Windows to Android

| Type | Fields |
| --- | --- |
| `pairing_pending` | No fields. Wait for a host decision. |
| `welcome` | `host_id`: ID. Authentication succeeded. Followed by a snapshot. |
| `state` | `volume`: number in [0, 1] or null, `muted`, `mic_muted`: booleans or null, `paused`: boolean, `output_id`: active ID or null, `outputs`: array of `{"id":"…","name":"…"}`, `apps`: array of `{"app":"app.exe","volume":0.5,"muted":false}`. |
| `stats` | `cpu`, `ram`, `gpu`: numbers in [0, 1] or null if unavailable. `rx_bps`, `tx_bps`: nonnegative bytes per second. `ram_used_bytes`, `ram_total_bytes`: nonnegative byte counts, 0 when unavailable. `cpu_mhz`: current CPU clock in MHz, 0 when unavailable. `disk_free_bytes`, `disk_total_bytes`: nonnegative byte counts across fixed disks, 0 when unavailable. `uptime_secs`: host uptime in seconds. `session_rx_bytes`, `session_tx_bytes`: bytes received and sent since the host started. Optional enriched fields: `cpu_cores`, `cpu_brand`, `swap_used_bytes`, `swap_total_bytes`, `gpu_engine`, `disks` (array of `{"mount":"C:","name":"Windows","free_bytes":…,"total_bytes":…,"kind":"SSD","file_system":"NTFS"}`). |
| `now_playing` | `title`, `artist`: strings, `playing`: boolean, `art`: base64 JPEG/PNG data or null. Empty title and artist clear the display. |
| `foreground_app` | `name`: case-insensitive executable basename or empty string. |
| `action_applied` | `id`: interaction ID of a successfully completed `press`, including all steps of a sequence. Used for state feedback on custom toggles. |
| `error` | `code`: stable machine-readable string, `message`: short user-facing text, `id`: optional interaction ID. |

Error codes are `bad_message`, `unauthorized`, `pairing_denied`, `pairing_expired`, `revoked`, `paused`, `rate_limit`, `busy`, `invalid_action`, and `action_failed`. Authentication errors terminate the connection. Once authenticated, the phone may request a snapshot at any time. State, media and foreground are sent on changes and after a state request. Stats update approximately once per second while a phone is connected. WebSocket ping/pong keeps idle sessions alive. The Android app retries transient disconnects with bounded exponential backoff and does not replay actions after reconnecting.

One host can serve multiple authenticated clients at once. Each phone pairs independently and receives the same host telemetry. Interaction IDs are scoped to each connection. On orderly host exit, the host sends `error` with code `host_disconnected` before closing each authenticated connection. Clients treat this as transient and retain their pairing for reconnecting.

The optional `stats` fields `cpu_temp_c` and `gpu_temp_c` report sensor temperatures in degrees Celsius. The host omits either field when it has no valid reading.

Performance detail fields in `stats` are optional. `cpu_detail` includes `physical_cores`, `logical_usage` (one fraction in [0, 1] per logical processor), and the system-wide `processes`, `threads`, and `handles` counts. `ram_detail` includes `available_bytes`, `system_cache_bytes`, `commit_used_bytes`, `commit_limit_bytes`, `commit_peak_bytes`, `paged_pool_bytes`, and `nonpaged_pool_bytes`. Each item in `gpu_adapters` contains the adapter name, dedicated and shared memory totals and usages in bytes, the adapter's `usage` fraction, and `engines` containing engine names and usage fractions. Unavailable GPU usage readings are null. GPU memory usage is sampled at the adapter level.
