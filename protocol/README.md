# Shared Protocol

The active control protocol is the Android-hosted Web UI plus WebSocket:

- HTTP assets and WebSocket are same-origin.
- WebSocket subprotocol: `ble-peripheral.v1`.
- Text Frames: JSON requests, responses and events.
- Binary Frames: `.zip` plugin package chunks.

See `../docs/control-protocol.md`.

`proto/` and `schemas/` remain reserved for future versioned schemas or alternate transports.
