import {
    decodeCharacteristicValue,
    encodeCharacteristicValue,
    getPluginContext,
} from "@ble-peripheral/plugin-core";
import {
    applyCommand,
    INITIAL_PROPERTIES,
    type DeviceProperties,
    type DeviceRepository,
    type DeviceSnapshot,
} from "../domain/device_repository.js";
import { disposeGatt, gatt } from "../generated/gatt.js";

const INITIAL_SNAPSHOT: DeviceSnapshot = {
    properties: INITIAL_PROPERTIES,
    controlConnected: false,
    bleConnected: null,
    notifySubscribed: null,
    theme: "dark",
    message: "",
    connectionError: undefined,
};

export class DeviceRepositoryImpl implements DeviceRepository {
    readonly #listeners = new Set<() => void>();
    #snapshot = INITIAL_SNAPSHOT;
    #cleanup: (() => void) | undefined;

    getSnapshot = (): DeviceSnapshot => this.#snapshot;

    subscribe = (listener: () => void): (() => void) => {
        this.#listeners.add(listener);
        return () => this.#listeners.delete(listener);
    };

    initialize(): () => void {
        const context = getPluginContext();
        this.#cleanup?.();

        const syncContext = () => {
            const { controlState, bleConnected, theme, errors } = context.getSnapshot();
            this.#publish({
                controlConnected: controlState === "connected",
                bleConnected,
                notifySubscribed: bleConnected === true ? this.#snapshot.notifySubscribed : bleConnected,
                theme,
                connectionError: errors[0],
            });
        };
        const unsubscribe = [
            gatt.command.onWrite(({ value }) => {
                let properties: DeviceProperties;
                try {
                    const command = decodeCharacteristicValue("json", value);
                    properties = applyCommand(this.#snapshot.properties, command);
                } catch {
                    this.#publish({ message: "FFE1 的写入值需要是 UTF-8 JSON 对象" });
                    return;
                }
                this.#publish({ properties, message: "FFE1 已接收属性写入" });
            }),
            gatt.state.onSubscriptionChanged(({ enabled }) => {
                this.#publish({ notifySubscribed: enabled });
            }),
            gatt.state.onNotificationSent(({ status }) => {
                this.#publish({
                    message: status === 0 ? "FFE2 通知发送完成" : `FFE2 通知发送失败（${status}）`,
                });
            }),
            context.subscribe(syncContext),
        ];

        const cleanup = () => {
            if (this.#cleanup !== cleanup) return;
            this.#cleanup = undefined;
            unsubscribe.forEach((remove) => remove());
            disposeGatt();
            this.#publish(INITIAL_SNAPSHOT);
        };
        this.#cleanup = cleanup;
        syncContext();
        return cleanup;
    }

    async update(properties: DeviceProperties): Promise<void> {
        const active = this.#cleanup;
        if (!active) return;

        const previous = this.#snapshot.properties;
        try {
            await gatt.state.notify(encodeCharacteristicValue("json", properties));
        } catch (error) {
            if (this.#cleanup === active) {
                const message = error instanceof Error ? error.message : String(error);
                this.#publish({ message: `FFE2 通知失败：${message}` });
            }
            return;
        }
        if (this.#cleanup === active && this.#snapshot.properties === previous) {
            this.#publish({ properties });
        }
    }

    #publish(patch: Partial<DeviceSnapshot>): void {
        this.#snapshot = { ...this.#snapshot, ...patch };
        this.#listeners.forEach((listener) => listener());
    }
}
