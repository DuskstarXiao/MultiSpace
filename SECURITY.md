# Security Policy

## Scope & Intended Use
MultiSpace is an open-source, clean-room Android standalone-shell virtualization and privacy sandbox built for:
- Running multiple legitimate personal/work accounts on a single device with OS-level UID isolation;
- Privacy hygiene (hardware-backed AES-256-GCM vault, isolated zero-trace browser, app lock, local simulated call);
- Developer testing (configurable container-scoped environment parameters, interactive map/route simulation, and Xposed lifecycle tracing).

MultiSpace is **not** intended for bypassing anti-cheat, anti-fraud, attendance verification, or DRM protections.

## Security Architecture Highlights
- **Signature-Verified IPC Bridge**: Every `ShellBridgeProvider` call verifies the caller's UID package name and SHA-256 signing certificate against manifest metadata embedded at repackaging time (`SignatureGuard`).
- **Per-Device Ephemeral Signing**: Clone shells are signed on-device with a locally generated RSA-2048 keystore (`LocalKeystoreManager`), never a shared hardcoded release key.
- **Hardware Keystore Encryption**: Private Vault files are encrypted via Android Keystore AES-256-GCM (`VaultCryptoManager`).
- **Process-Isolated Incognito Browser**: `PrivacyBrowserActivity` runs in an isolated `:browser` process with dedicated WebView suffix and tears down its process upon exit.

## Reporting a Vulnerability
If you discover a security vulnerability (such as an IPC authorization bypass, sandbox path traversal, or vault crypto flaw), please open a private security advisory on GitHub instead of filing a public issue.
