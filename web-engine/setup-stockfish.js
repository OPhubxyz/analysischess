const fs = require("fs");
const path = require("path");
const { execSync } = require("child_process");

const SF_TAG = "sf_19";
const BIN_DIR = path.join(__dirname, "bin");
const BIN_PATH = path.join(BIN_DIR, process.platform === "win32" ? "stockfish.exe" : "stockfish");

function findArchiveName() {
  if (process.platform === "linux" && process.arch === "arm64") {
    return "stockfish-linux-arm64-universal.tar.gz";
  }
  if (process.platform === "linux") {
    return "stockfish-linux-x86-64-universal.tar.gz";
  }
  if (process.platform === "darwin") {
    return "stockfish-macos-universal.tar.gz";
  }
  if (process.platform === "win32") {
    return "stockfish-windows-x86-64-universal.zip";
  }
  return "stockfish-linux-x86-64-universal.tar.gz";
}

function findLargestBinary(dir) {
  let best = null;
  let bestSize = 0;
  for (const entry of fs.readdirSync(dir, { withFileTypes: true })) {
    const full = path.join(dir, entry.name);
    if (entry.isDirectory()) {
      const sub = findLargestBinary(full);
      if (sub && sub.size > bestSize) {
        best = sub;
        bestSize = sub.size;
      }
    } else if (
      entry.isFile() &&
      entry.name.toLowerCase().includes("stockfish") &&
      !entry.name.endsWith(".txt") &&
      !entry.name.endsWith(".md") &&
      !entry.name.endsWith(".nnue")
    ) {
      const stat = fs.statSync(full);
      if (stat.size > bestSize) {
        best = { path: full, size: stat.size };
        bestSize = stat.size;
      }
    }
  }
  return best;
}

if (fs.existsSync(BIN_PATH) && fs.statSync(BIN_PATH).size > 1_000_000) {
  console.log(`Stockfish 19 đã sẵn sàng tại: ${BIN_PATH}`);
  process.exit(0);
}

fs.mkdirSync(BIN_DIR, { recursive: true });
const archiveName = findArchiveName();
const url = `https://github.com/official-stockfish/Stockfish/releases/download/${SF_TAG}/${archiveName}`;
const archivePath = path.join(BIN_DIR, archiveName);
const extractDir = path.join(BIN_DIR, "extract");

console.log(`Đang tải Stockfish 19 (${archiveName})...`);
execSync(`curl -L --fail -o "${archivePath}" "${url}"`, { stdio: "inherit" });

fs.rmSync(extractDir, { recursive: true, force: true });
fs.mkdirSync(extractDir, { recursive: true });

if (archiveName.endsWith(".tar.gz")) {
  execSync(`tar -xzf "${archivePath}" -C "${extractDir}"`, { stdio: "inherit" });
} else {
  execSync(`unzip -o "${archivePath}" -d "${extractDir}"`, { stdio: "inherit" });
}

const found = findLargestBinary(extractDir);
if (!found) {
  throw new Error("Không tìm thấy binary Stockfish trong file nén.");
}

fs.copyFileSync(found.path, BIN_PATH);
if (process.platform !== "win32") {
  fs.chmodSync(BIN_PATH, 0o755);
}

fs.rmSync(extractDir, { recursive: true, force: true });
fs.rmSync(archivePath, { force: true });

console.log(`Cài đặt thành công Stockfish 19 -> ${BIN_PATH} (${Math.round(found.size / 1024 / 1024)} MB)`);
