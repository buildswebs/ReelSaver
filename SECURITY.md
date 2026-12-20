# Security Policy

## Reporting a Vulnerability
If you find a security issue in Reel Saver, please **do not** post sensitive details (such as session cookies, tokens, or personal data) in a public issue.

Open a private security advisory on GitHub (**Security → Advisories → Report a vulnerability**) with:
- A short description of the issue
- Steps to reproduce
- App version (found in **Settings → About**)

## Security Practices
- Reel Saver never asks for or stores your Instagram password.
- Login session cookies live strictly inside Android's WebView cookie jar on your device.
- Backups are disabled (`allowBackup="false"`) so app data is not copied off your phone.
- All network traffic is restricted to HTTPS only.
- Diagnostics and crash logs are stored locally only and automatically redacted of cookies and tokens.
