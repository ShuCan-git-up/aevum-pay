#!/usr/bin/env bash
# Local Anvil end-to-end for agent payments:
# deploy mock tUSD8 + InvoicePayment + AgentVaultFactory + demo vault → owner funds vault →
# operator issues an invoice naming the vault as payer → POST /agent/run → agentPay on-chain →
# invoice indexed as PAID and AgentPaid indexed → an over-cap instruction is refused (API and on-chain).
# All keys are Anvil's public dev keys. Never use them on Aevum or any real network.
set -euo pipefail

ROOT="$(cd "$(dirname "$0")/.." && pwd)"
export PATH="${HOME}/.foundry/bin:/usr/local/bin:${PATH}"
cd "$ROOT"
bash "$ROOT/scripts/bootstrap-contracts.sh"

DEPLOYER_KEY=0xac0974bec39a17e36ba4a6b4d238ff944bacb478cbed5efcae784d7bf4f2ff80
MERCHANT_KEY=0x59c6995e998f97a5a0044966f0945389dc9e86dae88c7a8412f4603b6b78690d
OWNER_KEY=0x5de4111afa1a4b94908f83103eb1f1706367c2e68ca870fc3fb9a804cdab365a   # Anvil #2, gets mock tUSD8
AGENT_KEY=0x7c852118294e51e653712a81e05800f419141751be58f605c371e15141b007a6   # Anvil #3
DEPLOYER=0xf39Fd6e51aad88F6F4ce6aB8827279cffFb92266
MERCHANT=0x70997970C51812dc3A010C7d01b50e0d17dc79C8
OWNER=0x3C44CdDdB6a900fa2b585dd299e03d12FA4293BC
AGENT=0x90F79bf6EB2c4f870365E785982E1f101E93b906

export RUN_DIR="${RUN_DIR:-/tmp/aevum-pay-e2e-agent}"
APP_PORT="${APP_PORT:-18081}"
ANVIL_PORT="${ANVIL_PORT:-18546}"
RPC="http://127.0.0.1:${ANVIL_PORT}"
mkdir -p "$RUN_DIR"
rm -f "$RUN_DIR"/*.log "$RUN_DIR"/db* "$RUN_DIR"/*.json

cleanup() {
  if [[ -n "${APP_PID:-}" ]]; then kill "$APP_PID" >/dev/null 2>&1 || true; fi
  if [[ -n "${ANVIL_PID:-}" ]]; then kill "$ANVIL_PID" >/dev/null 2>&1 || true; fi
}
trap cleanup EXIT

echo "== anvil =="
anvil --host 127.0.0.1 --port "$ANVIL_PORT" --chain-id 31337 >"$RUN_DIR/anvil.log" 2>&1 &
ANVIL_PID=$!
for _ in $(seq 1 50); do cast block-number --rpc-url "$RPC" >/dev/null 2>&1 && break; sleep 0.2; done

grab() { python3 -c 'import re,sys; f=re.findall(sys.argv[2]+r":?\s*(0x[0-9a-fA-F]{40})", open(sys.argv[1]).read()); print(f[-1]) if f else sys.exit(sys.argv[2]+" missing")' "$1" "$2"; }

echo "== deploy mock tUSD8 + InvoicePayment =="
cd "$ROOT/contracts"
DEPLOYER_PRIVATE_KEY="$DEPLOYER_KEY" forge script script/DeployLocal.s.sol --rpc-url "$RPC" --broadcast >"$RUN_DIR/deploy.log"
TOKEN="$(grab "$RUN_DIR/deploy.log" MOCK_TUSD8)"
CONTRACT="$(grab "$RUN_DIR/deploy.log" INVOICE_PAYMENT)"

echo "== deploy AgentVaultFactory + vault (owner=${OWNER}, agent=${AGENT}, 20/payment, 50/day, merchant allowlisted) =="
DEPLOYER_PRIVATE_KEY="$DEPLOYER_KEY" INVOICE_PAYMENT="$CONTRACT" VAULT_OWNER="$OWNER" AGENT_ADDRESS="$AGENT" \
  MAX_PER_PAYMENT=20000000 DAILY_CAP=50000000 EXPIRY_DAYS=30 ALLOW_MERCHANT="$MERCHANT" \
  forge script script/DeployAgent.s.sol --rpc-url "$RPC" --broadcast >"$RUN_DIR/deploy-agent.log"
FACTORY="$(grab "$RUN_DIR/deploy-agent.log" AGENT_FACTORY)"
VAULT="$(grab "$RUN_DIR/deploy-agent.log" AGENT_VAULT)"
echo "factory=${FACTORY} vault=${VAULT}"

echo "== owner funds the vault with 50 tUSD8 =="
cast send "$TOKEN" "approve(address,uint256)" "$VAULT" 50000000 --private-key "$OWNER_KEY" --rpc-url "$RPC" >/dev/null
cast send "$VAULT" "deposit(uint256)" 50000000 --private-key "$OWNER_KEY" --rpc-url "$RPC" >/dev/null
[[ "$(cast call "$VAULT" "balance()(uint256)" --rpc-url "$RPC" | awk '{print $1}')" == "50000000" ]] || { echo "vault not funded" >&2; exit 1; }

echo "== merchant authorizes operator =="
cast send "$CONTRACT" "setOperator(address,bool)" "$DEPLOYER" true --private-key "$MERCHANT_KEY" --rpc-url "$RPC" >/dev/null

echo "== backend (rule-based parser; AI_API_KEY unset) =="
cd "$ROOT"
mvn -q -DskipTests -f backend/pom.xml package
export SERVER_PORT="$APP_PORT"
export DATABASE_URL="jdbc:h2:file:${RUN_DIR}/db;MODE=PostgreSQL;DB_CLOSE_DELAY=-1"
export DATABASE_USER=sa DATABASE_PASSWORD=sa
export AEVUM_RPC_URL="$RPC" AEVUM_PUBLIC_RPC_URL="$RPC" AEVUM_CHAIN_ID=31337
export CONTRACT_ADDRESS="$CONTRACT" TUSD8_ADDRESS="$TOKEN" START_BLOCK=0 EXPLORER_URL=
export CHAIN_CONFIRMATIONS=0 CHAIN_POLL_INTERVAL_MS=400 WEBHOOK_DISPATCH_INTERVAL_MS=400 RECONCILE_INTERVAL_MS=3600000
export PUBLIC_BASE_URL="http://127.0.0.1:${APP_PORT}"
export AEVUM_OPERATOR_PRIVATE_KEY="$DEPLOYER_KEY"
export AGENT_VAULT_ADDRESS="$VAULT" AGENT_FACTORY_ADDRESS="$FACTORY" AGENT_PRIVATE_KEY="$AGENT_KEY" AGENT_START_BLOCK=1
export AI_API_KEY=""
java -jar backend/target/aevum-pay-backend-0.1.0.jar >"$RUN_DIR/app.log" 2>&1 &
APP_PID=$!
for _ in $(seq 1 60); do
  curl -fsS "http://127.0.0.1:${APP_PORT}/actuator/health" >/dev/null 2>&1 && break
  kill -0 "$APP_PID" 2>/dev/null || { tail -n 80 "$RUN_DIR/app.log" >&2; exit 1; }
  sleep 0.5
done

echo "== agent flow =="
python3 - "$APP_PORT" "$MERCHANT_KEY" "$OWNER_KEY" "$VAULT" "$CONTRACT" "$TOKEN" "$RPC" "$MERCHANT" "$AGENT_KEY" "$FACTORY" "$AGENT" << 'PY'
import json, subprocess, sys, time, urllib.request, urllib.error
from datetime import datetime, timedelta, timezone
port, mkey, okey, vault, contract, token, rpc, merchant, akey, factory, agent = sys.argv[1:]
base = f"http://127.0.0.1:{port}"

def call(method, path, body=None, headers=None, ok=(200,)):
    data = None if body is None else json.dumps(body).encode()
    req = urllib.request.Request(base + path, data=data, method=method)
    req.add_header("Content-Type", "application/json")
    for k, v in (headers or {}).items(): req.add_header(k, v)
    try:
        with urllib.request.urlopen(req, timeout=120) as r: return r.status, json.load(r)
    except urllib.error.HTTPError as e:
        return e.code, json.loads(e.read() or b"{}")

def sign(key, msg):
    return subprocess.check_output(["cast", "wallet", "sign", "--private-key", key, msg], text=True).strip()

# merchant registers as "Acme" and gets an API key
addr = subprocess.check_output(["cast", "wallet", "address", "--private-key", mkey], text=True).strip()
_, nonce = call("GET", "/api/v1/auth/nonce?address=" + addr)
_, reg = call("POST", "/api/v1/merchants", {"name": "Acme", "walletAddress": addr, "nonce": nonce["nonce"], "signature": sign(mkey, nonce["message"])})
api = {"X-Api-Key": reg["apiKey"]}
due = (datetime.now(timezone.utc) + timedelta(days=3)).strftime("%Y-%m-%dT%H:%M:%SZ")

def invoice(order, amount, payer=None):
    s, body = call("POST", "/api/v1/invoices", {"orderId": order, "amount": str(amount), "dueAt": due, "allowPartial": False, "payer": payer or vault},
                   {**api, "Idempotency-Key": order})
    assert 200 <= s < 300, body
    return body["chainInvoiceId"]

def wait_indexed(inv_id, status="PENDING"):
    for _ in range(60):
        s, b = call("GET", f"/api/v1/public/invoices/{inv_id}")
        if s == 200 and b.get("status") == status: return b
        time.sleep(0.5)
    sys.exit(f"invoice {inv_id} never reached {status}")

cfg = call("GET", "/api/v1/public/agent/config")[1]
assert cfg["parser"] == "rules", cfg
inv1 = invoice("AGENT-1", 15_000_000)
wait_indexed(inv1)

# no owner signature → 401
s, b = call("POST", "/api/v1/public/agent/run", {"instruction": "pay Acme's invoice up to 50 tUSD8", "vault": vault})
assert s == 401, (s, b)
# signature from someone else (the merchant) → 401
msg = call("GET", "/api/v1/public/agent/auth-message?vault=" + vault)[1]["message"]
s, b = call("POST", "/api/v1/public/agent/run", {"instruction": "pay Acme", "vault": vault, "authMessage": msg, "authSignature": sign(mkey, msg)})
assert s == 401, (s, b)

auth = {"authMessage": msg, "authSignature": sign(okey, msg)}
s, r = call("POST", "/api/v1/public/agent/run", {"instruction": "帮我付掉 Acme 50 以内的发票", "vault": vault, **auth})
assert s == 200 and r["outcome"] == "paid", json.dumps(r, ensure_ascii=False, indent=1)
assert r["intent"]["parser"] == "rules"
print("agent paid", inv1, r["txHash"])
for step in r["steps"]: print("  -", step["title"], step["status"], "|", step["detail"])
wait_indexed(inv1, "PAID")

for _ in range(40):
    pays = call("GET", "/api/v1/public/agent/payments?vault=" + vault)[1]
    if pays: break
    time.sleep(0.5)
assert pays and pays[0]["invoiceId"] == inv1 and pays[0]["amount"] == "15000000", pays
v = call("GET", "/api/v1/public/agent/vault?address=" + vault)[1]
assert v["spentToday"] == "15000000" and v["balance"] == "35000000", v

# over the 20 tUSD8 per-payment cap → refused off-chain, no tx
inv2 = invoice("AGENT-2", 25_000_000)
wait_indexed(inv2)
s, r = call("POST", "/api/v1/public/agent/run", {"instruction": f"pay invoice #{inv2}", "vault": vault, **auth})
assert s == 200 and r["outcome"] == "refused" and r["txHash"] is None, r
assert "per-payment cap" in r["summary"], r["summary"]
print("refused:", r["summary"])
# the contract refuses it too when the agent key tries directly
out = subprocess.run(["cast", "send", vault, "agentPay(uint256,uint256,bytes32)", str(inv2), "25000000", "0x" + "00"*32,
                      "--private-key", akey, "--rpc-url", rpc], capture_output=True, text=True)
assert out.returncode != 0, out.stdout
print("on-chain refusal ok:", (out.stderr.strip().splitlines() or ["reverted"])[-1][:160])
# dry run needs no signature
s, r = call("POST", "/api/v1/public/agent/run", {"instruction": f"pay invoice #{inv2} up to 30", "vault": vault, "dryRun": True})
assert s == 200 and r["outcome"] == "refused", r
assert call("GET", f"/api/v1/public/invoices/{inv2}")[1]["status"] == "PENDING"

# ---- any user creates their own vault through the factory, authorizes the platform agent, funds it
ukey = "0x47e179ec197488593b187f80a00eb0da91f1b9d0b13f8733639f19c30a34926a"  # Anvil #4
user = subprocess.check_output(["cast", "wallet", "address", "--private-key", ukey], text=True).strip()
def send(*args, key=ukey):
    out = subprocess.check_output(["cast", "send", *args, "--private-key", key, "--rpc-url", rpc, "--json"], text=True)
    return json.loads(out)
send(token, "mint(address,uint256)", user, "100000000")
exp = str(int(time.time()) + 7 * 86400)
rc = send(factory, "createVault(address,uint128,uint128,uint64,bool,address[])", agent, "10000000", "30000000", exp, "true", "[]")
topic = "0x" + subprocess.check_output(["cast", "keccak", "VaultCreated(address,address)"], text=True).strip()[2:]
vlog = [l for l in rc["logs"] if l["topics"][0].lower() == topic.lower()][0]
vault2 = "0x" + vlog["topics"][2][-40:]
send(token, "approve(address,uint256)", vault2, "20000000")
send(vault2, "deposit(uint256)", "20000000")
for _ in range(40):
    mine = call("GET", "/api/v1/public/agent/vaults?owner=" + user)[1]
    if mine: break
    time.sleep(0.5)
assert mine and mine[0]["vault"] == vault2.lower() and mine[0]["source"] == "factory", mine
inv3 = invoice("AGENT-3", 5_000_000, vault2)
wait_indexed(inv3)
msg2 = call("GET", "/api/v1/public/agent/auth-message?vault=" + vault2)[1]["message"]
# the first owner cannot instruct the agent on someone else's vault
s, b = call("POST", "/api/v1/public/agent/run", {"instruction": f"pay invoice #{inv3}", "vault": vault2, "authMessage": msg2, "authSignature": sign(okey, msg2)})
assert s == 401, (s, b)
s, r = call("POST", "/api/v1/public/agent/run", {"instruction": f"pay Acme up to 10", "vault": vault2, "authMessage": msg2, "authSignature": sign(ukey, msg2)})
assert s == 200 and r["outcome"] == "paid" and r["invoiceId"] == inv3, json.dumps(r, ensure_ascii=False)[:800]
wait_indexed(inv3, "PAID")
print("factory vault", vault2, "paid invoice", inv3, r["txHash"])
print("e2e-agent ok")
PY

echo "e2e-agent passed"
if [[ -n "${KEEP_RUNNING:-}" ]]; then echo "KEEP_RUNNING: backend at http://127.0.0.1:${APP_PORT}/agent?vault=${VAULT}"; wait "$APP_PID"; fi
