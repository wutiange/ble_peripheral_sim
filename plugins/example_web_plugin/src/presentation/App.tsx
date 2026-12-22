import { useState, useSyncExternalStore, type FormEvent } from "react";
import { BATTERY_RANGE, GEAR_RANGE, type DeviceRepository } from "../domain/device_repository.js";

export default function App({ repository }: { repository: DeviceRepository }) {
    const snapshot = useSyncExternalStore(repository.subscribe, repository.getSnapshot);
    const { properties, bleConnected, notifySubscribed } = snapshot;
    const [sending, setSending] = useState(false);
    const subscription = notifySubscribed === null
        ? "订阅状态未知"
        : notifySubscribed ? "已订阅" : "未订阅";

    async function submit(event: FormEvent<HTMLFormElement>): Promise<void> {
        event.preventDefault();
        const form = new FormData(event.currentTarget);
        setSending(true);
        try {
            await repository.update({
                battery: Number(form.get("battery")),
                mode: form.get("mode") === "auto" ? "auto" : "manual",
                gear: Number(form.get("gear")),
            });
        } finally {
            setSending(false);
        }
    }

    return (
        <main className="example-plugin" data-theme={snapshot.theme}>
            <h1>Example1</h1>
            <p>
                {bleConnected ? "BLE 已连接" : "等待 BLE 连接"}
                {" · "}
                FFE2 {subscription}
            </p>

            <p>当前属性 · 电量 {properties.battery}% · 模式 {properties.mode} · 档位 {properties.gear}</p>
            <form key={JSON.stringify(properties)} onSubmit={submit}>
                <label>
                    电量（%）
                    <input
                        type="number"
                        name="battery"
                        defaultValue={properties.battery}
                        {...BATTERY_RANGE}
                        required
                    />
                </label>
                <label>
                    模式
                    <select name="mode" defaultValue={properties.mode}>
                        <option value="manual">manual</option>
                        <option value="auto">auto</option>
                    </select>
                </label>
                <label>
                    档位
                    <input
                        type="number"
                        name="gear"
                        defaultValue={properties.gear}
                        {...GEAR_RANGE}
                        required
                    />
                </label>
                <button disabled={sending || !snapshot.controlConnected || bleConnected !== true}>
                    {sending ? "发送中…" : "更新并通知连接 App"}
                </button>
            </form>
            <p role="status">{snapshot.message || snapshot.connectionError}</p>
        </main>
    );
}
