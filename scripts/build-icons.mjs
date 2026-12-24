import { copyFile, mkdir } from "node:fs/promises";
import { fileURLToPath } from "node:url";

const iconNames = [
  "plus",
  "indian-rupee",
  "layout-dashboard",
  "files",
  "credit-card",
  "cloud-upload",
  "chevron-right",
  "more-horizontal",
  "history",
  "bell",
  "chart-no-axes-column-increasing",
  "settings-2",
  "search",
  "calendar-days",
  "arrow-down-up",
  "circle-alert",
  "wallet-cards",
  "circle-dollar-sign",
  "clock-3",
  "receipt-text",
  "eye",
  "eye-off",
  "pencil",
  "archive",
  "archive-restore",
  "sliders-horizontal",
  "user-round",
  "lock-keyhole",
  "shield-check",
  "log-out",
];

const packageIcons = new URL("../node_modules/lucide-static/icons/", import.meta.url);
const staticDirectory = new URL("../src/main/resources/static/icons/", import.meta.url);
const cssDirectory = new URL("../src/main/resources/static/css/", import.meta.url);

await mkdir(staticDirectory, { recursive: true });
await mkdir(cssDirectory, { recursive: true });

for (const iconName of iconNames) {
  await copyFile(
    fileURLToPath(new URL(`${iconName}.svg`, packageIcons)),
    fileURLToPath(new URL(`${iconName}.svg`, staticDirectory)),
  );
}

await copyFile(
  fileURLToPath(new URL("../node_modules/lucide-static/LICENSE", import.meta.url)),
  fileURLToPath(new URL("LICENSE", staticDirectory)),
);
