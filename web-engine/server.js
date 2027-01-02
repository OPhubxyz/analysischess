/**
 * Mychess Web Engine Server (Stockfish 19 UCI over HTTP)
 * Zero external npm dependencies — uses built-in Node.js http, fs, path, child_process.
 *
 * Endpoints:
 *   GET  /health   -> Engine status
 *   POST /analyze  -> { fen, depth, movetime, multiPv } -> best move JSON
 *   GET  /         -> Built-in web test UI (public/index.html)
 */
const http = require("http");
const fs = require("fs");
const path = require("path");
const { spawn } = require("child_process");

const PORT = Number(process.env.PORT || 3000);
const DEFAULT_BIN = path.join(
  __dirname,
  "bin",
  process.platform === "win32" ? "stockfish.exe" : "stockfish"
);
const STOCKFISH_PATH = process.env.STOCKFISH_PATH || DEFAULT_BIN;
const MAX_THREADS = Number(process.env.SF_THREADS || 2);
const MAX_HASH_MB = Number(process.env.SF_HASH_MB || 64);

class UciEngine {
  constructor(binaryPath) {
    this.binaryPath = binaryPath;
    this.proc = null;
    this.buffer = "";
    this.engineName = "Stockfish 19";
    this.ready = false;
    this.queue = Promise.resolve();
    this.listeners = [];
  }

  start() {
    if (this.proc && !this.proc.killed) return Promise.resolve();
    if (!fs.existsSync(this.binaryPath)) {
      return Promise.reject(
        new Error(`Không tìm thấy binary Stockfish 19 tại ${this.binaryPath}. Hãy chạy: npm run setup`)
      );
    }

    return new Promise((resolve, reject) => {
      const proc = spawn(this.binaryPath, [], { stdio: ["pipe", "pipe", "pipe"] });
      this.proc = proc;
      this.buffer = "";
      this.ready = false;

      let settled = false;
      const fail = (err) => {
        if (!settled) {
          settled = true;
          reject(err);
        }
      };

      proc.on("error", fail);
      proc.on("exit", (code) => {
        this.ready = false;
        this.proc = null;
        console.warn(`Stockfish process exited with code ${code}`);
      });

      proc.stdout.setEncoding("utf8");
      proc.stdout.on("data", (chunk) => {
        this.buffer += chunk;
        let idx;
        while ((idx = this.buffer.indexOf("\n")) !== -1) {
          const line = this.buffer.slice(0, idx).trim();
          this.buffer = this.buffer.slice(idx + 1);
          if (!line) continue;

          if (line.startsWith("id name ")) {
            this.engineName = line.slice(8).trim();
          }
          if (!settled && line === "uciok") {
            this.send(`setoption name Threads value ${Math.max(1, MAX_THREADS)}`);
            this.send(`setoption name Hash value ${Math.max(16, MAX_HASH_MB)}`);
            this.send("isready");
          } else if (!settled && line === "readyok") {
            this.ready = true;
            settled = true;
            console.log(`Engine ready: ${this.engineName}`);
            resolve();
          }

          for (const fn of [...this.listeners]) {
            fn(line);
          }
        }
      });

      proc.stderr.setEncoding("utf8");
      proc.stderr.on("data", (chunk) => {
        console.error("[Stockfish stderr]", chunk.trim());
      });

      this.send("uci");
    });
  }

  send(cmd) {
    if (!this.proc || !this.proc.stdin.writable) {
      throw new Error("Stockfish process is not running");
    }
    this.proc.stdin.write(`${cmd}\n`);
  }

  analyze({ fen, depth = 16, movetime = 1500, multiPv = 2 }) {
    const safeDepth = Math.min(26, Math.max(1, Number(depth) || 16));
    const safeTime = Math.min(10000, Math.max(200, Number(movetime) || 1500));
    const safeMultiPv = Math.min(5, Math.max(1, Number(multiPv) || 2));

    const job = () =>
      this.start().then(
        () =>
          new Promise((resolve, reject) => {
            const pvMap = new Map();
            let timer = null;

            const cleanup = () => {
              if (timer) clearTimeout(timer);
              this.listeners = this.listeners.filter((fn) => fn !== onLine);
            };

            const onLine = (line) => {
              if (line.startsWith("info ") && line.includes(" pv ")) {
                const parsed = parseInfoLine(line);
                if (parsed) pvMap.set(parsed.multiPvIndex, parsed);
              } else if (line.startsWith("bestmove ")) {
                cleanup();
                const tokens = line.split(/\s+/);
                const bestMove = tokens[1] && tokens[1] !== "(none)" ? tokens[1] : null;
                const ponderIdx = tokens.indexOf("ponder");
                const ponder = ponderIdx !== -1 ? tokens[ponderIdx + 1] || null : null;

                const lines = [...pvMap.values()].sort((a, b) => a.multiPvIndex - b.multiPvIndex);
                const top = lines[0] || null;

                resolve({
                  engineName: this.engineName,
                  fen,
                  bestMove: bestMove || (top ? top.moves[0] : null),
                  ponder,
                  scoreText: top ? top.scoreText : "0.00",
                  scoreCp: top ? top.scoreCp : null,
                  mateIn: top ? top.mateIn : null,
                  depth: top ? top.depth : 0,
                  nodes: top ? top.nodes : 0,
                  nps: top ? top.nps : 0,
                  pv: top ? top.moves.slice(0, 8).join(" ") : "",
                  lines,
                });
              }
            };

            this.listeners.push(onLine);

            // Hard safety timeout so a request can never hang forever
            timer = setTimeout(() => {
              try {
                this.send("stop");
              } catch (_) {}
            }, safeTime + 4000);

            try {
              this.send(`setoption name MultiPV value ${safeMultiPv}`);
              this.send(`position fen ${fen}`);
              this.send(`go depth ${safeDepth} movetime ${safeTime}`);
            } catch (err) {
              cleanup();
              reject(err);
            }
          })
      );

    const run = this.queue.then(job, job);
    this.queue = run.catch(() => {});
    return run;
  }
}

function parseInfoLine(line) {
  const tokens = line.trim().split(/\s+/);
  let depth = 0;
  let multiPvIndex = 1;
  let scoreCp = null;
  let mateIn = null;
  let nodes = 0;
  let nps = 0;
  let moves = [];

  for (let i = 1; i < tokens.length; i++) {
    const t = tokens[i];
    if (t === "depth") {
      depth = Number(tokens[++i]) || depth;
    } else if (t === "multipv") {
      multiPvIndex = Number(tokens[++i]) || 1;
    } else if (t === "score") {
      const kind = tokens[++i];
      const val = Number(tokens[++i]);
      if (kind === "cp" && Number.isFinite(val)) scoreCp = val;
      if (kind === "mate" && Number.isFinite(val)) mateIn = val;
    } else if (t === "nodes") {
      nodes = Number(tokens[++i]) || nodes;
    } else if (t === "nps") {
      nps = Number(tokens[++i]) || nps;
    } else if (t === "pv") {
      moves = tokens.slice(i + 1);
      break;
    }
  }

  if (moves.length === 0) return null;

  let scoreText = "0.00";
  if (mateIn !== null) {
    scoreText = mateIn > 0 ? `M${mateIn}` : `-M${-mateIn}`;
  } else if (scoreCp !== null) {
    const pawns = scoreCp / 100;
    scoreText = pawns >= 0 ? `+${pawns.toFixed(2)}` : pawns.toFixed(2);
  }

  return {
    multiPvIndex,
    depth,
    scoreCp,
    mateIn,
    scoreText,
    nodes,
    nps,
    moves,
  };
}

function sendJson(res, status, payload) {
  res.writeHead(status, {
    "Content-Type": "application/json; charset=utf-8",
    "Access-Control-Allow-Origin": "*",
    "Access-Control-Allow-Methods": "GET, POST, OPTIONS",
    "Access-Control-Allow-Headers": "Content-Type",
  });
  res.end(JSON.stringify(payload));
}

function readJsonBody(req) {
  return new Promise((resolve, reject) => {
    let raw = "";
    req.on("data", (chunk) => {
      raw += chunk;
      if (raw.length > 100_000) {
        reject(new Error("Payload too large"));
        req.destroy();
      }
    });
    req.on("end", () => {
      try {
        resolve(raw ? JSON.parse(raw) : {});
      } catch (e) {
        reject(new Error("Invalid JSON body"));
      }
    });
    req.on("error", reject);
  });
}

const engine = new UciEngine(STOCKFISH_PATH);
const INDEX_HTML_PATH = path.join(__dirname, "public", "index.html");

const server = http.createServer(async (req, res) => {
  const urlPath = (req.url || "/").split("?")[0];

  if (req.method === "OPTIONS") {
    res.writeHead(204, {
      "Access-Control-Allow-Origin": "*",
      "Access-Control-Allow-Methods": "GET, POST, OPTIONS",
      "Access-Control-Allow-Headers": "Content-Type",
    });
    return res.end();
  }

  if (req.method === "GET" && urlPath === "/health") {
    const exists = fs.existsSync(STOCKFISH_PATH);
    return sendJson(res, 200, {
      ok: exists,
      engine: engine.engineName,
      ready: engine.ready,
      binaryFound: exists,
    });
  }

  if (req.method === "POST" && urlPath === "/analyze") {
    try {
      const body = await readJsonBody(req);
      const fen = typeof body.fen === "string" ? body.fen.trim() : "";
      if (!fen || fen.split(/\s+/)[0].split("/").length !== 8) {
        return sendJson(res, 400, { error: "FEN không hợp lệ." });
      }

      const result = await engine.analyze({
        fen,
        depth: body.depth,
        movetime: body.movetime,
        multiPv: body.multiPv,
      });
      return sendJson(res, 200, result);
    } catch (err) {
      console.error("Analyze error:", err);
      return sendJson(res, 500, { error: err.message || "Engine error" });
    }
  }

  if (req.method === "GET" && (urlPath === "/" || urlPath === "/index.html")) {
    if (fs.existsSync(INDEX_HTML_PATH)) {
      res.writeHead(200, { "Content-Type": "text/html; charset=utf-8" });
      return fs.createReadStream(INDEX_HTML_PATH).pipe(res);
    }
  }

  return sendJson(res, 404, { error: "Not found" });
});

server.listen(PORT, "0.0.0.0", () => {
  console.log(`Mychess Stockfish 19 Web Engine running at http://0.0.0.0:${PORT}`);
  engine.start().catch((err) => {
    console.warn("Warning:", err.message);
  });
});
