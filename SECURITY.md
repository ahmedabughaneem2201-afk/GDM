# Security Policy

## Supported Versions

| Version | Supported |
|---|---|
| `0.32.x-alpha` (`GDM`) | Yes |
| `< 0.31.x-alpha` | Upgrade to latest release |

## Reporting a Vulnerability

Please **do not** open a public issue for security vulnerabilities, signing issues, credential leaks, or path-traversal bugs.

Instead, report vulnerabilities privately via **GitHub Security Advisories** at:
<https://github.com/ahmedabughaneem2201-afk/GDM/security/advisories/new>

Include:
- Affected version and Android API level
- Steps to reproduce or proof of concept
- Potential impact

## Security Guarantees
- **Fail-closed distribution signing:** Release builds refuse to sign with random debug keys if the approved external keystore is missing.
- **Verified delta updates:** `.adm8` patches verify package ID, base version code, base APK SHA-256, target APK SHA-256, and signing certificate before installation.
- **Strict secret hygiene:** No keystores, API tokens, cookies, or authorization headers are stored in Git or logged in Logcat.
- **Private notifications:** Optional `VISIBILITY_PRIVATE` mode redacts filenames, URLs, and thumbnails on lock screens.
