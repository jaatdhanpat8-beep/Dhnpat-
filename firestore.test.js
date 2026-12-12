const {
  initializeTestEnvironment,
  assertFails,
  assertSucceeds,
} = require("@firebase/rules-unit-testing");
const { test, before, after, beforeEach } = require("node:test");
const fs = require("node:fs");

let testEnv;
const PROJECT_ID = process.env.GCP_PROJECT || "demo-no-project";
const ALICE_UID = "alice_uid_001";
const BOB_UID = "bob_uid_002";

const [emulatorHost, emulatorPortStr] = (
  process.env.FIRESTORE_EMULATOR_HOST || "127.0.0.1:8085"
).split(":");
const emulatorPort = parseInt(emulatorPortStr, 10);

function pastDate(msAgo = 2000) {
  return new Date(Date.now() - msAgo);
}

before(async () => {
  const rules = fs.readFileSync("./firestore.rules", "utf8");
  testEnv = await initializeTestEnvironment({
    projectId: PROJECT_ID,
    firestore: {
      rules,
      host: emulatorHost,
      port: emulatorPort,
    },
  });
});

after(async () => {
  if (testEnv) {
    await testEnv.cleanup();
  }
});

beforeEach(async () => {
  if (testEnv) {
    await testEnv.clearFirestore();
  }
});

// 1. Unauthenticated access denial
test("Unauthenticated user cannot read or write users, devices, sessions, candidates, or commands", async () => {
  const unauthDb = testEnv.unauthenticatedContext().firestore();
  const ts = pastDate();

  await assertFails(unauthDb.collection("users").doc(ALICE_UID).get());
  await assertFails(unauthDb.collection("users").doc(ALICE_UID).collection("devices").get());
  await assertFails(unauthDb.collection("users").doc(ALICE_UID).collection("sessions").get());
  await assertFails(
    unauthDb.collection("users").doc(ALICE_UID).collection("devices").doc("dev_1").set({
      userId: ALICE_UID,
      deviceName: "Rogue Phone",
      model: "Rogue Model",
      role: "SHARER",
      online: true,
      accessibilityEnabled: false,
      cameraPermissionGranted: false,
      audioPermissionGranted: false,
      activeSessionId: "",
      createdAt: ts,
      updatedAt: ts,
      lastSeenAt: ts,
    })
  );
});

// 2. UserAccount profile CRUD & PII isolation
test("Owner can create and update UserAccount; other users cannot read or list", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const bobDb = testEnv.authenticatedContext(BOB_UID).firestore();
  const created = pastDate(5000);

  await assertSucceeds(
    aliceDb.collection("users").doc(ALICE_UID).set({
      userId: ALICE_UID,
      displayName: "Alice Sharma",
      email: "alice@gmail.com",
      photoUrl: "https://lh3.googleusercontent.com/a/example",
      createdAt: created,
      updatedAt: created,
    })
  );

  await assertSucceeds(aliceDb.collection("users").doc(ALICE_UID).get());

  // Partial update allowed
  await assertSucceeds(
    aliceDb.collection("users").doc(ALICE_UID).update({
      displayName: "Alice S.",
      updatedAt: pastDate(1000),
    })
  );

  // Reject ghost field (shadow update)
  await assertFails(
    aliceDb.collection("users").doc(ALICE_UID).update({
      isAdmin: true,
      updatedAt: pastDate(500),
    })
  );

  // Reject cross-user read and blanket list
  await assertFails(bobDb.collection("users").doc(ALICE_UID).get());
  await assertFails(aliceDb.collection("users").get());
});

// 3. PairedDevice auto-pairing CRUD, heartbeat updates & isolation
test("Same-Gmail devices can register, list, and update heartbeats; cross-user and invalid payloads fail", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const bobDb = testEnv.authenticatedContext(BOB_UID).firestore();
  const created = pastDate(10000);

  // Empty list query succeeds on user-scoped subcollection
  await assertSucceeds(aliceDb.collection("users").doc(ALICE_UID).collection("devices").get());

  // Valid Kotlin-mirrored device creation (NO @DocumentId `id` field)
  await assertSucceeds(
    aliceDb.collection("users").doc(ALICE_UID).collection("devices").doc("dev_pixel_1").set({
      userId: ALICE_UID,
      deviceName: "Pixel 9 Pro",
      model: "Google Pixel 9 Pro",
      role: "IDLE",
      online: true,
      accessibilityEnabled: true,
      cameraPermissionGranted: true,
      audioPermissionGranted: true,
      activeSessionId: "",
      createdAt: created,
      updatedAt: created,
      lastSeenAt: created,
    })
  );

  // Valid partial heartbeat & role update
  await assertSucceeds(
    aliceDb.collection("users").doc(ALICE_UID).collection("devices").doc("dev_pixel_1").update({
      role: "SHARER",
      activeSessionId: "sess_001",
      updatedAt: pastDate(1000),
      lastSeenAt: pastDate(1000),
    })
  );

  // Reject extra @DocumentId `id` field on create
  await assertFails(
    aliceDb.collection("users").doc(ALICE_UID).collection("devices").doc("dev_bad").set({
      id: "dev_bad",
      userId: ALICE_UID,
      deviceName: "Bad",
      model: "Bad",
      role: "IDLE",
      online: true,
      accessibilityEnabled: false,
      cameraPermissionGranted: false,
      audioPermissionGranted: false,
      activeSessionId: "",
      createdAt: created,
      updatedAt: created,
      lastSeenAt: created,
    })
  );

  // Reject immutable createdAt mutation
  await assertFails(
    aliceDb.collection("users").doc(ALICE_UID).collection("devices").doc("dev_pixel_1").update({
      createdAt: pastDate(500),
      updatedAt: pastDate(500),
      lastSeenAt: pastDate(500),
    })
  );

  // Reject future timestamp
  await assertFails(
    aliceDb.collection("users").doc(ALICE_UID).collection("devices").doc("dev_pixel_1").update({
      online: false,
      updatedAt: new Date(Date.now() + 60000),
      lastSeenAt: pastDate(500),
    })
  );

  // Reject cross-user access
  await assertFails(bobDb.collection("users").doc(ALICE_UID).collection("devices").get());
  await assertFails(
    bobDb.collection("users").doc(ALICE_UID).collection("devices").doc("dev_pixel_1").get()
  );
});

// 4. RemoteSession WebRTC lifecycle & terminal state locking
test("RemoteSession supports Offer, Answer, Media Toggle, End, and locks terminal ENDED state", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const bobDb = testEnv.authenticatedContext(BOB_UID).firestore();
  const created = pastDate(10000);
  const sessionRef = aliceDb.collection("users").doc(ALICE_UID).collection("sessions").doc("sess_101");

  // Create session by Screen Sharer
  await assertSucceeds(
    sessionRef.set({
      userId: ALICE_UID,
      sharerDeviceId: "dev_sharer_1",
      sharerDeviceName: "Pixel 9 Pro",
      controllerDeviceId: "",
      controllerDeviceName: "",
      status: "WAITING",
      videoSource: "SCREEN",
      audioEnabled: true,
      remoteTouchEnabled: true,
      offerSdp: "",
      answerSdp: "",
      createdAt: created,
      updatedAt: created,
    })
  );

  // Action 1: Sharer publishes SDP offer
  await assertSucceeds(
    sessionRef.update({
      offerSdp: "v=0\r\no=- 12345 2 IN IP4 127.0.0.1\r\n",
      status: "OFFERING",
      updatedAt: pastDate(5000),
    })
  );

  // Action 2: Controller joins and posts SDP answer
  await assertSucceeds(
    sessionRef.update({
      controllerDeviceId: "dev_ctrl_2",
      controllerDeviceName: "Galaxy S25",
      answerSdp: "v=0\r\no=- 67890 2 IN IP4 127.0.0.1\r\n",
      status: "CONNECTED",
      updatedAt: pastDate(4000),
    })
  );

  // Action 3: Toggle camera / audio / touch controls
  await assertSucceeds(
    sessionRef.update({
      videoSource: "CAMERA_BACK",
      audioEnabled: false,
      remoteTouchEnabled: true,
      updatedAt: pastDate(3000),
    })
  );

  // Reject invalid videoSource enum
  await assertFails(
    sessionRef.update({
      videoSource: "INVALID_CAM",
      updatedAt: pastDate(2500),
    })
  );

  // Reject cross-user session hijack
  await assertFails(
    bobDb.collection("users").doc(ALICE_UID).collection("sessions").doc("sess_101").update({
      status: "ENDED",
      updatedAt: pastDate(2000),
    })
  );

  // Action 4: End session (terminal)
  await assertSucceeds(
    sessionRef.update({
      status: "ENDED",
      updatedAt: pastDate(2000),
    })
  );

  // Terminal state locking: any subsequent update MUST fail
  await assertFails(
    sessionRef.update({
      videoSource: "SCREEN",
      updatedAt: pastDate(1000),
    })
  );
});

// 5. ICE Candidates & Remote Commands (append-only, parent exists check, coordinate bounds)
test("ICE candidates and remote commands enforce parent session existence, bounds, and immutability", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const created = pastDate(10000);
  const sessionRef = aliceDb.collection("users").doc(ALICE_UID).collection("sessions").doc("sess_202");

  // Orphan candidate create before session exists MUST fail
  await assertFails(
    sessionRef.collection("candidates").doc("cand_orphan").set({
      userId: ALICE_UID,
      senderDeviceId: "dev_sharer_1",
      senderRole: "SHARER",
      sdpMid: "0",
      sdpMLineIndex: 0,
      candidate: "candidate:1 1 UDP 2122252543 192.168.1.5 54321 typ host",
      createdAt: created,
    })
  );

  // Create parent session
  await assertSucceeds(
    sessionRef.set({
      userId: ALICE_UID,
      sharerDeviceId: "dev_sharer_1",
      sharerDeviceName: "Pixel 9 Pro",
      controllerDeviceId: "dev_ctrl_2",
      controllerDeviceName: "Galaxy S25",
      status: "OFFERING",
      videoSource: "SCREEN",
      audioEnabled: true,
      remoteTouchEnabled: true,
      offerSdp: "v=0",
      answerSdp: "",
      createdAt: created,
      updatedAt: created,
    })
  );

  // Valid ICE candidate succeeds
  await assertSucceeds(
    sessionRef.collection("candidates").doc("cand_1").set({
      userId: ALICE_UID,
      senderDeviceId: "dev_sharer_1",
      senderRole: "SHARER",
      sdpMid: "0",
      sdpMLineIndex: 0,
      candidate: "candidate:1 1 UDP 2122252543 192.168.1.5 54321 typ host",
      createdAt: pastDate(2000),
    })
  );

  // Append-only: candidate update MUST fail
  await assertFails(
    sessionRef.collection("candidates").doc("cand_1").update({
      candidate: "tampered",
    })
  );

  // Valid TAP remote command succeeds
  await assertSucceeds(
    sessionRef.collection("commands").doc("cmd_1").set({
      userId: ALICE_UID,
      targetDeviceId: "dev_sharer_1",
      senderDeviceId: "dev_ctrl_2",
      type: "TAP",
      x: 0.45,
      y: 0.62,
      endX: 0.45,
      endY: 0.62,
      durationMs: 80,
      payload: "",
      createdAt: pastDate(1000),
    })
  );

  // Out-of-bounds normalized coordinates MUST fail
  await assertFails(
    sessionRef.collection("commands").doc("cmd_bad_coord").set({
      userId: ALICE_UID,
      targetDeviceId: "dev_sharer_1",
      senderDeviceId: "dev_ctrl_2",
      type: "TAP",
      x: 1.5,
      y: 0.5,
      endX: 1.5,
      endY: 0.5,
      durationMs: 80,
      payload: "",
      createdAt: pastDate(1000),
    })
  );

  // Append-only: command update MUST fail
  await assertFails(
    sessionRef.collection("commands").doc("cmd_1").update({
      type: "HOME",
    })
  );

  // List queries succeed for owner
  await assertSucceeds(sessionRef.collection("candidates").get());
  await assertSucceeds(sessionRef.collection("commands").get());
});
