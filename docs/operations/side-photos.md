# Reading side photos

Apply V265 before starting the new Core. Drain older writers first: they do not know about reservations.
The migration adds nullable request keys and counts pre-existing photos at the old maximum of 5 MiB;
it does not rewrite object keys or delete files. Do not roll back Core while uploads are pending.

Uploads and stored thumbnails accept PNG/JPEG only, up to 8192 pixels per side and 20 million pixels.
Intake and side photos keep the 5 MiB compressed limit. Diagnosis thumbnails keep the 10 MiB limit.
Two image decoders per JVM share a non-blocking gate; saturation returns HTTP 429.

For a farm, pending photos may use 256 slots and 640 MiB, including at most 64 slots and
160 MiB per user. Each request reserves both count and actual encoded bytes before writing.
Reservations and unclaimed photos count until sent or removed. A successful upload waits
24 hours for readings. Interrupted reservations wait up to 15 minutes for expiry.

Retry with the same Idempotency-Key, cow, angle and bytes. The key belongs to the farm and user.
A changed request returns 409. A concurrent identical request may return 503 while the first
upload is still running. Once an unsent photo is removed or expired, a retry gets a new object
key, so deletion of the old temporary object cannot affect the new one.

Set `app.readings.side-photo-expiry-dry-run=true` to report the expired count without deleting
rows or enqueuing files. The normal worker runs every 10 minutes by default and handles 200 rows
per batch. It only claims expired rows not linked to a task and queues their temporary keys
in the same transaction. The existing diagnosis cleanup worker retries object deletion separately.
Dry run does not pause that independent queue or affect explicit user removals.

This is a database-driven sweep. It does not enumerate a storage bucket or remove untracked
objects from older releases. Reconcile any pre-upgrade inventory separately before authorizing deletion.
