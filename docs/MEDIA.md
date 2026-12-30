# Private media and quarantine

## Scope

The [Java library](../media-core/pom.xml) is packaged into each participating service. Authorization, associations, audit records and transactions stay in the owning service. There is no shared media database, public bucket, public download URL or cross-service query. Use synthetic fixtures only.

| Service | Storage and reads | Controls |
|---|---|---|
| Identity · FR-01-05 | Seller PDF/JPEG/PNG up to 10 MiB. The original stays in quarantine. An ADMIN with seller.review can open a pending application other than their own. | Match actual MIME, validate images up to 16 MP and 8192 per side, reject encrypted PDFs, AcroForms, opening actions and documents over 25 pages. Review renders one scanned page as PNG. Crop boxes over 2000 points per side are refused. |
| Civic · FR-02-01/02/03, FR-04-02/04 | Complaint, before, after and flag evidence remain private. A complaint owner, current assigned worker or civic.read administrator can request an attached image. | Bind complaint and file IDs, verify original digest, rescan and re-encode. Up to 5 MiB, 12 MP and 8192 per side. |
| Commerce · FR-05-01 | Store only a sanitized PNG up to 1024 pixels per side. Unattached previews are seller-only. Citizens can view images of active products. | JPEG/PNG up to 5 MiB, 6 MP and 8192 per side. Server checks current product and seller at read. |
| Community · FR-10-01/04 | Store sanitized PNGs. Author-only drafts, current post visibility and private-group membership apply. Participation evidence stays inaccessible through post media. | JPEG/PNG up to 5 MiB, 4 MP and 4096 per side. Re-encode displayed images. Archive or hide blocks access. |
| EcoMate · FR-07-02 | No persistent object storage. Keep the bounded multipart input in memory, use existing owner-bound temporary tokens and retain only explicitly allowed synthetic provider fixtures in the short-lived cache. | JPEG/PNG up to 5 MiB, 4 MP and 4096 per side. Preserve the [classification limits and expiry](ECOMATE.md). No new image forwarding. |

Views use the authenticated Gateway session on each GET. No bearer download links are issued, so copying a URL never grants access. Seller and Civic previews close after 60 seconds in React. This timer limits display time, not session lifetime. Responses are PNG only with no-store and nosniff. Re-encoding drops metadata, without obscuring identifying details in the pixels. Quarantined originals are never sent to browsers. Document and evidence views record actor, operation and target. Upload budgets are per service process and account, 30 attempts per UTC minute, in addition to request and domain limits.

## Service settings

Use the [Windows setup](LOCAL_SETUP_WINDOWS.md) or build from the repository root with Maven. For a single affected module use `./mvnw -pl services/identity-service -am package` and substitute the service as needed. Include -am for the library. Existing standalone Maven commands that omit -am need a matching local library install.

- MEDIA_STORE=local uses private directories outside static assets. Set IDENTITY_MEDIA, CIVIC_QUARANTINE, MARKET_IMAGES and COMMUNITY_MEDIA separately. Defaults reside under target and are disposable. Use durable private roots before cleaning build artifacts. POSIX directories must be owner-only. Windows uses owner-only NTFS ACLs provisioned by the launcher. Never share a root across services.
- MEDIA_SCAN=local is development validation only. It permits quarantining private originals and using re-encoded product and community images. **Private previews return 503 in this mode.** Metadata-only seller decisions remain available for synthetic development. Do not make real decisions on this basis.
- MEDIA_SCAN=clamd requires a trusted, separately managed ClamAV daemon on 127.0.0.1 with MEDIA_CLAMD_PORT defaulting to 3310. Configure current signatures, a stream limit of at least 10 MiB, archive limits and alerts on exceeded scan limits. Keep the port private. The client sends INSTREAM with bounded concurrency and a deadline. Only an exact clean response permits processing. FOUND rejects the file. Unknown, truncated, missing, overloaded and timed-out scanners fail closed. Private reads require another clean result. Rejected uploads are discarded. No malware samples are retained.
- MEDIA_STORE=s3 also requires scanning. Inject MEDIA_S3_ENDPOINT (HTTPS origin without path or trailing slash), MEDIA_S3_BUCKET, MEDIA_S3_REGION, MEDIA_S3_ACCESS_KEY and MEDIA_S3_SECRET_KEY into the owning service only. The path-style adapter signs GET, PUT and DELETE requests with SigV4. Grant only that service's prefix (identity/, civic/, commerce/ or community/). Enforce block-public-access, encryption at rest, version lifecycle, restricted network egress and independent credentials. No browser credentials, redirects, listing or automatic data migration. Session credentials and virtual-host-only endpoints are unsupported. No production provider was contacted.

## Lifecycle and recovery

Flyway adds media_journal to Identity V5, Civic V4, Commerce V5 and Community V3. Existing Identity and Community blob rows remain readable through the same authorization checks. New rows reference objects. Existing Civic and Commerce files retain their old keys and paths. Keep original roots and storage credentials available. Changes to bucket or endpoint cannot silently redirect existing S3 reads.

1. A durable STAGED record precedes the write. A random object key, owning media ID, backend identity, SHA-256 and timestamps support reconciliation. The owning transaction claims the row, verifies a read-back and commits LINKED together with the domain record. A failed write or rollback leaves STAGED. Allow a spare database connection for independent journal commits. Storage latency can extend the owning transaction.
2. Every hour the service processes up to 50 candidates. Uncommitted staged objects become eligible after 24 hours. MEDIA_UNATTACHED_DAYS=0 disables expiry of linked uploads. A positive integer enables expiry only for new, still-unattached objects. The owner checks references during deletion. Application, complaint, product, post and participant associations prevent cleanup. Existing blobs, legacy files and unknown files are excluded.
3. A committed REMOVING state precedes physical deletion. Failures remain retryable. DELETED retains an audit tombstone. Inspect phase counts and oldest timestamps locally. Restore the correct credentials, private mount or original version from protected backups before retrying. Missing or changed objects fail closed. Never edit a checksum to match unexpected content. Do not remove attached evidence or legal holds through orphan cleanup.

Production decisions remain on attached-file retention, erasure and legal holds, backup recovery, replicated quotas, PDF sandboxing, key rotation and access monitoring. Real ClamAV, deployed S3 policies, native Windows and MySQL migration behavior require external validation.

## Focused evidence · 2026-12-29

Run from the repository root with Java 21 and cached dependencies.

```sh
./mvnw -o -pl services/identity-service,services/civic-service,services/commerce-service,services/community-service,services/ecomate-service -am -Dtest=MediaTest,ApplicationTest,PolicyTest,EvidenceTest,CommunityTest,InferenceTest -Dsurefire.failIfNoSpecifiedTests=false verify
python3 scripts/check-media.py
node scripts/check-design.mjs
node --test scripts/windows/stack.test.mjs
cd frontend
npm test -- src/features/media src/features/community/Community.test.tsx src/features/ecomate/EcoMate.test.tsx
./node_modules/.bin/tsc --noEmit
```

The focused reactor passed 40 tests (4 library, 8 Identity, 7 Civic, 7 Commerce, 8 EcoMate, 6 Community). Tests cover anonymous reads, Civic actor isolation, content mismatches, metadata stripping, quotas, simulated scanner findings and errors, rollback recovery, digest mismatches, retention and protected associations. The Linux probe uses OpenSSL, keytool and the Maven test classpath to check signed operations against an isolated TLS fixture and render a synthetic PDF after a simulated clean response. The loopback fixture checks signature, read-back, delete and missing-object behavior. These probes do not establish real malware detection or provider interoperability. Six frontend tests, TypeScript, five Windows launcher checks and the 198-operation design check passed. No live browser-to-MySQL media workflow or external provider was exercised.
