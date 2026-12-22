# Contributing to BootFather

Thank you for your interest in contributing to **BootFather**!

## Core Engineering Rules

1. **100% Clean-Room Originality**: All contributions must be original work. Never copy or port code, SQL schemas, or UI components from other scaffold projects. Only depend on legitimate MIT / Apache-2.0 upstream packages via Maven / pnpm, and keep `THIRD_PARTY_NOTICES.md` up to date.
2. **AI Anti-Corruption Layer (ACL)**: Only `bootfather-ai-adapter-springai` may import `org.springframework.ai.*` or `com.alibaba.cloud.ai.*`. Business modules must depend solely on `bootfather-core-spi` contracts (enforced by ArchUnit).
3. **Zero Silent Telemetry**: Never add outbound analytics, phone-home beacons, or silent crash reporters.
4. **Modern Vue 3.5+ TypeScript**: All frontend components in `ui-admin` must use `<script setup lang="ts">` with aligned `zh-CN` / `en-US` i18n keys.
5. **Dual-Database Parity**: Any database schema migration must keep MySQL 8 (`db/migration/mysql`) and PostgreSQL 17 (`db/migration/pg`) Flyway scripts aligned.

## Verification Before Submitting a PR

Run the full regression gate locally before opening a pull request:

```bash
./scripts/verify-all.sh
```

Use Conventional Commits for commit messages (e.g., `feat(core-ai): ...`, `fix(ui-admin): ...`).
