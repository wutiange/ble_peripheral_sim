export interface DeviceProperties {
    battery: number;
    mode: "manual" | "auto";
    gear: number;
}

export interface DeviceSnapshot {
    readonly properties: Readonly<DeviceProperties>;
    readonly controlConnected: boolean;
    readonly bleConnected: boolean | null;
    readonly notifySubscribed: boolean | null;
    readonly theme: "light" | "dark";
    readonly message: string;
    readonly connectionError: string | undefined;
}

export interface DeviceRepository {
    getSnapshot(): DeviceSnapshot;
    subscribe(listener: () => void): () => void;
    update(properties: DeviceProperties): Promise<void>;
}

export const BATTERY_RANGE = { min: 0, max: 100 };
export const GEAR_RANGE = { min: 1, max: 5 };

export const INITIAL_PROPERTIES: Readonly<DeviceProperties> = {
    battery: 80,
    mode: "manual",
    gear: 1,
};

export function applyCommand(
    current: Readonly<DeviceProperties>,
    command: unknown,
): DeviceProperties {
    if (typeof command !== "object" || command === null || Array.isArray(command)) {
        throw new TypeError("command 需要一个 JSON 对象");
    }

    const { battery, mode, gear } = command as Partial<Record<keyof DeviceProperties, unknown>>;
    return {
        battery: isIntegerInRange(battery, BATTERY_RANGE) ? battery : current.battery,
        mode: mode === "manual" || mode === "auto" ? mode : current.mode,
        gear: isIntegerInRange(gear, GEAR_RANGE) ? gear : current.gear,
    };
}

function isIntegerInRange(
    value: unknown,
    { min, max }: { min: number; max: number },
): value is number {
    return typeof value === "number" && Number.isInteger(value) && value >= min && value <= max;
}
