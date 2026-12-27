const {
  initializeTestEnvironment,
  assertFails,
  assertSucceeds,
} = require("@firebase/rules-unit-testing");
const { test, before, after, beforeEach } = require("node:test");
const fs = require("node:fs");

let testEnv;
const PROJECT_ID = process.env.GCP_PROJECT || "demo-no-project";
const ALICE_UID = "alice_uid_01";
const BOB_UID = "bob_uid_02";

const [emulatorHost, emulatorPortStr] = (
  process.env.FIRESTORE_EMULATOR_HOST || "127.0.0.1:8085"
).split(":");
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
  if (testEnv) await testEnv.cleanup();
});

beforeEach(async () => {
  if (testEnv) await testEnv.clearFirestore();
});

function tradePayload(uid, overrides = {}) {
  const now = new Date(Date.now() - 2000);
  return {
    userId: uid,
    symbol: "BTCUSDT",
    direction: "LONG",
    status: "OPEN",
    entryPrice: 92000,
    stopLoss: 90500,
    takeProfit: 95500,
    positionSize: 0.1,
    riskPercent: 1.0,
    plannedRr: 2.33,
    sessionName: "London",
    timeframe: "M15",
    strategy: "SMC Liquidity Sweep",
    setupNotes: "SSL swept below Asia low",
    entryReason: "Aligned CHOCH",
    exitReason: "",
    lessonsLearned: "",
    emotionNotes: "Calm",
    followedRules: true,
    followedRisk: true,
    entryTimeMs: Date.now() - 5000,
    createdAt: now,
    updatedAt: now,
    ...overrides,
  };
}

test("Unauthenticated user cannot read or write any collection", async () => {
  const db = testEnv.unauthenticatedContext().firestore();
  await assertFails(db.collection("users").doc(ALICE_UID).collection("trades").get());
  await assertFails(db.collection("users").doc(ALICE_UID).collection("alerts").get());
  await assertFails(
    db.collection("users").doc(ALICE_UID).collection("trades").doc("t1").set(tradePayload(ALICE_UID))
  );
});

test("Owner can create, list, update, and delete JournalTrade; rejects bad payloads", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const ref = aliceDb.collection("users").doc(ALICE_UID).collection("trades").doc("trade_1");

  await assertSucceeds(ref.set(tradePayload(ALICE_UID)));
  await assertSucceeds(aliceDb.collection("users").doc(ALICE_UID).collection("trades").get());

  await assertSucceeds(
    ref.update({
      status: "WIN",
      exitPrice: 95500,
      actualPnl: 350,
      rMultiple: 2.33,
      exitReason: "Hit TP at external high",
      exitTimeMs: Date.now() - 1000,
      updatedAt: new Date(Date.now() - 500),
    })
  );

  // Reject ghost field on create
  await assertFails(
    aliceDb
      .collection("users")
      .doc(ALICE_UID)
      .collection("trades")
      .doc("trade_ghost")
      .set(tradePayload(ALICE_UID, { id: "trade_ghost" }))
  );

  // Reject future timestamp
  await assertFails(
    aliceDb
      .collection("users")
      .doc(ALICE_UID)
      .collection("trades")
      .doc("trade_future")
      .set(tradePayload(ALICE_UID, { createdAt: new Date(Date.now() + 60000) }))
  );

  // Reject immutable createdAt mutation
  await assertFails(
    ref.update({
      createdAt: new Date(Date.now() - 100),
      updatedAt: new Date(Date.now() - 100),
    })
  );

  await assertSucceeds(ref.delete());
});

test("Cross-user isolation blocks Bob from reading or modifying Alice's records", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const bobDb = testEnv.authenticatedContext(BOB_UID).firestore();

  await assertSucceeds(
    aliceDb.collection("users").doc(ALICE_UID).collection("trades").doc("t_alice").set(tradePayload(ALICE_UID))
  );

  await assertFails(bobDb.collection("users").doc(ALICE_UID).collection("trades").doc("t_alice").get());
  await assertFails(bobDb.collection("users").doc(ALICE_UID).collection("trades").get());
  await assertFails(
    bobDb.collection("users").doc(ALICE_UID).collection("trades").doc("t_alice").update({
      status: "LOSS",
      updatedAt: new Date(Date.now() - 500),
    })
  );
  await assertFails(bobDb.collection("users").doc(ALICE_UID).collection("trades").doc("t_alice").delete());
});

test("Alerts, Drawings, Analyses, and Notifications enforce ownership and schema", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const now = new Date(Date.now() - 2000);

  const alertRef = aliceDb.collection("users").doc(ALICE_UID).collection("alerts").doc("a1");
  await assertSucceeds(
    alertRef.set({
      userId: ALICE_UID,
      symbol: "ETHUSDT",
      condition: "CROSS_ABOVE",
      targetValue: 3500,
      timeframe: "H1",
      status: "ACTIVE",
      note: "Breakout level",
      createdAt: now,
      updatedAt: now,
    })
  );
  await assertSucceeds(alertRef.update({ status: "PAUSED", updatedAt: new Date(Date.now() - 500) }));

  const drawingRef = aliceDb.collection("users").doc(ALICE_UID).collection("drawings").doc("d1");
  await assertSucceeds(
    drawingRef.set({
      userId: ALICE_UID,
      symbol: "BTCUSDT",
      timeframe: "H1",
      drawingType: "HORIZONTAL_LINE",
      price1: 91500,
      time1Ms: Date.now() - 5000,
      colorHex: 0xff38bdf8,
      label: "Key Support",
      reversed: false,
      createdAt: now,
      updatedAt: now,
    })
  );

  const notifRef = aliceDb.collection("users").doc(ALICE_UID).collection("notifications").doc("n1");
  await assertSucceeds(
    notifRef.set({
      userId: ALICE_UID,
      category: "ALERT",
      title: "BTCUSDT alert",
      message: "Crossed above 92000",
      symbol: "BTCUSDT",
      unread: true,
      createdAt: now,
      updatedAt: now,
    })
  );
  await assertSucceeds(notifRef.update({ unread: false, updatedAt: new Date(Date.now() - 500) }));

  const analysisRef = aliceDb.collection("users").doc(ALICE_UID).collection("analyses").doc("an1");
  await assertSucceeds(
    analysisRef.set({
      userId: ALICE_UID,
      symbol: "BTCUSDT",
      directionTf: "H4",
      middleTf: "H1",
      entryTf: "M15",
      bias: "BULLISH",
      setupStatus: "DEVELOPING",
      provider: "GEMINI",
      summary: "Bullish structure in discount zone.",
      invalidation: "Close below 90500",
      createdAt: now,
      updatedAt: now,
    })
  );
});
