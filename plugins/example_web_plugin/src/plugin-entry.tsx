import "./presentation/styles.css";
import { DeviceRepositoryImpl } from "./data/device_repository_impl.js";
import App from "./presentation/App.js";

const repository = new DeviceRepositoryImpl();

export default function ExamplePlugin() {
    return <App repository={repository} />;
}

export function initialize(): () => void {
    return repository.initialize();
}
