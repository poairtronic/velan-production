# Cloudflare R2 Setup Guide (Phase 20)

This guide documents the environment variables required for file storage and Cloudflare R2 (`STORAGE_TYPE=r2`) in Velan Production.

## 1. Environment Variables

| Variable | Default (`application.yml`) | Required when `STORAGE_TYPE=r2` | Description |
| :--- | :--- | :--- | :--- |
| `STORAGE_TYPE` | `disabled` | Yes (`r2`) | Storage backend mode: `disabled`, `local`, `memory` (tests), or `r2`. |
| `STORAGE_MAX_FILE_SIZE_BYTES` | `20971520` (20 MB) | Optional | Maximum upload size in bytes (`Q20-2`). |
| `STORAGE_PRESIGN_TTL` | `PT5M` (5 min) | Optional | Presigned `GET` URL expiration duration (`Q20-3`). |
| `STORAGE_MAX_FILES_PER_PRODUCT` | `20` | Optional | Maximum active drawing files per product (`Q20-10`). |
| `STORAGE_LOCAL_ROOT` | `./.data/files` | No (local mode only) | Root directory for `STORAGE_TYPE=local`. |
| `R2_ENDPOINT` | `""` | Yes | S3-compatible R2 endpoint URL (`https://<ACCOUNT_ID>.r2.cloudflarestorage.com`). |
| `R2_BUCKET` | `""` | Yes | Target R2 bucket name. |
| `R2_REGION` | `auto` | Optional | R2 signing region (keep `auto` unless Cloudflare specifies otherwise). |
| `R2_ACCESS_KEY` | `""` | Yes | R2 API token Access Key ID. |
| `R2_SECRET_KEY` | `""` | Yes | R2 API token Secret Access Key. |
| `STORAGE_CLEANUP_ENABLED` | `true` | Optional | Enables/disables the `STORAGE_DELETE` outbox cleanup scheduler (`Q20-24`). |
| `STORAGE_CLEANUP_BATCH_SIZE` | `50` | Optional | Max `STORAGE_DELETE` rows claimed per batch. |
| `STORAGE_CLEANUP_POLL_INTERVAL` | `PT5S` | Optional | Fixed delay between cleanup runs on dedicated single-thread scheduler (`Q20-27`). |
| `STORAGE_CLEANUP_BATCH_TIME_BUDGET` | `PT60S` | Optional | Per-batch time budget; remaining claimed rows are released back to `PENDING` when elapsed (`Q20-21`). |
| `STORAGE_CLEANUP_STALE_IN_FLIGHT_AFTER` | `PT5M` | Optional | Stale `IN_FLIGHT` recovery threshold (must be `> batchTimeBudget + 130s`). |
| `STORAGE_CLEANUP_LOCK_AT_MOST_FOR` | `PT4M` | Optional | ShedLock `lockAtMostFor` duration (must be `>= batchTimeBudget + 120s`). |

---

## 2. Where to Find Each Value in Cloudflare

1. **`R2_ENDPOINT`:**
   - Open **Cloudflare Dashboard → R2 Object Storage → Overview**.
   - Copy your **Account ID** (or the S3 API endpoint shown in bucket settings) and set:
     `https://<ACCOUNT_ID>.r2.cloudflarestorage.com`
   - Do **not** include the bucket name in `R2_ENDPOINT`; the backend enables path-style access automatically.
2. **`R2_BUCKET`:**
   - Open **R2 Object Storage → Create bucket** (or select an existing bucket) and copy the exact bucket name.
3. **`R2_REGION`:**
   - Leave as `auto` for Cloudflare R2.
4. **`R2_ACCESS_KEY` & `R2_SECRET_KEY`:**
   - Open **R2 Object Storage → Manage R2 API Tokens → Create API token**.
   - Grant **Object Read & Write** permissions, scoped to the target bucket only (least privilege).
   - Copy the **Access Key ID** into `R2_ACCESS_KEY` and the **Secret Access Key** into `R2_SECRET_KEY` immediately (Cloudflare only shows the secret once).

---

## 3. Security & Environment Hygiene

- **Never commit real keys or `.env` files.** Keep real credentials only in local `.env` (gitignored) or deployment secret managers (e.g., Render environment variables).
- **Use a separate staging bucket** (for example `velan-production-drawings-staging` for staging/gate smoke tests and `velan-production-drawings` for production) so test uploads and deletes never touch production drawings.
- **Fail-fast validation:** Starting the backend with `STORAGE_TYPE=r2` and any missing `R2_ENDPOINT`, `R2_BUCKET`, `R2_ACCESS_KEY`, or `R2_SECRET_KEY` fails startup validation immediately without making any network call.
