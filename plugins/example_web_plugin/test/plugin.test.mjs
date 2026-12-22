import assert from "node:assert/strict";
import { readFileSync } from "node:fs";
import test from "node:test";

import { createPluginContext, installPluginContext } from "@ble-peripheral/plugin-core";
import { DeviceRepositoryImpl } from "../.test-build/src/data/device_repository_impl.js";
import { gatt } from "../.test-build/src/generated/gatt.js";

test("the profile defines one service and two characteristics", () => {
  const profile = JSON.parse(readFileSync(new URL("../profile.json", import.meta.url), "utf8"));

  assert.equal(profile.deviceName, "Example1");
  assert.equal(profile.advertisingPolicy.preset, "idle");
  assert.equal(profile.services.length, 1);
  assert.equal(profile.services[0].characteristics.length, 2);
  assert.deepEqual(
    profile.services[0].characteristics.map((item) => item.key),
    ["command", "state"],
  );
});

test("the plugin manifest follows the repository version", () => {
  const manifest = JSON.parse(
    readFileSync(new URL("../plugin.json", import.meta.url), "utf8"),
  );
  const repositoryVersion = JSON.parse(
    readFileSync(new URL("../../../version.json", import.meta.url), "utf8"),
  );

  assert.equal(manifest.version, repositoryVersion.version);
  assert.equal(manifest.runtime.pluginCoreVersion, repositoryVersion.pluginCoreVersion);
});

test("the generated singleton exposes the capability methods used by the plugin", () => {
  assert.equal(gatt.command.uuid, "0000ffe1-0000-1000-8000-00805f9b34fb");
  assert.equal(typeof gatt.command.onWrite, "function");
  assert.equal(gatt.state.uuid, "0000ffe2-0000-1000-8000-00805f9b34fb");
  assert.equal(typeof gatt.state.notify, "function");
  assert.equal(typeof gatt.state.notifyPackets, "function");
  assert.equal(typeof gatt.state.onSubscriptionChanged, "function");
  assert.equal(typeof gatt.state.onNotificationSent, "function");
  assert.equal("setValue" in gatt.state, false);
  gatt.close();
});

test("the active plugin applies GATT writes and notifies the complete state", async (t) => {
  const listeners = new Set();
  const notifications = [];
  const context = createPluginContext({
    async request(type, fields) {
      if (type === "get_state") return { state: { connectedAddress: "central", mtu: 64 } };
      notifications.push({ type, ...fields });
      return { ok: true };
    },
    subscribeEvents(listener) {
      listeners.add(listener);
      return () => listeners.delete(listener);
    },
    getControlState: () => "connected",
    subscribeControlState: () => () => {},
    getTheme: () => "light",
    subscribeTheme: () => () => {},
  });
  const uninstall = installPluginContext(context);
  const repository = new DeviceRepositoryImpl();
  const dispose = repository.initialize();
  t.after(() => {
    dispose();
    context.close();
    uninstall();
  });

  function emit(event) {
    listeners.forEach((listener) => listener({ type: "event", ...event }));
  }

  function write(json) {
    emit({
      event: "write",
      characteristicUuid: gatt.command.uuid,
      valueHex: Buffer.from(json).toString("hex"),
    });
  }

  await context.refreshBleState();
  assert.equal(repository.getSnapshot().controlConnected, true);
  assert.equal(repository.getSnapshot().bleConnected, true);
  assert.equal(repository.getSnapshot().theme, "light");

  let changes = 0;
  const unsubscribe = repository.subscribe(() => changes++);
  emit({ event: "subscription_changed", characteristicUuid: gatt.state.uuid, enabled: true });
  assert.equal(repository.getSnapshot().notifySubscribed, true);
  assert.equal(changes, 1);
  unsubscribe();

  write('{"battery":42,"mode":"auto","gear":6}');
  const properties = { battery: 42, mode: "auto", gear: 1 };
  assert.deepEqual(repository.getSnapshot().properties, properties);
  write('{"battery":');
  assert.deepEqual(repository.getSnapshot().properties, properties);

  const next = { ...properties, gear: 3 };
  await repository.update(next);
  assert.deepEqual(notifications, [{
    type: "notify",
    characteristicUuid: gatt.state.uuid,
    confirm: false,
    packetsHex: [Buffer.from(JSON.stringify(next)).toString("hex")],
  }]);
  assert.deepEqual(repository.getSnapshot().properties, next);

  emit({ event: "disconnected" });
  assert.equal(repository.getSnapshot().bleConnected, false);
  assert.equal(repository.getSnapshot().notifySubscribed, false);

  const disposeAgain = repository.initialize();
  t.after(disposeAgain);
  dispose();
  write('{"battery":25}');
  assert.equal(repository.getSnapshot().properties.battery, 25);
  disposeAgain();
  const stopped = repository.getSnapshot();
  write('{"battery":15}');
  assert.equal(repository.getSnapshot(), stopped);
});
