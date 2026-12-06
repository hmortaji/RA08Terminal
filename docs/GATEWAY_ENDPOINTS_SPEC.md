# RA08 Terminal: gateway endpoints needed

Status: proposal, revision 2. Not compared with smart-gateway-service yet (the folder was not readable
from the dev Mac).

Decision from the product owner: the gateway sends **photo blob URIs**. The terminal downloads each
photo and enrols the face embedding on the device. The gateway does not compute or send embeddings.

Existing in smart-gateway-service:
`GET /api/gateway/edge/acu/configuration?gatewayId=&deviceSerial=` returns `clientId`, `secretKey`, `gatewayId`, `serial`,
`environment`, `host` (the Azure IoT Hub host) and `config`. The terminal calls it on every start: it sends the secret key
as a bearer token on the endpoints below and uses it, with `host` and the gateway id as device id, to connect to IoT Hub.
DibaIoTApp does not call this endpoint: its IoT Hub host, device id and key are typed into its settings dialog.

All endpoints are scoped by `gatewayId` and `deviceSerial`, use the same auth header as the
configuration endpoint, and return JSON. Times are UTC ISO-8601.

## 1. Sync people, photos and rules

`GET /api/gateway/edge/terminal/sync?gatewayId=&deviceSerial=&since=<cursor>`

`since` is the `cursor` from the previous response, empty on first sync. The server returns only changes
after that cursor.

```json
{
  "cursor": "opaque-string",
  "fullResync": false,
  "people": [
    {
      "personId": "p-123",
      "name": "Jane Doe",
      "status": "active",
      "validFrom": "2026-11-01T00:00:00Z",
      "validTo": null,
      "photos": [
        {
          "photoId": "ph-1",
          "uri": "https://<storage>.blob.core.windows.net/faces/p-123/ph-1.jpg?<sas>",
          "uriExpiresAt": "2026-11-08T12:00:00Z",
          "version": "etag-or-sha256",
          "contentType": "image/jpeg"
        }
      ],
      "rules": ["r-1"]
    }
  ],
  "removedPersonIds": ["p-9"],
  "removedPhotoIds": ["ph-7"],
  "rules": [
    { "ruleId": "r-1", "days": ["MON","TUE","WED","THU","FRI"], "from": "07:00", "to": "19:00", "timezone": "Asia/Dubai" }
  ],
  "removedRuleIds": []
}
```

Requirements on the gateway:
- `version` must change whenever the photo bytes change. The terminal re-downloads and re-enrols only
  when `photoId` is new or `version` differs from what it enrolled.
- Blob URIs should be time-limited read links (for example SAS) so photos are not public. The terminal
  downloads right after sync. If a link has expired or returns 403, the terminal calls endpoint 1c.
- `fullResync: true` tells the terminal to clear its local face database and enrol everything again.
- Keep photos at a sensible size. A face photo of about 640 to 1280 px on the long side, JPEG, is enough.
  Very large photos slow enrolment on the device.

### 1b. Report enrolment results

`POST /api/gateway/edge/terminal/enrolment-results`

The device may reject a photo (face not found, too blurred, too dark, pose too extreme, face too small).
The gateway needs to know, so an admin can upload a better photo instead of the person failing silently
at the door.

```json
{
  "gatewayId": "gateway-001",
  "deviceSerial": "ABC123XYZ",
  "results": [
    { "personId": "p-123", "photoId": "ph-1", "version": "etag", "status": "enrolled" },
    { "personId": "p-124", "photoId": "ph-2", "version": "etag", "status": "rejected",
      "reason": "blur", "details": { "blur": 0.91, "brightness": 55, "pitch": 12, "roll": 3, "yaw": 41 } },
    { "personId": "p-125", "photoId": "ph-3", "version": "etag", "status": "download_failed", "reason": "http_404" }
  ]
}
```

`status`: `enrolled`, `rejected`, `download_failed`, `error`.
`reason` values for `rejected`: `no_face`, `multiple_faces`, `blur`, `brightness`, `pose`, `small_face`, `occlusion`.
Response: `{ "accepted": N }`. The server should show a per-person, per-device enrolment state.

### 1c. Refresh expired photo links

`POST /api/gateway/edge/terminal/photo-links`
Body: `{ gatewayId, deviceSerial, photoIds: ["ph-1","ph-2"] }`
Response: `{ "photos": [ { "photoId": "ph-1", "uri": "...", "uriExpiresAt": "..." } ] }`

## 2. Report access events

`POST /api/gateway/edge/terminal/events`

Batch upload of door decisions. The terminal queues events locally and retries until the server accepts
them, so the server must be idempotent on `eventId`.

```json
{
  "gatewayId": "gateway-001",
  "deviceSerial": "ABC123XYZ",
  "events": [
    { "eventId": "uuid-generated-on-device", "occurredAt": "2026-11-01T08:15:30Z",
      "type": "face_granted", "personId": "p-123", "score": 82.5, "reason": null,
      "doorOpened": true, "snapshot": null }
  ]
}
```

`type`: `face_granted`, `face_denied` (reason: `unknown_face`, `outside_schedule`, `expired`,
`liveness_failed`), `door_opened_remote`, and `door_forced` if tamper or exit wiring is added later.
Response: `{ "acceptedEventIds": ["..."] }`. Anything not listed is retried.
Snapshots of denied attempts are off by default for privacy.

## 3. Heartbeat and remote commands

`POST /api/gateway/edge/terminal/heartbeat`

Body: `{ gatewayId, deviceSerial, appVersion, sdkVersion, featureVersion, licenceAuthorized,
enrolledFaces, pendingEnrolments, lastSyncCursor, uptimeSeconds }`

Response: `{ "serverTime": "...", "commands": [ { "commandId": "c-1", "type": "open_door", "durationSeconds": 3 },
{ "commandId": "c-2", "type": "resync" } ] }`

The terminal polls every 30 to 60 seconds, runs each command, then confirms with
`POST /api/gateway/edge/terminal/commands/{commandId}/ack` and `{ "status": "done" | "failed", "message": "" }`.
First command types: `open_door`, `resync`, `reboot`, `update_config`.
Polling is chosen over push so the terminal works behind NAT with no extra infrastructure.

`featureVersion` is the face model version on the device (`getFeatureVersion()`). If the manufacturer
ships a new SDK with a different model, stored embeddings are no longer valid, and the gateway answers
with a `resync` command so every photo is enrolled again.

## How the terminal uses the face SDK (for reference)

- Download the photo to a bitmap, call `addFace(bitmap)`. It runs detection and quality checks and
  returns a result code plus a `faceToken`, or a rejection with blur, brightness and pose values.
- On success, `bindGroup(group, faceToken)` adds the face to the local search group.
- The terminal stores `personId + photoId + version` against the `faceToken` in a small local database,
  because recognition returns only a `faceToken`. That map is how a match becomes a person.
- When a photo is removed or replaced, `deleteFace(faceToken)` removes the old embedding first.
- Photos are deleted from the device after enrolment. Only embeddings and the map are kept.
- Enrolment is CPU heavy, so it runs one photo at a time in the background and never blocks the camera
  recognition loop.

## Terminal behaviour these endpoints assume
- Decisions are made on the device from synced data, so the door works offline.
- Events, enrolment results and acks survive restarts (local queue) and retry with backoff.
- The heartbeat `serverTime` is used to flag a drifted device clock, since schedules depend on it.

## Questions for the gateway owners
1. Where are the photos stored, and can the service issue short-lived read links for them?
2. Is there a stable per-photo version (ETag or hash) the sync can return?
3. Is one ID per person used across all devices?
4. Is there an existing command channel to join instead of a new heartbeat?
   Answered: yes, IoT Hub cloud-to-device messages `{"command": "...", "data": {...}}`. The terminal handles
   open_door, relay, sync_users, delete_person, empty_persons and restart (see the README, Cloud link).
5. Which device key does the terminal use for IoT Hub?
   Answered: the gateway's `secretKey`, which the service registers as the device's secondary key; the device id is the
   gateway id. DibaIoTApp instead uses a key typed into its settings.
6. Roughly how many people per device? This sets sync batch size and first-sync time.
