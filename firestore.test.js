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

const [emulatorHost, emulatorPortStr] = (
  process.env.FIRESTORE_EMULATOR_HOST || "127.0.0.1:8085"
).split(":");
const emulatorPort = parseInt(emulatorPortStr, 10);

function validEnvPayload(uid, overrides = {}) {
  const past = new Date(Date.now() - 5000);
  return {
    userId: uid,
    name: "ubuntu-dev",
    distroId: "ubuntu",
    desktopName: "NONE",
    username: "dev",
    hostname: "linuxbox",
    extraPackages: ["git", "curl"],
    dnsServers: "1.1.1.1, 8.8.8.8",
    desktopResolution: "AUTO",
    startupCommand: "",
    autoOpenOnStart: "NOTHING",
    createdAt: past,
    updatedAt: past,
    ...overrides,
  };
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

test("Unauthenticated user cannot read, list, create, or delete environments", async () => {
  const unauthDb = testEnv.unauthenticatedContext().firestore();
  await assertFails(
    unauthDb.collection("users").doc(ALICE_UID).collection("environments").get()
  );
  await assertFails(
    unauthDb
      .collection("users")
      .doc(ALICE_UID)
      .collection("environments")
      .doc("env-12345678")
      .get()
  );
  await assertFails(
    unauthDb
      .collection("users")
      .doc(ALICE_UID)
      .collection("environments")
      .doc("env-12345678")
      .set(validEnvPayload(ALICE_UID))
  );
});

test("Authenticated owner: valid create, list, partial update, and delete succeed", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const colRef = aliceDb.collection("users").doc(ALICE_UID).collection("environments");
  const docRef = colRef.doc("env-a1b2c3d4");

  await assertSucceeds(docRef.set(validEnvPayload(ALICE_UID)));
  await assertSucceeds(colRef.get());
  await assertSucceeds(docRef.get());

  await assertSucceeds(
    docRef.update({
      name: "kali-lab",
      dnsServers: "9.9.9.9",
      desktopResolution: "RES_1920X1080",
      startupCommand: "echo ready",
      autoOpenOnStart: "TERMINAL",
      updatedAt: new Date(Date.now() - 1000),
    })
  );

  await assertSucceeds(docRef.delete());
});

test("Cross-user access is strictly denied", async () => {
  await testEnv.withSecurityRulesDisabled(async (context) => {
    await context
      .firestore()
      .collection("users")
      .doc(BOB_UID)
      .collection("environments")
      .doc("env-bob1")
      .set(validEnvPayload(BOB_UID));
  });

  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const bobDocRef = aliceDb
    .collection("users")
    .doc(BOB_UID)
    .collection("environments")
    .doc("env-bob1");

  await assertFails(
    aliceDb.collection("users").doc(BOB_UID).collection("environments").get()
  );
  await assertFails(bobDocRef.get());
  await assertFails(bobDocRef.update({ name: "hijack", updatedAt: new Date(Date.now() - 1000) }));
  await assertFails(bobDocRef.delete());
  await assertFails(
    aliceDb
      .collection("users")
      .doc(ALICE_UID)
      .collection("environments")
      .doc("env-spoof")
      .set(validEnvPayload(BOB_UID))
  );
});

test("Red team: rejects ghost fields, immutable mutation, invalid enums, oversized values, future timestamps", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const colRef = aliceDb.collection("users").doc(ALICE_UID).collection("environments");

  // Extra id field (forbidden with @DocumentId)
  await assertFails(
    colRef.doc("env-extra-id").set({
      ...validEnvPayload(ALICE_UID),
      id: "env-extra-id",
    })
  );

  // Ghost privilege field
  await assertFails(
    colRef.doc("env-ghost").set({
      ...validEnvPayload(ALICE_UID),
      isAdmin: true,
    })
  );

  // Invalid distro enum
  await assertFails(
    colRef.doc("env-bad-distro").set(validEnvPayload(ALICE_UID, { distroId: "arch" }))
  );

  // Oversized name (> 32)
  await assertFails(
    colRef.doc("env-long-name").set(validEnvPayload(ALICE_UID, { name: "a".repeat(33) }))
  );

  // Future timestamp
  await assertFails(
    colRef
      .doc("env-future")
      .set(validEnvPayload(ALICE_UID, { createdAt: new Date(Date.now() + 60000) }))
  );

  // Setup valid doc and attempt immutable createdAt/userId update
  await assertSucceeds(colRef.doc("env-imm").set(validEnvPayload(ALICE_UID)));
  await assertFails(
    colRef.doc("env-imm").update({
      createdAt: new Date(Date.now() - 500),
      updatedAt: new Date(Date.now() - 500),
    })
  );
  await assertFails(
    colRef.doc("env-imm").update({
      userId: BOB_UID,
      updatedAt: new Date(Date.now() - 500),
    })
  );
});
