# Security Policy

## Supported Versions

| Version | Supported |
| :--- | :---: |
| `1.2.x` (`main`) | ✅ Active |
| `< 1.2.0` | ❌ Upgrade to `1.2.x` |

## Security Architecture Highlights

- **Zero Telemetry by Default**: `bootfather.telemetry.enabled=false` out of the box; no code, logs, or workspace data is ever sent to third-party servers.
- **Fail-Closed Auth & SSRF Protection**: Management endpoints, MCP server endpoints, and outbound AI/Bridge connectors enforce strict Sa-Token authentication, path normalization, Host/Origin allowlists, and private-network SSRF blocking.
- **AI Privacy Guardrails**: Outbound LLM requests pass through automatic PII redaction (phone, ID card, email, bank card), prompt-injection detection, and JSqlParser read-only AST guards for ChatBI.
- **Enterprise Cryptography**: Built-in SM2 / SM3 / SM4 support for password hashing and sensitive credential encryption at rest.

## Reporting a Vulnerability

Please **do not** report security vulnerabilities through public GitHub issues.

Instead, send a detailed report to **yupi@yuyuanweb.com** with:

1. Affected module / endpoint / version;
2. Clear reproduction steps or proof-of-concept;
3. Potential security impact and suggested remediation (if any).

We will acknowledge your report within **2 business days** and coordinate a responsible disclosure timeline after shipping a verified fix.
