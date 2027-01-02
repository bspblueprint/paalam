# Paalam

A file manager for Android with a client for SMB, SFTP, NFS and FTP, an FTP server and a DLNA media server.
"Paalam" (பாலம்) means bridge.

| Tab | What it does |
|---|---|
| Files | Storage overview, lists by kind, browse, search, copy, move, rename, delete, zip and unzip, share. Pictures open here: swipe for the next, pinch to zoom, **Edit** to crop, turn or make smaller. Edits are saved as a copy |
| Videos | Tap a video to play it here: tap the sides to skip, swipe for volume and brightness. **Make smaller** saves a smaller copy and keeps the original, in best, balanced or smallest quality |
| Network | Save servers (PC, NAS, router) and open them over SMB (Windows, Samba, most NAS boxes), SFTP, NFS or FTP. Downloads and uploads run one after another in the background, go on where they stopped after a broken connection, and can be paused |
| Share | **Play on TV or in a browser** (DLNA, for VLC on a Fire Stick, and web pages that any phone or PC opens by scanning a QR code) and **Access from a PC** (FTP server, for all files or one folder). Works on Wi-Fi, on the phone's own hotspot, and on both at once |
| Settings | Hidden files, app updates |

If VLC on the TV doesn't list the phone under Browse, Local Network, open **Streams** there and type the
address Paalam shows under **Play on TV or in a browser** (`http://…:8895/tv.m3u`). It needs no search, only that the TV can reach
the phone.

## Safety

- Both servers are off until switched on, only answer devices on the same Wi-Fi or the phone's
  hotspot, and never use mobile data. Each network gets its own server, bound to that network's address.
- Sharing that is on follows the phone to another Wi-Fi or its hotspot, and stops after 5 minutes without either.
- The FTP server always needs a password and is read-only unless that is switched off. FTP is not encrypted.
- DLNA and the web pages have no passwords: anyone on the Wi-Fi can play and download what the chosen folders hold while it is on.
- SFTP is encrypted. Paalam remembers a server's identity at the first visit and refuses to connect if it changes.
- SMB version 1 is never used. NFS has no passwords and no encryption, and works with version 3 only.
- Saved passwords and private keys are locked with the phone's key store.

## Building

GitHub Actions builds the app (`.github/workflows/build.yml`). Builds from `main` are published as releases.
Add a `KEYSTORE_PASSWORD` secret (16 or more characters) so that every release is signed with the same key.

`tools/desktop` builds the logic, the tests and pictures of the screens on a computer without the Android SDK:

    cd tools/desktop && gradle test shots
