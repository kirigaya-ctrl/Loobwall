const {
  initializeTestEnvironment,
  assertFails,
  assertSucceeds,
} = require("@firebase/rules-unit-testing");
const { test, before, after, beforeEach } = require("node:test");
const fs = require("node:fs");

let testEnv;
const PROJECT_ID = process.env.GCP_PROJECT || "demo-no-project";
const ALICE_UID = "alice_123";
const BOB_UID = "bob_456";

const [emulatorHost, emulatorPortStr] = (process.env.FIRESTORE_EMULATOR_HOST || "127.0.0.1:8085").split(":");
const emulatorPort = parseInt(emulatorPortStr, 10);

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

function validPresetPayload(overrides = {}) {
  const now = new Date(Date.now() - 2000);
  return {
    name: "Midnight Rain Loop",
    sourceLabel: "rain_4k_short.mp4",
    videoUri: "content://media/picker/0/video/42",
    sourceType: "VIDEO_URI",
    trimStartMs: 1200,
    trimEndMs: 6800,
    durationMs: 12000,
    loopEnabled: true,
    playbackSpeed: 1.0,
    muted: true,
    scaleMode: "CROP_FILL",
    pauseOnBatterySaver: true,
    fpsCap: 24,
    storageMode: "ZERO_COPY",
    estimatedSizeKb: 0,
    activeFlag: true,
    createdAt: now,
    updatedAt: now,
    ...overrides,
  };
}

function validProfilePayload(uid, overrides = {}) {
  const now = new Date(Date.now() - 2000);
  return {
    userId: uid,
    displayName: "Alice",
    preferredPowerMode: "ULTRA_ECO",
    autoPauseOnBatterySaver: true,
    defaultMuted: true,
    createdAt: now,
    updatedAt: now,
    ...overrides,
  };
}

function validAiLogPayload(overrides = {}) {
  const now = new Date(Date.now() - 2000);
  return {
    title: "Bioluminescent Silk Analysis",
    mode: "VIDEO_ANALYSIS",
    prompt: "Find the smoothest 4-second loop window",
    aspectRatio: "9:16",
    imageSize: "2K",
    summary: "Calm cyan wave motion with low OLED pixel burn.",
    recommendedLoopStartMs: 1000,
    recommendedLoopEndMs: 5000,
    paletteHex: "#38F2C6,#4A5DF5",
    createdAt: now,
    updatedAt: now,
    ...overrides,
  };
}

test("Unauthenticated users cannot read or write any user collection", async () => {
  const db = testEnv.unauthenticatedContext().firestore();
  await assertFails(db.collection("users").doc(ALICE_UID).get());
  await assertFails(db.collection("users").doc(ALICE_UID).collection("presets").get());
  await assertFails(db.collection("users").doc(ALICE_UID).collection("presets").doc("p1").set(validPresetPayload()));
  await assertFails(db.collection("users").doc(ALICE_UID).collection("aiCreations").get());
});

test("User profile create, partial update, immutability, and cross-user isolation", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const bobDb = testEnv.authenticatedContext(BOB_UID).firestore();

  await assertSucceeds(aliceDb.collection("users").doc(ALICE_UID).set(validProfilePayload(ALICE_UID)));

  // Valid partial update preserving createdAt and userId
  await assertSucceeds(
    aliceDb.collection("users").doc(ALICE_UID).update({
      preferredPowerMode: "BALANCED",
      defaultMuted: false,
      updatedAt: new Date(Date.now() - 500),
    })
  );

  // Reject cross-user read and write
  await assertFails(bobDb.collection("users").doc(ALICE_UID).get());
  await assertFails(bobDb.collection("users").doc(ALICE_UID).update({ displayName: "Bob" }));

  // Reject future timestamp
  await assertFails(
    aliceDb.collection("users").doc(ALICE_UID).update({
      displayName: "Future",
      updatedAt: new Date(Date.now() + 60000),
    })
  );

  // Reject createdAt mutation
  await assertFails(
    aliceDb.collection("users").doc(ALICE_UID).update({
      createdAt: new Date(Date.now() - 100),
      updatedAt: new Date(Date.now() - 100),
    })
  );
});

test("WallpaperPreset create, list, partial update, delete, and strict bounds", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const bobDb = testEnv.authenticatedContext(BOB_UID).firestore();

  // Empty list query succeeds without referencing existing()
  await assertSucceeds(aliceDb.collection("users").doc(ALICE_UID).collection("presets").get());

  // Valid Kotlin-mirrored create payload (no @DocumentId `id`)
  await assertSucceeds(
    aliceDb.collection("users").doc(ALICE_UID).collection("presets").doc("preset_1").set(validPresetPayload())
  );

  // Valid partial update (e.g. changing trim window & fpsCap)
  await assertSucceeds(
    aliceDb.collection("users").doc(ALICE_UID).collection("presets").doc("preset_1").update({
      trimStartMs: 2000,
      trimEndMs: 7000,
      fpsCap: 30,
      updatedAt: new Date(Date.now() - 500),
    })
  );

  // Reject extra ghost field (id) on create
  await assertFails(
    aliceDb.collection("users").doc(ALICE_UID).collection("presets").doc("preset_ghost").set(
      validPresetPayload({ id: "preset_ghost" })
    )
  );

  // Reject trimEndMs < trimStartMs
  await assertFails(
    aliceDb.collection("users").doc(ALICE_UID).collection("presets").doc("preset_bad_trim").set(
      validPresetPayload({ trimStartMs: 8000, trimEndMs: 3000 })
    )
  );

  // Reject unsupported fpsCap
  await assertFails(
    aliceDb.collection("users").doc(ALICE_UID).collection("presets").doc("preset_bad_fps").set(
      validPresetPayload({ fpsCap: 120 })
    )
  );

  // Cross-user denial
  await assertFails(bobDb.collection("users").doc(ALICE_UID).collection("presets").get());
  await assertFails(bobDb.collection("users").doc(ALICE_UID).collection("presets").doc("preset_1").delete());

  // Owner delete succeeds
  await assertSucceeds(aliceDb.collection("users").doc(ALICE_UID).collection("presets").doc("preset_1").delete());
});

test("AiCreationLog create, list, update, and validation", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const bobDb = testEnv.authenticatedContext(BOB_UID).firestore();

  await assertSucceeds(
    aliceDb.collection("users").doc(ALICE_UID).collection("aiCreations").doc("ai_1").set(validAiLogPayload())
  );
  await assertSucceeds(aliceDb.collection("users").doc(ALICE_UID).collection("aiCreations").get());

  // Reject invalid mode enum
  await assertFails(
    aliceDb.collection("users").doc(ALICE_UID).collection("aiCreations").doc("ai_bad").set(
      validAiLogPayload({ mode: "UNKNOWN" })
    )
  );

  // Reject cross-user list
  await assertFails(bobDb.collection("users").doc(ALICE_UID).collection("aiCreations").get());

  // Partial update allowed fields only
  await assertSucceeds(
    aliceDb.collection("users").doc(ALICE_UID).collection("aiCreations").doc("ai_1").update({
      summary: "Updated OLED analysis summary.",
      updatedAt: new Date(Date.now() - 400),
    })
  );

  // Reject modifying immutable prompt field on update
  await assertFails(
    aliceDb.collection("users").doc(ALICE_UID).collection("aiCreations").doc("ai_1").update({
      prompt: "Tampered prompt",
      updatedAt: new Date(Date.now() - 400),
    })
  );
});
