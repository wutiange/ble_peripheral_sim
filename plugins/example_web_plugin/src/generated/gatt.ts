/* eslint-disable */
// Generated from profile.json. Run plugin-core generate-gatt after editing the profile.
import {
  createGattClient,
  getPluginConnection,
  type GattApiDefinition,
  type GattClient,
  type GattWriteEvent,
  type GattSubscriptionEvent,
  type GattNotificationEvent,
} from "@ble-peripheral/plugin-core";

const profile = {
  command: {
    key: "command",
    uuid: "0000ffe1-0000-1000-8000-00805f9b34fb",
    serviceUuid: "0000ffe0-0000-1000-8000-00805f9b34fb",
    properties: 12,
    permissions: 16,
    capabilities: {
      read: false,
      write: true,
      writeWithoutResponse: true,
      notify: false,
      indicate: false,
    },
  },
  state: {
    key: "state",
    uuid: "0000ffe2-0000-1000-8000-00805f9b34fb",
    serviceUuid: "0000ffe0-0000-1000-8000-00805f9b34fb",
    properties: 16,
    permissions: 1,
    capabilities: {
      read: false,
      write: false,
      writeWithoutResponse: false,
      notify: true,
      indicate: false,
    },
  },
} as const satisfies GattApiDefinition;

class GeneratedGatt {
  #client: GattClient<typeof profile> | undefined;

  #getClient(): GattClient<typeof profile> {
    this.#client ??= createGattClient(profile, getPluginConnection());
    return this.#client;
  }

  readonly command = {
    uuid: "0000ffe1-0000-1000-8000-00805f9b34fb",
    properties: 12,
    permissions: 16,
    onWrite: (listener: (event: GattWriteEvent) => void): (() => void) => this.#getClient().command.onWrite(listener),
  };

  readonly state = {
    uuid: "0000ffe2-0000-1000-8000-00805f9b34fb",
    properties: 16,
    permissions: 1,
    notify: (value: Uint8Array): Promise<void> => this.#getClient().state.notify(value),
    notifyPackets: (packets: readonly Uint8Array[]): Promise<void> => this.#getClient().state.notifyPackets(packets),
    onSubscriptionChanged: (listener: (event: GattSubscriptionEvent) => void): (() => void) => this.#getClient().state.onSubscriptionChanged(listener),
    onNotificationSent: (listener: (event: GattNotificationEvent) => void): (() => void) => this.#getClient().state.onNotificationSent(listener),
  };

  close(): void {
    this.#client?.close();
    this.#client = undefined;
  }
}

/** Singleton used directly by the plugin page. */
export const gatt = new GeneratedGatt();

export function disposeGatt(): void {
  gatt.close();
}
